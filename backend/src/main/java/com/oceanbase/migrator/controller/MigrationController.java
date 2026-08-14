package com.oceanbase.migrator.controller;

import com.oceanbase.migrator.dto.ApiResponse;
import com.oceanbase.migrator.service.MigrationService;
import com.oceanbase.migrator.service.ProgressService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/migration")
@CrossOrigin(origins = "*")
public class MigrationController {

    @Autowired
    private MigrationService migrationService;

    @Autowired
    private com.oceanbase.migrator.service.EnvConfigService envConfigService;

    @Autowired
    private ProgressService progressService;

    @Value("${spring.datasource.source.jdbc-url:}")
    private String sourceDbUrl;

    @Value("${spring.datasource.target.jdbc-url:}")
    private String targetDbUrl;

    @GetMapping("/db-urls")
    public ApiResponse<Map<String, String>> getDbUrls() {
        Map<String, String> urls = new HashMap<>();
        String currentEnvId = com.oceanbase.migrator.config.EnvContextHolder.getEnvId();
        com.oceanbase.migrator.entity.EnvConfig config = envConfigService.getEnvById(currentEnvId);
        if (config != null) {
            urls.put("source", config.getSourceUrl());
            urls.put("target", config.getTargetUrl());
        } else {
            urls.put("source", sourceDbUrl);
            urls.put("target", targetDbUrl);
        }
        return ApiResponse.success(urls);
    }

    @GetMapping("/tables")
    public ApiResponse<List<String>> getSourceTables() {
        try {
            List<String> tables = migrationService.getSourceTables();
            return ApiResponse.success(tables);
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    @GetMapping("/check-schema")
    public ApiResponse<Map<String, Object>> checkSchema(
            @RequestParam("tableName") String tableName,
            @RequestParam(value = "taskId", required = false) String taskId,
            @RequestParam(value = "isSharded", defaultValue = "false") boolean isSharded) {
        try {
            Map<String, Object> result = migrationService.checkSchema(tableName, taskId, isSharded);
            return ApiResponse.success(result);
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    @PostMapping("/create-table")
    public ApiResponse<String> createTable(
            @RequestParam("sourceTableName") String sourceTableName,
            @RequestParam("targetTableName") String targetTableName) {
        try {
            migrationService.createOrRecreateTable(sourceTableName, targetTableName);
            return ApiResponse.success("Table created successfully");
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    @PostMapping("/batch-create-sharded-tables")
    public ApiResponse<String> batchCreateShardedTables(
            @RequestParam("sourceTableName") String sourceTableName) {
        try {
            migrationService.batchCreateShardedTables(sourceTableName);
            return ApiResponse.success("All 100 sharded tables created successfully");
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    @PostMapping("/start-temp")
    public ApiResponse<String> startTemp(
            @RequestParam("taskId") String taskId,
            @RequestParam("tableName") String tableName,
            @RequestParam(value = "isSharded", defaultValue = "false") boolean isSharded) {
        String progressId = UUID.randomUUID().toString();
        String envId = com.oceanbase.migrator.config.EnvContextHolder.getEnvId();
        progressService.initTask(progressId);
        migrationService.startTempMigrationAsync(progressId, taskId, tableName, isSharded, envId);
        return ApiResponse.success(progressId);
    }

    @GetMapping("/verify")
    public ApiResponse<String> verify(
            @RequestParam("taskId") String taskId,
            @RequestParam("tableName") String tableName,
            @RequestParam("tempPrefix") String tempPrefix,
            @RequestParam(value="verifyFields", required=false) List<String> verifyFields,
            @RequestParam(value = "isSharded", defaultValue = "false") boolean isSharded) {
        String progressId = UUID.randomUUID().toString();
        String envId = com.oceanbase.migrator.config.EnvContextHolder.getEnvId();
        progressService.initTask(progressId);
        migrationService.verifyMigrationAsync(progressId, taskId, tableName, tempPrefix, verifyFields, isSharded, envId);
        return ApiResponse.success(progressId);
    }

    @PostMapping("/commit")
    public ApiResponse<String> commitMigration(
            @RequestParam(value = "taskId", required = false) String taskId,
            @RequestParam("tableName") String tableName,
            @RequestParam("tempPrefix") String tempPrefix,
            @RequestParam(value = "isSharded", defaultValue = "false") boolean isSharded) {
        String progressId = UUID.randomUUID().toString();
        String envId = com.oceanbase.migrator.config.EnvContextHolder.getEnvId();
        progressService.initTask(progressId);
        migrationService.commitMigrationAsync(progressId, taskId, tableName, tempPrefix, isSharded, envId);
        return ApiResponse.success(progressId);
    }

    @GetMapping("/migrated-tables")
    public ApiResponse<Set<String>> getMigratedTables(@RequestParam("taskId") String taskId) {
        Set<String> tables = migrationService.getMigratedTables(taskId);
        return ApiResponse.success(tables);
    }

    @GetMapping("/progress")
    public ApiResponse<ProgressService.ProgressInfo> getProgress(@RequestParam("progressId") String progressId) {
        ProgressService.ProgressInfo info = progressService.getProgress(progressId);
        if (info == null) {
            return ApiResponse.error("Task not found");
        }
        return ApiResponse.success(info);
    }

    @PostMapping("/cleanup-temp")
    public ApiResponse<String> cleanupTemp(
            @RequestParam("tempPrefix") String tempPrefix) {
        try {
            migrationService.cleanupTempTables(tempPrefix);
            return ApiResponse.success("Cleanup successful");
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    // ==========================================
    // 校验迁移结果 API (Verify Migration Results)
    // ==========================================
    @PostMapping("/verify-result/start")
    public ApiResponse<String> startVerifyResult(
            @RequestParam("taskId") String taskId,
            @RequestParam("tableNames") List<String> tableNames) {
        if (tableNames == null || tableNames.isEmpty()) {
            return ApiResponse.error("请至少勾选一张需要校验的表");
        }
        String progressId = UUID.randomUUID().toString();
        String envId = com.oceanbase.migrator.config.EnvContextHolder.getEnvId();
        progressService.initTask(progressId);
        migrationService.startVerifyResultAsync(progressId, taskId, tableNames, envId);
        return ApiResponse.success(progressId);
    }

    @GetMapping("/verify-result/table-details")
    public ApiResponse<Map<String, Object>> getTableVerifyDetails(
            @RequestParam("progressId") String progressId,
            @RequestParam("tableName") String tableName,
            @RequestParam(value = "filterStatus", defaultValue = "ALL") String filterStatus,
            @RequestParam(value = "searchKeyword", required = false) String searchKeyword,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "pageSize", defaultValue = "10") int pageSize) {
        try {
            Map<String, Object> details = migrationService.getTableVerifyDetails(progressId, tableName, filterStatus, searchKeyword, page, pageSize);
            return ApiResponse.success(details);
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    @GetMapping("/verify-result/schema-details")
    public ApiResponse<Object> getTableSchemaDetails(
            @RequestParam("progressId") String progressId,
            @RequestParam("tableName") String tableName) {
        try {
            Object details = migrationService.getTableSchemaDetails(progressId, tableName);
            return ApiResponse.success(details);
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }
}
