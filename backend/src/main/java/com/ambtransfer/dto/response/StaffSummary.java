package com.ambtransfer.dto.response;

import com.ambtransfer.entity.Staff;
import java.time.LocalDate;

public record StaffSummary(Long id, Long companyId, String name, String phone, String role,
                           String username, boolean enabled, String certNo, LocalDate certExpireAt, boolean busy,
                           String shift, String availability) {
    public static StaffSummary from(Staff value) {
        var now = Staff.shiftTime();
        String shift = value.shiftStart == null ? null : "%02d:00–%02d:00".formatted(value.shiftStart, (value.shiftStart + 8) % 24);
        String availability = null;
        if ("DRIVER".equals(value.role)) {
            if (value.busy) availability = "不可接单 · 执行任务";
            else if (!value.enabled) availability = "不可接单 · 停用";
            else if (value.certNo == null || value.certNo.isBlank() || value.certExpireAt == null
                    || value.certExpireAt.isBefore(now.toLocalDate())) availability = "不可接单 · 证书无效";
            else if (value.username == null) availability = "不可接单 · 缺少账号";
            else availability = value.onDuty(now) ? "可接单" : "不可接单 · 休班";
        }
        return new StaffSummary(value.id, value.companyId, value.name, value.phone, value.role, value.username,
            value.enabled, value.certNo, value.certExpireAt, value.busy, shift, availability);
    }
}
