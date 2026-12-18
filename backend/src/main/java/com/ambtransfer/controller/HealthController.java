package com.ambtransfer.controller;

import com.ambtransfer.dao.db.system.DatabaseHealthMapper;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/health")
public class HealthController {
    private static final Logger LOG = LoggerFactory.getLogger(HealthController.class);
    private final DatabaseHealthMapper databaseHealthMapper;
    private final String expectedDatabase;

    public HealthController(DatabaseHealthMapper databaseHealthMapper,
                            @Value("${app.database.name:ambulance_transfer}") String expectedDatabase) {
        this.databaseHealthMapper = databaseHealthMapper;
        this.expectedDatabase = expectedDatabase;
    }

    @GetMapping
    public Map<String, String> health() {
        return Map.of("status", "ok");
    }

    @GetMapping("/db")
    public ResponseEntity<Map<String, String>> databaseHealth() {
        try {
            String database = databaseHealthMapper.databaseName();
            if (!expectedDatabase.equalsIgnoreCase(database)) {
                return ResponseEntity.status(503).body(Map.of(
                        "status", "error", "message", "数据库名称不匹配，请检查 DB_URL"));
            }
            if (!databaseHealthMapper.schemaReady()) {
                return ResponseEntity.status(503).body(Map.of(
                        "status", "error", "message", "数据库结构未就绪，请检查初始化和迁移脚本（01–06）"));
            }
            return ResponseEntity.ok(Map.of("status", "ok", "database", database));
        } catch (DataAccessException exception) {
            LOG.warn("SQL Server health check failed: {}", exception.getClass().getSimpleName());
            return ResponseEntity.status(503).body(Map.of(
                    "status", "error", "message", "SQL Server 连接失败，请检查连接配置及数据库服务"));
        }
    }
}
