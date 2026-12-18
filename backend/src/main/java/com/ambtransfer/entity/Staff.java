package com.ambtransfer.entity;

import java.time.LocalDateTime;
import java.time.ZoneId;

public class Staff {
    public Long id;
    public Long companyId;
    public String name;
    public String role;
    public String phone;
    public String username;
    public String passwordHash;
    public boolean enabled;
    public String certNo;
    public java.time.LocalDate certExpireAt;
    public boolean busy;
    public Integer shiftStart;
    public LocalDateTime acceptOrdersFrom;

    public static LocalDateTime shiftTime() {
        return LocalDateTime.now(ZoneId.of("Asia/Shanghai"));
    }

    public boolean onDuty(LocalDateTime localTime) {
        return shiftStart == null || Math.floorMod(localTime.getHour() - shiftStart, 24) < 8;
    }

    public boolean accepts(LocalDateTime localTime, LocalDateTime orderCreatedUtc) {
        return onDuty(localTime) && (acceptOrdersFrom == null || !orderCreatedUtc.isBefore(acceptOrdersFrom));
    }
}
