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

    // ==========================================
    // 导出目标库技术表 SQL 接口 (DDL / DML 独立导出)
    // ==========================================

    @GetMapping("/target-tables")
    public ApiResponse<List<String>> getTargetTables() {
        try {
            return ApiResponse.success(techMigrationService.getTargetTables());
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    // --- 1. DDL 独立导出与预览 ---

    @PostMapping("/export-sql/ddl-preview")
    public ApiResponse<Map<String, Object>> previewDdl(@RequestBody List<String> tableNames) {
        if (tableNames == null || tableNames.isEmpty()) {
            return ApiResponse.error("请至少勾选一张表");
        }
        try {
            return ApiResponse.success(techMigrationService.previewDdl(tableNames));
        } catch (Exception e) {
            return ApiResponse.error("生成 DDL 预览失败: " + e.getMessage());
        }
    }

    @PostMapping("/export-sql/ddl")
    public void exportDdl(
            @RequestBody List<String> tableNames,
            javax.servlet.http.HttpServletResponse response) {
        if (tableNames == null || tableNames.isEmpty()) {
            response.setStatus(400);
            return;
        }
        try {
            response.setContentType("text/plain; charset=UTF-8");
            response.setHeader("Content-Disposition", "attachment; filename=\"ddl.sql\"");
            techMigrationService.exportDdlFile(tableNames, response.getOutputStream());
        } catch (Exception e) {
            response.setStatus(500);
        }
    }

    // --- 2. DML 独立导出与预览 ---

    @PostMapping("/export-sql/dml-preview")
    public ApiResponse<Map<String, Object>> previewDml(@RequestBody List<String> tableNames) {
        if (tableNames == null || tableNames.isEmpty()) {
            return ApiResponse.error("请至少勾选一张表");
        }
        try {
            return ApiResponse.success(techMigrationService.getDmlExportPlanMetadata(tableNames));
        } catch (Exception e) {
            return ApiResponse.error("生成 DML 规划失败: " + e.getMessage());
        }
    }

    @PostMapping("/export-sql/dml-zip")
    public void exportDmlZip(
            @RequestBody List<String> tableNames,
            javax.servlet.http.HttpServletResponse response) {
        if (tableNames == null || tableNames.isEmpty()) {
            response.setStatus(400);
            return;
        }
        try {
            String timeStr = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss").format(new java.util.Date());
            String zipFileName = "tech_tables_dml_" + timeStr + ".zip";
            response.setContentType("application/zip");
            response.setHeader("Content-Disposition", "attachment; filename=\"" + zipFileName + "\"");
            techMigrationService.exportDmlZip(tableNames, response.getOutputStream());
        } catch (Exception e) {
            response.setStatus(500);
        }
    }

    // --- 3. 单文件通用下载 ---

    @PostMapping("/export-sql/single")
    public void exportSingleSql(
            @RequestParam("fileName") String fileName,
            @RequestBody List<String> tableNames,
            javax.servlet.http.HttpServletResponse response) {
        if (tableNames == null || tableNames.isEmpty() || fileName == null) {
            response.setStatus(400);
            return;
        }
        try {
            response.setContentType("text/plain; charset=UTF-8");
            response.setHeader("Content-Disposition", "attachment; filename=\"" + fileName + "\"");
            techMigrationService.exportSingleFile(tableNames, fileName, response.getOutputStream());
        } catch (Exception e) {
            response.setStatus(500);
        }
    }
}
