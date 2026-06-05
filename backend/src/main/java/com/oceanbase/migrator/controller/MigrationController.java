package com.oceanbase.migrator.controller;

import com.oceanbase.migrator.dto.ApiResponse;
import com.oceanbase.migrator.service.MigrationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/migration")
@CrossOrigin(origins = "*")
public class MigrationController {

    @Autowired
    private MigrationService migrationService;

    @Value("${spring.datasource.source.jdbc-url}")
    private String sourceDbUrl;

    @Value("${spring.datasource.target.jdbc-url}")
    private String targetDbUrl;

    @GetMapping("/db-urls")
    public ApiResponse<Map<String, String>> getDbUrls() {
        Map<String, String> urls = new HashMap<>();
        urls.put("source", sourceDbUrl);
        urls.put("target", targetDbUrl);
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
            @RequestParam("sharding") boolean sharding) {
        try {
            Map<String, Object> result = migrationService.checkSchema(tableName, sharding);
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

    @PostMapping("/create-sharding-tables")
    public ApiResponse<String> createShardingTables(
            @RequestParam("tableName") String tableName) {
        try {
            migrationService.createShardingTables(tableName);
            return ApiResponse.success("一键创建分表成功");
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    @PostMapping("/start-temp")
    public ApiResponse<String> startTemp(
            @RequestParam("taskId") String taskId,
            @RequestParam("tableName") String tableName,
            @RequestParam("sharding") boolean sharding) {
        try {
            String tempPrefix = migrationService.startTempMigration(taskId, tableName, sharding);
            return ApiResponse.success(tempPrefix);
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    @GetMapping("/verify")
    public ApiResponse<Map<String, Object>> verify(
            @RequestParam("taskId") String taskId,
            @RequestParam("tableName") String tableName,
            @RequestParam("tempPrefix") String tempPrefix,
            @RequestParam("sharding") boolean sharding) {
        try {
            Map<String, Object> result = migrationService.verifyMigration(taskId, tableName, tempPrefix, sharding);
            return ApiResponse.success(result);
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    @PostMapping("/commit")
    public ApiResponse<String> commitMigration(
            @RequestParam("tableName") String tableName,
            @RequestParam("tempPrefix") String tempPrefix,
            @RequestParam("sharding") boolean sharding) {
        try {
            migrationService.commitMigration(tableName, tempPrefix, sharding);
            return ApiResponse.success("Migration committed successfully");
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    @PostMapping("/cleanup-temp")
    public ApiResponse<String> cleanupTemp(
            @RequestParam("tempPrefix") String tempPrefix,
            @RequestParam("sharding") boolean sharding) {
        try {
            migrationService.cleanupTempTables(tempPrefix, sharding);
            return ApiResponse.success("Cleanup successful");
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }
}
