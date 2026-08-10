package com.oceanbase.migrator.controller;

import com.oceanbase.migrator.dto.ApiResponse;
import com.oceanbase.migrator.service.TechMigrationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/tech-migration")
@CrossOrigin(origins = "*")
public class TechMigrationController {

    @Autowired
    private TechMigrationService techMigrationService;

    @GetMapping("/tables")
    public ApiResponse<List<String>> getSourceTables() {
        try {
            return ApiResponse.success(techMigrationService.getSourceTables());
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    @PostMapping("/verify-tables")
    public ApiResponse<List<Map<String, Object>>> verifyTables(@RequestBody List<String> tableNames) {
        try {
            List<Map<String, Object>> results = new ArrayList<>();
            for (String tableName : tableNames) {
                results.add(techMigrationService.verifyTechTable(tableName));
            }
            return ApiResponse.success(results);
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    @PostMapping("/migrate-table")
    public ApiResponse<Map<String, Object>> migrateTable(@RequestParam("tableName") String tableName) {
        try {
            return ApiResponse.success(techMigrationService.migrateTechTableDirectly(tableName));
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    @PostMapping("/migrate-tables-batch")
    public ApiResponse<List<Map<String, Object>>> migrateTablesBatch(@RequestBody List<String> tableNames) {
        try {
            List<Map<String, Object>> results = new ArrayList<>();
            for (String tableName : tableNames) {
                results.add(techMigrationService.migrateTechTableDirectly(tableName));
            }
            return ApiResponse.success(results);
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    @PostMapping("/create-table-only")
    public ApiResponse<Map<String, Object>> createTableOnly(@RequestParam("tableName") String tableName) {
        try {
            return ApiResponse.success(techMigrationService.createTableOnly(tableName));
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }
}
