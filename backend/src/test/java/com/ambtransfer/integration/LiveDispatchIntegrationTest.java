package com.ambtransfer.integration;

import com.ambtransfer.dao.db.company.*;
import com.ambtransfer.dao.db.order.OrderMapper;
import com.ambtransfer.dao.db.staff.StaffMapper;
import com.ambtransfer.dto.request.*;
import com.ambtransfer.entity.*;
import com.ambtransfer.exception.*;
import com.ambtransfer.security.UserPrincipal;
import com.ambtransfer.service.TrackingService;
import com.ambtransfer.service.order.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"app.bootstrap.username=","app.bootstrap.password=","app.dispatch.initial-delay-ms=3600000"})
@AutoConfigureMockMvc
@Transactional
@EnabledIfEnvironmentVariable(named="RUN_SQLSERVER_TESTS",matches="true")
class LiveDispatchIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired CompanyMapper companies;
    @Autowired VehicleMapper vehicles;
    @Autowired StaffMapper staff;
    @Autowired OrderMapper orders;
    @Autowired InstantOrderService instant;
    @Autowired AutoDispatchService auto;
    @Autowired AutoDispatchTask queue;
    @Autowired DispatchService dispatch;
    @Autowired OrderService orderService;
    @Autowired TrackingService tracking;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired org.mybatis.spring.SqlSessionTemplate sqlSession;

    private long company() {
        var c=new CarCompany(); c.name="GPS自动派车测试"; c.licenseNo=UUID.randomUUID().toString(); c.contactPhone="13800000000";
        c.licenseExpireAt=LocalDate.of(2099,12,31); companies.insert(c); companies.audit(c.id,"APPROVED",null); return c.id;
    }
    private long vehicle(long c,String level) {
        var v=new Vehicle(); v.companyId=c; v.plateNo="GPS"+UUID.randomUUID().toString().substring(0,12); v.serviceLevel=level; v.status="IDLE"; vehicles.insert(v); return v.id;
    }
    private UserPrincipal person(Long c,String role) {
        var s=new Staff(); s.companyId=c; s.role=role; s.name="GPS测试"; s.phone="13800000000";
        s.certNo="CERT"; s.certExpireAt=LocalDate.of(2099,12,31);
        if ("DRIVER".equals(role)) { s.username="gps_"+UUID.randomUUID().toString(); s.passwordHash="test-only"; }
        staff.insert(s); return UserPrincipal.from(s);
    }
    private InstantOrderRequest request(String level) { return new InstantOrderRequest("联系人","13800000000","上车医院","目的医院",level,"",31.23,121.47,31.25,121.50); }
    private LocationRequest position(double lat,double lng,Instant time) { return new LocationRequest(lat,lng,8.0,0.0,null,time); }
    private RequestPostProcessor as(UserPrincipal u) { return authentication(UsernamePasswordAuthenticationToken.authenticated(u,"",List.of(new SimpleGrantedAuthority("ROLE_"+u.role())))); }

    @Test
    void driverShiftsExcludeOldOrdersAndRestingDrivers() {
        long companyId = company();
        var worker = person(companyId, "DRIVER");
        var now = Staff.shiftTime();
        jdbc.update("UPDATE dbo.staff SET shift_start=?,accept_orders_from='2026-01-01' WHERE id=?",
            (now.getHour()+22)%24, worker.id());
        assertTrue(staff.available(companyId, LocalDateTime.of(2025,12,31,23,59)).isEmpty());
        assertEquals(1, staff.available(companyId, LocalDateTime.of(2026,1,1,0,0)).size());
        assertEquals("可接单", dispatch.driverStatus(worker).availability());
        jdbc.update("UPDATE dbo.staff SET shift_start=? WHERE id=?", (now.getHour()+5)%24, worker.id());
        sqlSession.clearCache();
        assertTrue(staff.available(companyId, LocalDateTime.of(2026,1,1,0,0)).isEmpty());
        assertEquals("不可接单 · 休班", dispatch.driverStatus(worker).availability());
    }

    @Test
    void fareAndRatingAfterDelivery() throws Exception {
        long companyId = company();
        long vehicleId = vehicle(companyId, "BASIC");
        var driver = person(companyId, "DRIVER");
        var owner = person(null, "CUSTOMER");
        var admin = person(null, "ADMIN");
        var device = tracking.createDevice(vehicleId, "fare-test", admin);
        tracking.hardware(device.token(), position(31.23, 121.47, Instant.now()));
        mvc.perform(post("/api/customer/orders/estimate").with(as(owner)).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(request("BASIC"))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.estimatedAmount").value(100));
        var order = instant.create(request("BASIC"), owner);
        assertEquals(driver.id(), order.assignedDriverId);
        assertEquals("100.00", order.getEstimatedAmount().toPlainString());
        for (String action : List.of("depart","arrive","pickup")) dispatch.advance(order.id, action, driver);
        mvc.perform(post("/api/driver/tasks/" + order.id + "/complete?reportedKm=12.5").with(as(driver)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.meteredAmount").value(152.5));
        String url = "/api/admin/orders/" + order.id + "/settle";
        mvc.perform(post(url).with(as(admin)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"actualAmount\":152.50,\"emptyRunFee\":false,\"billedKm\":12.50}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.actualAmount").value(152.5));
        mvc.perform(post("/api/customer/orders/" + order.id + "/rating").with(as(owner))
                .contentType(MediaType.APPLICATION_JSON).content("{\"score\":5,\"comment\":\"准时\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.score").value(5));
        var detail = orderService.detail(order.id, "MOCK", owner);
        assertEquals(5, detail.rating().score);
        assertEquals("12.50", detail.order().billedKm.toPlainString());
        assertEquals(0, staff.activeTasks(driver.id()));
    }

    @Test
    void choosesNearestVehicleAndProtectsTrackingDevicesAndPhoneOwnership() throws Exception {
        long c=company(), far=vehicle(c,"BASIC"), near=vehicle(c,"BASIC");
        var driver=person(c,"DRIVER"); var owner=person(null,"CUSTOMER"); var admin=person(null,"ADMIN");
        var nearKey=tracking.createDevice(near,"near",admin); var farKey=tracking.createDevice(far,"far",admin);
        tracking.hardware(nearKey.token(),position(31.2301,121.4701,Instant.now()));
        tracking.hardware(farKey.token(),position(32,122,Instant.now()));
        var o=instant.create(request("BASIC"),owner);
        assertEquals("DISPATCHED",o.status); assertEquals(near,o.assignedVehicleId); assertEquals(driver.id(),o.assignedDriverId); assertNull(o.finalAmount);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM dbo.quote WHERE order_id=?",Integer.class,o.id));
        assertFalse(auto.match(o.id));
        tracking.phone(o.id,position(31.2302,121.4702,Instant.now()),driver);
        assertEquals("PHONE",tracking.order(o.id,owner).vehicle().position().source());
        assertFalse(tracking.order(o.id,owner).trail().isEmpty());
        var stranger=person(null,"CUSTOMER");
        mvc.perform(get("/api/tracking/orders/"+o.id).with(as(stranger))).andExpect(status().isNotFound());
        mvc.perform(get("/api/tracking/vehicles").with(as(owner))).andExpect(status().isForbidden());
        mvc.perform(post("/api/tracking/vehicles/"+near+"/devices").with(as(owner)).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"bad\"}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/driver/tasks/"+o.id+"/location").with(as(person(c,"DRIVER"))).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(position(31.2,121.4,Instant.now())))).andExpect(status().isNotFound());
        mvc.perform(post("/api/gps/report").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(position(31.2,121.4,Instant.now())))).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/gps/report").header("X-Device-Token",nearKey.token()).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(position(100,121.4,Instant.now())))).andExpect(status().isBadRequest());
        var beforeReport=tracking.vehicles(admin).stream().collect(java.util.stream.Collectors.toMap(TrackingService.VehiclePosition::id, TrackingService.VehiclePosition::revision));
        mvc.perform(post("/api/gps/report").header("X-Device-Token",nearKey.token())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(position(31.2303,121.4703,Instant.now().plusMillis(100)))))
            .andExpect(status().isNoContent());
        mvc.perform(post("/api/tracking/vehicles/changes").with(as(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("known",beforeReport))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.changed.length()").value(1))
            .andExpect(jsonPath("$.changed[0].id").value(near))
            .andExpect(jsonPath("$.changed[0].position.latitude").value(31.2303));
        mvc.perform(get("/api/tracking/orders/"+o.id).with(as(owner)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.vehicle.position.latitude").value(31.2303))
            .andExpect(jsonPath("$.trail[0].latitude").value(31.2303));
        var ds=tracking.devices(near,admin); tracking.revoke(near,ds.getFirst().id(),admin);
        mvc.perform(post("/api/gps/report").header("X-Device-Token",nearKey.token()).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(position(31.2,121.4,Instant.now())))).andExpect(status().isUnauthorized());
        for (var action:List.of("depart","arrive","pickup","complete")) dispatch.advance(o.id,action,driver);
        assertNull(tracking.order(o.id,owner).vehicle());
        assertThrows(BusinessException.class,()->tracking.phone(o.id,position(31.2,121.4,Instant.now()),driver));
    }

    @Test
    void waitsForCertifiedMonitoringCrewThenRetriesAndNeverRegressesLatestLocation() {
        long c=company(), v=vehicle(c,"MONITORING"); var owner=person(null,"CUSTOMER"); person(c,"DRIVER");
        var o=instant.create(request("MONITORING"),owner); assertEquals("WAITING_DISPATCH",o.status);
        var nurse=person(c,"NURSE"); jdbc.update("UPDATE dbo.staff SET cert_expire_at='2000-01-01' WHERE id=?",nurse.id());
        sqlSession.clearCache();
        assertFalse(auto.match(o.id));
        jdbc.update("UPDATE dbo.staff SET cert_expire_at='2099-12-31' WHERE id=?",nurse.id());
        sqlSession.clearCache();
        assertTrue(auto.match(o.id));
        assertEquals(nurse.id(),jdbc.queryForObject("SELECT assigned_nurse_id FROM dbo.transfer_order WHERE id=?",Long.class,o.id));
        var key=tracking.createDevice(v,"gps",person(null,"ADMIN"));
        Instant now=Instant.now(); tracking.hardware(key.token(),position(31.23,121.47,now)); tracking.hardware(key.token(),position(30.0,120.0,now.minusSeconds(60)));
        assertEquals(31.23,tracking.order(o.id,owner).vehicle().position().latitude());
        assertThrows(BusinessException.class,()->tracking.hardware(key.token(),position(31.2,121.4,now.plusSeconds(100))));
    }

    @Test
    void basicDispatchLeavesTheNurseAvailableForMonitoring() {
        long companyId = company();
        long basicVehicle = vehicle(companyId, "BASIC");
        long monitoringVehicle = vehicle(companyId, "MONITORING");
        person(companyId, "DRIVER");
        person(companyId, "DRIVER");
        var nurse = person(companyId, "NURSE");
        var owner = person(null, "CUSTOMER");
        var admin = person(null, "ADMIN");
        for (long vehicleId : List.of(basicVehicle, monitoringVehicle)) {
            var device = tracking.createDevice(vehicleId, "测试设备", admin);
            tracking.hardware(device.token(), position(31.23, 121.47, Instant.now()));
        }

        var basic = instant.create(request("BASIC"), owner);
        assertEquals(basicVehicle, basic.assignedVehicleId);
        assertNull(basic.assignedNurseId);
        var monitoring = instant.create(request("MONITORING"), owner);
        assertEquals(monitoringVehicle, monitoring.assignedVehicleId);
        assertEquals(nurse.id(), monitoring.assignedNurseId);
    }

    @Test
    void repeatingAnOrderRequestReturnsTheOriginalWithoutCreatingAnother() throws Exception {
        var owner = person(null, "CUSTOMER");
        var otherOwner = person(null, "CUSTOMER");
        var requestId = UUID.randomUUID().toString();
        var body = json.writeValueAsBytes(request("BASIC"));
        var first = mvc.perform(post("/api/customer/orders").with(as(owner))
                .header("Idempotency-Key", requestId).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isCreated()).andReturn();
        long orderId = json.readTree(first.getResponse().getContentAsString()).get("id").asLong();
        mvc.perform(post("/api/customer/orders").with(as(owner))
                .header("Idempotency-Key", requestId).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.id").value(orderId));
        mvc.perform(post("/api/customer/orders").with(as(otherOwner))
                .header("Idempotency-Key", requestId).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isCreated()).andExpect(result -> assertNotEquals(orderId,
                json.readTree(result.getResponse().getContentAsString()).get("id").asLong()));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM dbo.order_status_log WHERE operator_id=? AND from_status IS NULL", Integer.class, owner.id()));
    }

    @Test
    void registrationCreatesOnlyCustomerAndCanLoginWithoutExposingCredentials() throws Exception {
        String username="customer_"+UUID.randomUUID().toString();
        mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("username",username,"password","Test-password-123","name","顾客","phone","13800000000","role","ADMIN")))).andExpect(status().isCreated());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("username",username,"password","Test-password-123"))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.user.role").value("CUSTOMER")).andExpect(jsonPath("$.token").isString()).andExpect(jsonPath("$.user.passwordHash").doesNotExist());
    }

    @Test
    void queueMovesPastTheFirstHundredOrdersWithoutAvailableResources() throws Exception {
        var owner = person(null, "CUSTOMER");
        jdbc.update("""
            INSERT INTO dbo.transfer_order(order_no,user_name,user_phone,origin_address,dest_address,
                service_level,status,dispatch_mode,next_dispatch_at)
            SELECT TOP (100) CONCAT('TST-', CONVERT(varchar(36),NEWID())),N'测试','13800000000',
                N'上车点',N'目的地','MONITORING','WAITING_DISPATCH','AUTO',DATEADD(MINUTE,-1,SYSUTCDATETIME())
            FROM sys.all_objects
            """);
        long companyId = company();
        long vehicleId = vehicle(companyId, "BASIC");
        var order = instant.create(request("BASIC"), owner);
        assertEquals("WAITING_DISPATCH", order.status);
        assertNotNull(order.dispatchWaitReason);
        person(companyId, "DRIVER");

        queue.retry();
        assertEquals("WAITING_DISPATCH", jdbc.queryForObject("SELECT status FROM dbo.transfer_order WHERE id=?", String.class, order.id));
        queue.retry();
        assertEquals(vehicleId, jdbc.queryForObject("SELECT assigned_vehicle_id FROM dbo.transfer_order WHERE id=?", Long.class, order.id));
        assertNull(jdbc.queryForObject("SELECT dispatch_wait_reason FROM dbo.transfer_order WHERE id=?", String.class, order.id));

        var next = instant.create(request("BASIC"), owner);
        var admin = person(null, "ADMIN");
        mvc.perform(post("/api/admin/orders/" + next.id + "/retry-dispatch").with(as(owner)))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/orders/" + next.id + "/retry-dispatch").with(as(admin)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WAITING_DISPATCH"));
    }

    @Test
    void tripExceptionsPreserveTheAuditAndMaintenanceChoice() throws Exception {
        long companyId = company();
        long vehicleId = vehicle(companyId, "BASIC");
        var driver = person(companyId, "DRIVER");
        var owner = person(null, "CUSTOMER");
        var admin = person(null, "ADMIN");
        var dispatcher = person(companyId, "DISPATCHER");
        var outsider = person(company(), "DISPATCHER");
        var device = tracking.createDevice(vehicleId, "测试设备", admin);
        tracking.hardware(device.token(), position(31.23, 121.47, Instant.now()));
        var order = instant.create(request("BASIC"), owner);
        for (var action : List.of("depart", "arrive", "pickup")) dispatch.advance(order.id, action, driver);

        var reroute = new OrderRequests.Reroute("新目的医院", "原接收点调整", 31.27, 121.48);
        for (var actor : List.of(outsider, dispatcher)) {
            mvc.perform(post("/api/company/orders/" + order.id + "/reroute").with(as(actor))
                    .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(reroute)))
                .andExpect(actor == outsider ? status().isNotFound() : status().isOk());
        }
        assertEquals(31.27, orders.find(order.id).destLat);
        assertEquals(1, staff.activeTasks(driver.id()));

        var terminate = new OrderRequests.Terminate("车辆需检查", "患者已交接给接收单位", false);
        mvc.perform(post("/api/admin/orders/" + order.id + "/terminate").with(as(admin))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(terminate)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("TERMINATED"));
        assertEquals("MAINTENANCE", jdbc.queryForObject("SELECT status FROM dbo.vehicle WHERE id=?", String.class, vehicleId));
        assertEquals(0, staff.activeTasks(driver.id()));
        assertNull(tracking.order(order.id, owner).vehicle());
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM dbo.order_status_log WHERE order_id=? AND event_type='TRIP_EXCEPTION'", Integer.class, order.id));
    }

    @Test
    void fullTripSamplingKeepsTheFirstAndLastPoints() throws Exception {
        long companyId = company();
        long vehicleId = vehicle(companyId, "BASIC");
        var driver = person(companyId, "DRIVER");
        var owner = person(null, "CUSTOMER");
        var admin = person(null, "ADMIN");
        var key = tracking.createDevice(vehicleId, "测试设备", admin);
        tracking.hardware(key.token(), position(31.23, 121.47, Instant.now()));
        var order = instant.create(request("BASIC"), owner);
        jdbc.update("""
            WITH points AS (SELECT TOP (600) ROW_NUMBER() OVER (ORDER BY object_id) AS n FROM sys.all_objects)
            INSERT INTO dbo.gps_location (vehicle_id, order_id, latitude, longitude, source, recorded_at)
            SELECT ?, ?, 30 + n / 1000.0, 121.47, 'PHONE', DATEADD(MILLISECOND, n, SYSUTCDATETIME()) FROM points
            """, vehicleId, order.id);
        var trail = tracking.trail(order.id, owner);
        assertTrue(trail.size() <= 500);
        assertEquals(30.600, trail.getFirst().latitude());
        assertEquals(30.001, trail.getLast().latitude());
        mvc.perform(get("/api/tracking/orders/" + order.id).param("includeTrail", "false").with(as(owner)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.trail").isEmpty());
        mvc.perform(get("/api/tracking/orders/" + order.id + "/trail").with(as(person(null, "CUSTOMER"))))
            .andExpect(status().isNotFound());
        var snapshot = tracking.vehicles(driver).getFirst();
        var known = json.writeValueAsBytes(Map.of("known", Map.of(vehicleId, snapshot.revision())));
        mvc.perform(post("/api/tracking/vehicles/changes").with(as(driver))
                .contentType(MediaType.APPLICATION_JSON).content(known))
            .andExpect(status().isOk()).andExpect(jsonPath("$.changed").isEmpty());
        tracking.phone(order.id, position(31.25, 121.48, Instant.now().plusSeconds(2)), driver);
        assertEquals(1, tracking.vehicleChanges(driver, Map.of(vehicleId, snapshot.revision())).changed().size());
    }

    @Test
    void retentionPreservesActiveTripsAndDeletesExpiredClosedAndUnlinkedPoints() {
        long companyId = company(), vehicleId = vehicle(companyId, "BASIC");
        var owner = person(null, "CUSTOMER");
        var driver = person(companyId, "DRIVER");
        var order = instant.create(request("BASIC"), owner);
        jdbc.update("""
            INSERT INTO dbo.gps_location(vehicle_id,order_id,latitude,longitude,source,recorded_at)
            VALUES(?,?,31,121,'GPS',DATEADD(DAY,-10,SYSUTCDATETIME())),
                  (?,NULL,31,121,'GPS',DATEADD(DAY,-10,SYSUTCDATETIME()))
            """, vehicleId, order.id, vehicleId);

        var retention = new com.ambtransfer.service.GpsRetentionTask(jdbc, 7);
        retention.prune();
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM dbo.gps_location WHERE vehicle_id=?", Integer.class, vehicleId));
        for (var action : List.of("depart", "arrive", "pickup", "complete")) dispatch.advance(order.id, action, driver);
        retention.prune();
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM dbo.gps_location WHERE vehicle_id=?", Integer.class, vehicleId));
        jdbc.update("UPDATE dbo.transfer_order SET updated_at=DATEADD(DAY,-10,SYSUTCDATETIME()) WHERE id=?", order.id);
        retention.prune();
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM dbo.gps_location WHERE vehicle_id=?", Integer.class, vehicleId));
    }

    @Test @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void concurrentAutomaticOrdersCannotReuseVehicleOrCrew() throws Exception {
        long c=company(); var owner=person(null,"CUSTOMER"); var ids=new ArrayList<Long>();
        var executor=Executors.newFixedThreadPool(2);
        try {
            // No crew yet: both committed requests must wait for resources.
            ids.add(instant.create(request("MONITORING"),owner).id);
            ids.add(instant.create(request("MONITORING"),owner).id);
            vehicle(c,"MONITORING"); person(c,"DRIVER"); person(c,"NURSE");
            var start=new CountDownLatch(1);
            var futures=new ArrayList<Future<Boolean>>();
            for (long id:ids) futures.add(executor.submit(()->{ start.await(); try { return auto.match(id); } catch (org.springframework.dao.ConcurrencyFailureException ex) { return false; } }));
            start.countDown();
            for (var f:futures) f.get(30,TimeUnit.SECONDS);
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM dbo.transfer_order WHERE id IN (?,?) AND status='DISPATCHED'",Integer.class,ids.get(0),ids.get(1)));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM dbo.vehicle WHERE company_id=? AND status='TASK'",Integer.class,c));
        } finally {
            executor.shutdownNow(); executor.awaitTermination(10,TimeUnit.SECONDS);
            for (long id:ids) { jdbc.update("DELETE FROM dbo.order_status_log WHERE order_id=?",id); jdbc.update("DELETE FROM dbo.transfer_order WHERE id=?",id); }
            jdbc.update("DELETE FROM dbo.staff WHERE company_id=?",c); jdbc.update("DELETE FROM dbo.vehicle WHERE company_id=?",c); jdbc.update("DELETE FROM dbo.car_company WHERE id=?",c); jdbc.update("DELETE FROM dbo.staff WHERE id=?",owner.id());
        }
    }

    @Test @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void concurrentOrdersCanTryCompaniesInOppositeDistanceOrder() throws Exception {
        var ids = new ArrayList<Long>();
        var vehicleIds = new ArrayList<Long>();
        var companyIds = new ArrayList<Long>();
        var owner = person(null, "CUSTOMER");
        var admin = person(null, "ADMIN");
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = request("BASIC");
            var other = new InstantOrderRequest(first.userName(), first.userPhone(), first.originAddress(),
                first.destAddress(), first.serviceLevel(), first.patientNote(), 32.0, 122.0, first.destLat(), first.destLng());
            ids.add(instant.create(first, owner).id);
            ids.add(instant.create(other, owner).id);
            long firstCompany = company(), secondCompany = company();
            companyIds.addAll(List.of(firstCompany, secondCompany));
            var firstVehicle = vehicle(firstCompany, "BASIC");
            var secondVehicle = vehicle(secondCompany, "BASIC");
            vehicleIds.addAll(List.of(firstVehicle, secondVehicle));
            var one = tracking.createDevice(firstVehicle, "设备一", admin);
            var two = tracking.createDevice(secondVehicle, "设备二", admin);
            tracking.hardware(one.token(), position(31.23, 121.47, Instant.now()));
            tracking.hardware(two.token(), position(32.0, 122.0, Instant.now()));
            var start = new CountDownLatch(1);
            var results = ids.stream().map(id -> executor.submit(() -> { start.await(); return auto.match(id); })).toList();
            start.countDown();
            for (var result : results) assertFalse(result.get(15, TimeUnit.SECONDS));

            person(firstCompany, "DRIVER");
            person(secondCompany, "DRIVER");
            var ready = new CountDownLatch(1);
            var assignments = ids.stream().map(id -> executor.submit(() -> { ready.await(); return auto.match(id); })).toList();
            ready.countDown();
            for (var assignment : assignments) assertTrue(assignment.get(15, TimeUnit.SECONDS));
            assertEquals(firstVehicle, orders.find(ids.get(0)).assignedVehicleId);
            assertEquals(secondVehicle, orders.find(ids.get(1)).assignedVehicleId);
        } finally {
            for (long id : vehicleIds) {
                jdbc.update("DELETE FROM dbo.gps_location WHERE vehicle_id=?", id);
                jdbc.update("DELETE FROM dbo.gps_device WHERE vehicle_id=?", id);
            }
            for (long id : ids) {
                jdbc.update("DELETE FROM dbo.order_status_log WHERE order_id=?", id);
                jdbc.update("DELETE FROM dbo.transfer_order WHERE id=?", id);
            }
            for (long id : companyIds) {
                jdbc.update("DELETE FROM dbo.staff WHERE company_id=?", id);
                jdbc.update("DELETE FROM dbo.vehicle WHERE company_id=?", id);
                jdbc.update("DELETE FROM dbo.car_company WHERE id=?", id);
            }
            jdbc.update("DELETE FROM dbo.staff WHERE id IN (?,?)", owner.id(), admin.id());
        }
    }
}
