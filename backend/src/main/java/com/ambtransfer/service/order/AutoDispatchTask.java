package com.ambtransfer.service.order;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Component
public class AutoDispatchTask {
    private static final Logger LOG = LoggerFactory.getLogger(AutoDispatchTask.class);
    private final AutoDispatchService dispatch;
    private final JdbcTemplate jdbc;
    private final int delaySeconds;

    public AutoDispatchTask(AutoDispatchService dispatch, JdbcTemplate jdbc,
                            @Value("${app.dispatch.retry-delay-seconds:15}") int delaySeconds) {
        this.dispatch = dispatch;
        this.jdbc = jdbc;
        this.delaySeconds = Math.max(1, delaySeconds);
    }

    @Scheduled(fixedDelayString="${app.dispatch.retry-ms:5000}",initialDelayString="${app.dispatch.initial-delay-ms:10000}")
    public void retry() {
        try {
            var ids = jdbc.queryForList("""
                WITH due AS (
                    SELECT TOP (100) id, next_dispatch_at
                    FROM dbo.transfer_order WITH (UPDLOCK)
                    WHERE status='WAITING_DISPATCH' AND dispatch_mode='AUTO'
                      AND (next_dispatch_at IS NULL OR next_dispatch_at <= SYSUTCDATETIME())
                    ORDER BY next_dispatch_at, id
                )
                UPDATE due SET next_dispatch_at = DATEADD(SECOND, ?, SYSUTCDATETIME())
                OUTPUT inserted.id
                """, Long.class, delaySeconds);
            for (long id : ids) {
                try { dispatch.match(id); }
                catch (RuntimeException e) { LOG.warn("Automatic dispatch of order {} will retry: {}", id, e.getClass().getSimpleName()); }
            }
        } catch (RuntimeException e) { LOG.warn("Automatic dispatch unavailable: {}", e.getClass().getSimpleName()); }
    }
}
