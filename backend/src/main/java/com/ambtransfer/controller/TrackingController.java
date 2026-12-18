package com.ambtransfer.controller;

import com.ambtransfer.dto.request.LocationRequest;
import com.ambtransfer.security.UserPrincipal;
import com.ambtransfer.service.TrackingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
public class TrackingController {
    private final TrackingService tracking;
    public TrackingController(TrackingService tracking) { this.tracking=tracking; }
    public record DeviceInput(@NotBlank @Size(max=80) String name) {}
    public record FleetInput(@NotNull @Size(max=1000) Map<@Positive Long, @NotBlank @Size(max=150) String> known) {}
    @GetMapping("/api/tracking/vehicles")
    public List<TrackingService.VehiclePosition> vehicles(@AuthenticationPrincipal UserPrincipal u) {
        return tracking.vehicles(u);
    }
    @PostMapping("/api/tracking/vehicles/changes")
    public TrackingService.VehicleChanges vehicleChanges(@AuthenticationPrincipal UserPrincipal u,
            @Valid @RequestBody FleetInput input) {
        return tracking.vehicleChanges(u, input.known());
    }
    @GetMapping("/api/tracking/orders/{id}")
    public TrackingService.OrderTrack order(@PathVariable long id,@AuthenticationPrincipal UserPrincipal u,
            @RequestParam(defaultValue = "true") boolean includeTrail) { return tracking.order(id,u,includeTrail); }
    @GetMapping("/api/tracking/orders/{id}/trail")
    public List<TrackingService.Position> trail(@PathVariable long id,@AuthenticationPrincipal UserPrincipal u) { return tracking.trail(id,u); }
    @GetMapping("/api/tracking/vehicles/{id}/devices")
    public List<TrackingService.Device> devices(@PathVariable long id,@AuthenticationPrincipal UserPrincipal u) { return tracking.devices(id,u); }
    @PostMapping("/api/tracking/vehicles/{id}/devices") @ResponseStatus(HttpStatus.CREATED)
    public TrackingService.DeviceKey create(@PathVariable long id,@Valid @RequestBody DeviceInput r,@AuthenticationPrincipal UserPrincipal u) { return tracking.createDevice(id,r.name(),u); }
    @DeleteMapping("/api/tracking/vehicles/{id}/devices/{deviceId}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable long id,@PathVariable long deviceId,@AuthenticationPrincipal UserPrincipal u) { tracking.revoke(id,deviceId,u); }
    @PostMapping("/api/driver/tasks/{id}/location") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void phone(@PathVariable long id,@Valid @RequestBody LocationRequest r,@AuthenticationPrincipal UserPrincipal u) { tracking.phone(id,r,u); }
    @PostMapping("/api/gps/report") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void hardware(@RequestHeader(value="X-Device-Token",required=false) String token,@Valid @RequestBody LocationRequest r) { tracking.hardware(token,r); }
}
