package com.ambtransfer.service.order;

import com.ambtransfer.dao.db.company.*;
import com.ambtransfer.dao.db.order.*;
import com.ambtransfer.dao.db.staff.StaffMapper;
import com.ambtransfer.entity.*;
import com.ambtransfer.exception.ApiException;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class AutoDispatchService {
    private final JdbcTemplate jdbc;
    private final OrderMapper orders;
    private final CompanyMapper companies;
    private final VehicleMapper vehicles;
    private final StaffMapper staff;
    private final OrderLogMapper logs;
    private final TransactionTemplate transaction;

    public AutoDispatchService(JdbcTemplate jdbc, OrderMapper orders, CompanyMapper companies,
            VehicleMapper vehicles, StaffMapper staff, OrderLogMapper logs, PlatformTransactionManager manager) {
        this.jdbc=jdbc; this.orders=orders; this.companies=companies; this.vehicles=vehicles; this.staff=staff; this.logs=logs;
        this.transaction = new TransactionTemplate(manager);
    }

    private record Candidate(long companyId, long vehicleId, Double lat, Double lng) {}

    public static double distance(double lat1, double lng1, double lat2, double lng2) {
        double a = Math.pow(Math.sin(Math.toRadians(lat2-lat1)/2), 2)
            + Math.cos(Math.toRadians(lat1))*Math.cos(Math.toRadians(lat2))*Math.pow(Math.sin(Math.toRadians(lng2-lng1)/2), 2);
        return 6371000 * 2 * Math.asin(Math.sqrt(Math.min(1, a)));
    }

    public boolean match(long id) {
        var order = orders.find(id);
        if (!waiting(order)) return false;
        var day=LocalDate.now(ZoneId.of("Asia/Shanghai"));
        var candidates=new ArrayList<>(jdbc.query("""
            SELECT v.company_id, v.id, p.latitude, p.longitude FROM dbo.vehicle v
            JOIN dbo.car_company c ON c.id=v.company_id
            OUTER APPLY (SELECT TOP (1) latitude, longitude FROM dbo.gps_location p
                WHERE p.vehicle_id=v.id AND p.recorded_at >= DATEADD(SECOND,-120,SYSUTCDATETIME())
                  AND (p.accuracy IS NULL OR p.accuracy <= 200)
                ORDER BY p.recorded_at DESC, p.id DESC) p
            WHERE v.status='IDLE' AND v.service_level=? AND c.audit_status='APPROVED' AND c.license_expire_at>=?
            ORDER BY v.company_id, v.id
            """, (rs,n)->new Candidate(rs.getLong(1),rs.getLong(2),(Double)rs.getObject(3),(Double)rs.getObject(4)),order.serviceLevel,day));
        candidates.sort(Comparator.comparingDouble((Candidate c)-> c.lat == null ? Double.MAX_VALUE
            : distance(order.originLat,order.originLng,c.lat,c.lng)).thenComparingLong(Candidate::vehicleId));
        var companiesWithoutCrew = new HashSet<Long>();
        // Each attempt releases its locks before moving to another company.
        for (var candidate : candidates) {
            if (companiesWithoutCrew.contains(candidate.companyId)) continue;
            var result = transaction.execute(status -> tryVehicle(id, day, candidate));
            if (result == Attempt.ASSIGNED) return true;
            if (result == Attempt.CLOSED) return false;
            if (result == Attempt.NO_CREW) companiesWithoutCrew.add(candidate.companyId);
        }
        orders.dispatchWaiting(id, candidates.isEmpty()
            ? "暂无符合服务等级的空闲车辆"
            : "符合条件的车辆或持证人员暂不可用");
        return false;
    }

    public TransferOrder retryOrder(long id) {
        match(id);
        var order = orders.find(id);
        if (order == null) throw ApiException.notFound();
        return order;
    }

    private static boolean waiting(TransferOrder order) {
        return order != null && "WAITING_DISPATCH".equals(order.status) && "AUTO".equals(order.dispatchMode);
    }

    private enum Attempt { ASSIGNED, UNAVAILABLE, NO_CREW, CLOSED }

    private Attempt tryVehicle(long id, LocalDate day, Candidate candidate) {
        long companyId = candidate.companyId;
        var order = orders.lock(id);
        if (!waiting(order)) return Attempt.CLOSED;
        var company = companies.lock(companyId);
        if (company == null || !"APPROVED".equals(company.auditStatus)
                || company.licenseExpireAt == null || company.licenseExpireAt.isBefore(day)) return Attempt.UNAVAILABLE;
        var vehicle = vehicles.lock(companyId, candidate.vehicleId);
        if (vehicle == null || !"IDLE".equals(vehicle.status) || !order.serviceLevel.equals(vehicle.serviceLevel)) return Attempt.UNAVAILABLE;
        var available = staff.available(companyId, order.createdAt);
        var driver = available.stream().filter(s -> "DRIVER".equals(s.role)).findFirst().orElse(null);
        boolean needsNurse = "MONITORING".equals(order.serviceLevel);
        var nurse = needsNurse ? available.stream().filter(s -> "NURSE".equals(s.role)).findFirst().orElse(null) : null;
        if (driver == null || (needsNurse && nurse == null)) return Attempt.NO_CREW;
        var lockedDriver = staff.lock(companyId, driver.id);
        if (lockedDriver == null || !lockedDriver.accepts(Staff.shiftTime(), order.createdAt)) return Attempt.UNAVAILABLE;
        if (nurse != null) staff.lock(companyId, nurse.id);
        if (staff.activeTasks(driver.id) > 0 || (nurse != null && staff.activeTasks(nurse.id) > 0)) return Attempt.NO_CREW;
        if (jdbc.update("UPDATE dbo.vehicle SET status='TASK',updated_at=SYSUTCDATETIME() WHERE id=? AND status='IDLE'", vehicle.id) != 1
                || orders.autoDispatch(id, companyId, vehicle.id, driver.id, nurse == null ? null : nurse.id) != 1) {
            throw new IllegalStateException("Automatic dispatch could not reserve resources");
        }
        var log = new OrderStatusLog();
        log.orderId = id;
        log.fromStatus = "WAITING_DISPATCH";
        log.toStatus = "DISPATCHED";
        log.operatorType = "SYSTEM";
        log.eventType = "STATUS_CHANGE";
        log.remark = "自动接单并派车：" + vehicle.plateNo + "，司机：" + driver.name
            + (candidate.lat == null ? "（暂无新鲜定位）" : "（按距上车点直线距离及可用资源匹配）");
        logs.insert(log);
        return Attempt.ASSIGNED;
    }
}
