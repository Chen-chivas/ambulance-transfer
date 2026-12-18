package com.ambtransfer;

import com.ambtransfer.entity.Staff;
import com.ambtransfer.dto.response.StaffSummary;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DriverShiftTest {
    @Test void exactlyOneShiftCoversEachHour() {
        var driver = new Staff();
        var midnight = LocalDateTime.of(2026, 1, 1, 0, 0);
        assertTrue(driver.onDuty(midnight));
        for (int hour = 0; hour < 24; hour++) {
            int count = 0;
            for (int start : new int[]{0, 8, 16}) {
                driver.shiftStart = start;
                if (driver.onDuty(midnight.plusHours(hour))) count++;
            }
            assertEquals(1, count);
        }
        driver.shiftStart = 20;
        assertTrue(driver.onDuty(midnight.plusHours(4).minusSeconds(1)));
        assertFalse(driver.onDuty(midnight.plusHours(4)));
        driver.role = "DRIVER";
        driver.busy = true;
        assertEquals("不可接单 · 执行任务", StaffSummary.from(driver).availability());
    }
}
