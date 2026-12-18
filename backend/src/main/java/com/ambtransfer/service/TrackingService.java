package com.ambtransfer.service;

import com.ambtransfer.dao.db.order.OrderMapper;
import com.ambtransfer.dto.request.LocationRequest;
import com.ambtransfer.exception.*;
import com.ambtransfer.security.UserPrincipal;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TrackingService {
    private final JdbcTemplate jdbc;
    private final OrderMapper orders;
    public TrackingService(JdbcTemplate jdbc,OrderMapper orders) { this.jdbc=jdbc; this.orders=orders; }
    public record Position(double latitude,double longitude,Double accuracy,Double speed,Double heading,String source,Instant recordedAt) {}
    public record VehiclePosition(long id,long companyId,String plateNo,String status,String serviceLevel,Position position,boolean online,String revision) {}
    public record VehicleChanges(List<VehiclePosition> changed,List<Long> removed) {}
    public record Device(long id,long vehicleId,String name,boolean enabled) {}
    public record DeviceKey(long vehicleId,String token) {}
    public record OrderTrack(com.ambtransfer.entity.TransferOrder order,VehiclePosition vehicle,List<Position> trail) {}

    private static Instant instant(java.sql.Timestamp t) { return t.toLocalDateTime().toInstant(ZoneOffset.UTC); }
    private static Position point(java.sql.ResultSet r) throws java.sql.SQLException {
        return new Position(r.getDouble("latitude"),r.getDouble("longitude"),(Double)r.getObject("accuracy"),
            (Double)r.getObject("speed"),(Double)r.getObject("heading"),r.getString("source"),instant(r.getTimestamp("recorded_at")));
    }
    private static final String VEHICLES="""
        SELECT v.id,v.company_id,v.plate_no,v.status,v.service_level,p.* FROM dbo.vehicle v
        OUTER APPLY (SELECT TOP (1) id AS location_id,latitude,longitude,accuracy,speed,heading,source,recorded_at
            FROM dbo.gps_location p WHERE p.vehicle_id=v.id ORDER BY recorded_at DESC,id DESC) p
        """;
    private List<VehiclePosition> positions(String where,Object... args) {
        Instant cutoff = Instant.now().minusSeconds(120);
        return jdbc.query(VEHICLES+where,(r,n)-> {
            var p=r.getTimestamp("recorded_at")==null?null:point(r);
            boolean online = p != null && p.recordedAt().isAfter(cutoff);
            long companyId = r.getLong("company_id");
            String plate = r.getString("plate_no"), status = r.getString("status"), level = r.getString("service_level");
            String revision = r.getLong("location_id") + ":" + online + ":" + companyId + ":" + status + ":" + level + ":" + plate;
            return new VehiclePosition(r.getLong("id"), companyId, plate, status, level, p, online, revision);
        },args);
    }

    public VehicleChanges vehicleChanges(UserPrincipal user, Map<Long, String> known) {
        var removed = new HashSet<>(known.keySet());
        var changed = new ArrayList<VehiclePosition>();
        for (var vehicle : vehicles(user)) {
            removed.remove(vehicle.id());
            if (!vehicle.revision().equals(known.get(vehicle.id()))) changed.add(vehicle);
        }
        return new VehicleChanges(changed, removed.stream().sorted().toList());
    }
    public List<VehiclePosition> vehicles(UserPrincipal u) {
        return switch(u.role()) {
            case "ADMIN" -> positions(" ORDER BY v.id");
            case "DISPATCHER" -> positions(" WHERE v.company_id=? ORDER BY v.id",u.companyId());
            case "DRIVER" -> positions(" WHERE v.company_id=? AND EXISTS (SELECT 1 FROM dbo.transfer_order o WHERE o.assigned_vehicle_id=v.id AND o.assigned_driver_id=? AND o.status IN ('DISPATCHED','EN_ROUTE','ARRIVED','ON_BOARD')) ORDER BY v.id",u.companyId(),u.id());
            default -> throw new ApiException(403,"FORBIDDEN","无权查看车队位置");
        };
    }
    @Transactional(readOnly=true)
    public OrderTrack order(long id,UserPrincipal u) {
        return order(id, u, true);
    }

    @Transactional(readOnly=true)
    public OrderTrack order(long id,UserPrincipal u,boolean includeTrail) {
        // Serialize with completion/reassignment so one response cannot mix two trips.
        if (orders.lock(id)==null) throw ApiException.notFound();
        var o = visibleOrder(id, u);
        boolean active=List.of("DISPATCHED","EN_ROUTE","ARRIVED","ON_BOARD").contains(o.status);
        // A customer's completed order must never expose a vehicle's later trips.
        var vs=o.assignedVehicleId==null || !active ? List.<VehiclePosition>of() : positions(" WHERE v.id=?",o.assignedVehicleId);
        var trail = includeTrail ? sampledTrail(id) : List.<Position>of();
        return new OrderTrack(o,vs.isEmpty()?null:vs.getFirst(),trail);
    }

    private com.ambtransfer.entity.TransferOrder visibleOrder(long id, UserPrincipal u) {
        var o = orders.find(id);
        if (o == null) throw ApiException.notFound();
        boolean access="ADMIN".equals(u.role()) || ("CUSTOMER".equals(u.role()) && orders.owns(id,u.id())>0)
            || ("DISPATCHER".equals(u.role()) && Objects.equals(u.companyId(),o.assignedCompanyId))
            || ("DRIVER".equals(u.role()) && Objects.equals(u.id(),o.assignedDriverId) && Objects.equals(u.companyId(),o.assignedCompanyId));
        if (!access) throw ApiException.notFound();
        return o;
    }

    public List<Position> trail(long id, UserPrincipal u) {
        visibleOrder(id, u);
        return sampledTrail(id);
    }

    private List<Position> sampledTrail(long id) {
        // Keep the start and end of the trip. Sample across the full time-ordered history.
        return jdbc.query("""
            WITH points AS (
                SELECT latitude, longitude, accuracy, speed, heading, source, recorded_at, id,
                       ROW_NUMBER() OVER (ORDER BY recorded_at, id) AS n,
                       COUNT_BIG(*) OVER () AS total
                FROM dbo.gps_location WHERE order_id=?
            )
            SELECT latitude, longitude, accuracy, speed, heading, source, recorded_at FROM points
            WHERE n=1 OR n=total OR (n-1) % ((total+497)/499) = 0
            ORDER BY recorded_at DESC, id DESC
            """, (r,n) -> point(r), id);
    }
    private void manageVehicle(long id,UserPrincipal u) {
        if (!List.of("ADMIN","DISPATCHER").contains(u.role())) throw new ApiException(403,"FORBIDDEN","仅管理员或调度员可管理设备");
        var c=jdbc.queryForList("SELECT company_id FROM dbo.vehicle WHERE id=?",Long.class,id);
        if (c.isEmpty() || (!"ADMIN".equals(u.role()) && !Objects.equals(c.getFirst(),u.companyId()))) throw ApiException.notFound();
    }
    public List<Device> devices(long vehicleId,UserPrincipal u) {
        manageVehicle(vehicleId,u);
        return jdbc.query("SELECT id,vehicle_id,name,enabled FROM dbo.gps_device WHERE vehicle_id=? ORDER BY id DESC",(r,n)->new Device(r.getLong(1),r.getLong(2),r.getString(3),r.getBoolean(4)),vehicleId);
    }
    public DeviceKey createDevice(long vehicleId,String name,UserPrincipal u) {
        manageVehicle(vehicleId,u);
        byte[] bytes=new byte[32]; new SecureRandom().nextBytes(bytes);
        String token=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.update("INSERT INTO dbo.gps_device(vehicle_id,name,token_hash) VALUES(?,?,?)",vehicleId,name.trim(),hash(token));
        return new DeviceKey(vehicleId,token);
    }
    public void revoke(long vehicleId,long deviceId,UserPrincipal u) {
        manageVehicle(vehicleId,u);
        if (jdbc.update("UPDATE dbo.gps_device SET enabled=0 WHERE id=? AND vehicle_id=?",deviceId,vehicleId)!=1) throw ApiException.notFound();
    }
    private static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    @Transactional
    public void hardware(String token,LocationRequest r) {
        if (token==null || token.length()!=43) throw new ApiException(401,"INVALID_DEVICE","设备密钥无效");
        var ds=jdbc.query("SELECT id,vehicle_id FROM dbo.gps_device WITH (UPDLOCK,HOLDLOCK) WHERE token_hash=? AND enabled=1",(s,n)->new long[]{s.getLong(1),s.getLong(2)},hash(token));
        if (ds.isEmpty()) throw new ApiException(401,"INVALID_DEVICE","设备密钥无效或已停用");
        save(ds.getFirst()[1],ds.getFirst()[0],"GPS",r);
    }
    @Transactional
    public void phone(long orderId,LocationRequest r,UserPrincipal u) {
        var o=orders.lock(orderId);
        if (o==null || !Objects.equals(o.assignedDriverId,u.id()) || !Objects.equals(o.assignedCompanyId,u.companyId())) throw ApiException.notFound();
        if (!List.of("DISPATCHED","EN_ROUTE","ARRIVED","ON_BOARD").contains(o.status)) throw new BusinessException("仅执行中的任务可以共享定位");
        save(o.assignedVehicleId,null,"PHONE",r);
    }
    private void save(long vehicleId,Long deviceId,String source,LocationRequest r) {
        validateTime(r.recordedAt(),Instant.now());
        var active=jdbc.queryForList("SELECT TOP (1) o.id FROM dbo.transfer_order o WHERE assigned_vehicle_id=? AND status IN ('DISPATCHED','EN_ROUTE','ARRIVED','ON_BOARD') AND EXISTS (SELECT 1 FROM dbo.order_status_log l WHERE l.order_id=o.id AND l.to_status='DISPATCHED' AND l.created_at<=DATEADD(SECOND,1,?)) ORDER BY o.id DESC",Long.class,vehicleId,LocalDateTime.ofInstant(r.recordedAt(),ZoneOffset.UTC));
        jdbc.update("INSERT INTO dbo.gps_location(vehicle_id,order_id,device_id,latitude,longitude,accuracy,speed,heading,source,recorded_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
            vehicleId,active.isEmpty()?null:active.getFirst(),deviceId,r.latitude(),r.longitude(),r.accuracy(),r.speed(),r.heading(),source,LocalDateTime.ofInstant(r.recordedAt(),ZoneOffset.UTC));
    }
    public static void validateTime(Instant recorded,Instant now) {
        if (recorded==null || recorded.isAfter(now.plusSeconds(30)) || recorded.isBefore(now.minusSeconds(300)))
            throw new BusinessException("定位时间需在最近 5 分钟内，且不能超过服务器时间 30 秒");
    }
}
