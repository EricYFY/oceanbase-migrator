package com.oceanbase.migrator.controller;

import com.oceanbase.migrator.dto.ApiResponse;
import com.oceanbase.migrator.entity.EnvConfig;
import com.oceanbase.migrator.service.EnvConfigService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/env")
@CrossOrigin(origins = "*")
public class EnvConfigController {

    @Autowired
    private EnvConfigService envConfigService;

    @GetMapping("/list")
    public ApiResponse<List<EnvConfig>> list() {
        return ApiResponse.success(envConfigService.getAllEnvs());
    }

    @PostMapping("/add")
    public ApiResponse<Void> add(@RequestBody EnvConfig config) {
        try {
            envConfigService.addEnv(config);
            return ApiResponse.success(null);
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    @PostMapping("/update")
    public ApiResponse<Void> update(@RequestBody EnvConfig config) {
        try {
            envConfigService.updateEnv(config);
            return ApiResponse.success(null);
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    @PostMapping("/delete")
    public ApiResponse<Void> delete(@RequestParam String envId) {
        try {
            envConfigService.deleteEnv(envId);
            return ApiResponse.success(null);
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }

    @PostMapping("/test-connection")
    public ApiResponse<String> testConnection(
            @RequestParam("url") String url,
            @RequestParam(value = "username", required = false) String username,
            @RequestParam(value = "password", required = false) String password,
            @RequestParam(value = "driverClassName", required = false) String driverClassName) {
        try {
            envConfigService.testConnection(url, username, password, driverClassName);
            return ApiResponse.success("数据库连接测试成功！");
        } catch (Exception e) {
            return ApiResponse.error(e.getMessage());
        }
    }
}
