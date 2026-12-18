package com.ambtransfer.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class GpsRetentionTask {
    private static final Logger LOG = LoggerFactory.getLogger(GpsRetentionTask.class);
    private final JdbcTemplate jdbc;
    private final int retentionDays;

    public GpsRetentionTask(JdbcTemplate jdbc, @Value("${app.tracking.retention-days:0}") int retentionDays) {
        this.jdbc = jdbc;
        this.retentionDays = retentionDays;
    }

    @Scheduled(fixedDelayString = "${app.tracking.retention-interval-ms:60000}",
        initialDelayString = "${app.tracking.retention-interval-ms:60000}")
    public void prune() {
        if (retentionDays <= 0) return;
        try {
            jdbc.update("""
                DELETE p FROM dbo.gps_location p
                JOIN (
                    SELECT TOP (1000) g.id
                    FROM dbo.gps_location g
                    LEFT JOIN dbo.transfer_order o ON g.order_id=o.id
                    WHERE g.recorded_at < DATEADD(DAY, ?, SYSUTCDATETIME())
                      AND (o.id IS NULL OR (o.status IN ('COMPLETED','CANCELLED','TERMINATED')
                            AND o.updated_at < DATEADD(DAY, ?, SYSUTCDATETIME())))
                    ORDER BY g.recorded_at, g.id
                ) old ON p.id=old.id
                """, -retentionDays, -retentionDays);
        } catch (org.springframework.dao.DataAccessException ex) {
            LOG.warn("GPS retention sweep failed: {}", ex.getClass().getSimpleName());
        }
    }
}
