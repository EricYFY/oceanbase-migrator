package com.oceanbase.migrator.controller;

import com.oceanbase.migrator.config.EnvContextHolder;
import com.oceanbase.migrator.dto.ApiResponse;
import com.oceanbase.migrator.service.MigrationService;
import com.oceanbase.migrator.service.ProgressService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 校验迁移结果控制器 (Verify Migration Results Controller)
 * 独立负责全库/多表迁移后的结构与数据核验
 */
@RestController
@RequestMapping({"/api/verify-result", "/api/migration/verify-result"})
@CrossOrigin(origins = "*")
public class VerifyResultController {

    @Autowired
    private MigrationService migrationService;

    @Autowired
    private ProgressService progressService;

    /**
     * 启动多表迁移结果异步校验
     */
    @PostMapping("/start")
    public ApiResponse<String> startVerifyResult(
            @RequestParam("taskId") String taskId,
            @RequestParam("tableNames") List<String> tableNames) {
        if (tableNames == null || tableNames.isEmpty()) {
            return ApiResponse.error("请至少勾选一张需要校验的表");
        }
        String progressId = UUID.randomUUID().toString();
        String envId = EnvContextHolder.getEnvId();
        progressService.initTask(progressId);
        migrationService.startVerifyResultAsync(progressId, taskId, tableNames, envId);
        return ApiResponse.success(progressId);
    }

    /**
     * 查询单表数据核验明细（支持状态筛选、关键词搜索与分页）
     */
    @GetMapping("/table-details")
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

    /**
     * 查询单表结构核验明细（包含普通表结构差异及 tbsp_data 100 分表概览）
     */
    @GetMapping("/schema-details")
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
