package com.ambtransfer;

import com.ambtransfer.service.order.FareService;
import com.ambtransfer.entity.TransferOrder;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FareTest {
    @Test void minimumAndExcess() {
        var fares = new FareService(BigDecimal.valueOf(5), BigDecimal.valueOf(100),
            BigDecimal.valueOf(7), BigDecimal.valueOf(240), BigDecimal.valueOf(16));
        var order = new TransferOrder();
        order.serviceLevel = "BASIC";
        order.originLat = order.destLat = 30.0;
        order.originLng = order.destLng = 104.0;
        fares.apply(order);
        assertEquals("100.00", order.getEstimatedAmount().toPlainString());
        assertEquals("100.00", order.fareFor(new BigDecimal("5")).toPlainString());
        assertEquals("107.07", order.fareFor(new BigDecimal("6.01")).toPlainString());
        order.serviceLevel = "MONITORING";
        fares.apply(order);
        order.reportedKm = BigDecimal.TEN;
        assertEquals("320.00", order.getMeteredAmount().toPlainString());
        order.billedKm = BigDecimal.valueOf(9);
        assertEquals("304.00", new TransferOrder(order).getMeteredAmount().toPlainString());
    }
}
