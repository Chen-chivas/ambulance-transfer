package com.ambtransfer.service.order;

import com.ambtransfer.entity.TransferOrder;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class FareService {
    public record Route(
        @NotNull @Pattern(regexp="BASIC|MONITORING") String serviceLevel,
        @NotNull @DecimalMin("-90") @DecimalMax("90") Double originLat,
        @NotNull @DecimalMin("-180") @DecimalMax("180") Double originLng,
        @NotNull @DecimalMin("-90") @DecimalMax("90") Double destLat,
        @NotNull @DecimalMin("-180") @DecimalMax("180") Double destLng) {}

    public record Estimate(BigDecimal fareBase, BigDecimal includedKm, BigDecimal perKm,
                           BigDecimal estimateKm, BigDecimal estimatedAmount) {}

    private final BigDecimal includedKm, basicBase, basicRate, monitorBase, monitorRate;

    public FareService(@Value("${app.fare.included-km:5}") BigDecimal includedKm,
                       @Value("${app.fare.basic-base:100}") BigDecimal basicBase,
                       @Value("${app.fare.basic-rate:7}") BigDecimal basicRate,
                       @Value("${app.fare.monitor-base:240}") BigDecimal monitorBase,
                       @Value("${app.fare.monitor-rate:16}") BigDecimal monitorRate) {
        this.includedKm = checked(includedKm);
        this.basicBase = checked(basicBase);
        this.basicRate = checked(basicRate);
        this.monitorBase = checked(monitorBase);
        this.monitorRate = checked(monitorRate);
    }

    private static BigDecimal checked(BigDecimal value) {
        if (value.signum() < 0 || value.compareTo(new BigDecimal("99999.99")) > 0)
            throw new IllegalArgumentException("计费配置超出范围");
        return value.setScale(2);
    }

    public void apply(TransferOrder order) {
        boolean monitoring = "MONITORING".equals(order.serviceLevel);
        order.fareBase = monitoring ? monitorBase : basicBase;
        order.includedKm = includedKm;
        order.perKm = monitoring ? monitorRate : basicRate;
        double meters = AutoDispatchService.distance(order.originLat, order.originLng, order.destLat, order.destLng);
        order.estimateKm = BigDecimal.valueOf(meters).movePointLeft(3).setScale(2, RoundingMode.HALF_UP);
    }

    public Estimate estimate(Route route) {
        var order = new TransferOrder();
        order.serviceLevel = route.serviceLevel();
        order.originLat = route.originLat();
        order.originLng = route.originLng();
        order.destLat = route.destLat();
        order.destLng = route.destLng();
        apply(order);
        return new Estimate(order.fareBase, order.includedKm, order.perKm, order.estimateKm, order.getEstimatedAmount());
    }
}
