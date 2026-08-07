package com.oceanbase.migrator.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.oceanbase.migrator.config.DataSourceConfig;
import com.oceanbase.migrator.entity.EnvConfig;
import com.zaxxer.hikari.HikariDataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import javax.sql.DataSource;
import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
public class EnvConfigService {

    public static final String DEFAULT_ENV_ID = "DEFAULT";
    private static final String ENVS_FILE_PATH = "envs.json";

    @Value("${spring.datasource.source.jdbc-url:}")
    private String defaultSourceUrl;

    @Value("${spring.datasource.source.username:}")
    private String defaultSourceUsername;

    @Value("${spring.datasource.source.password:}")
    private String defaultSourcePassword;

    @Value("${spring.datasource.target.jdbc-url:}")
    private String defaultTargetUrl;

    @Value("${spring.datasource.target.username:}")
    private String defaultTargetUsername;

    @Value("${spring.datasource.target.password:}")
    private String defaultTargetPassword;

    @Autowired
    @Lazy
    private DataSourceConfig.SourceRoutingDataSource sourceRoutingDataSource;

    @Autowired
    @Lazy
    private DataSourceConfig.TargetRoutingDataSource targetRoutingDataSource;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private List<EnvConfig> envList = new ArrayList<>();
    private final Map<String, DataSource> activeDataSources = new ConcurrentHashMap<>();

    @PostConstruct
    public void init() {
        loadFromFile();
        if (envList.isEmpty()) {
            // 创建默认环境
            EnvConfig defaultConfig = new EnvConfig();
            defaultConfig.setEnvId(DEFAULT_ENV_ID);
            defaultConfig.setEnvName("默认环境");
            defaultConfig.setSourceUrl(defaultSourceUrl);
            defaultConfig.setSourceUsername(defaultSourceUsername);
            defaultConfig.setSourcePassword(defaultSourcePassword);
            defaultConfig.setTargetUrl(defaultTargetUrl);
            defaultConfig.setTargetUsername(defaultTargetUsername);
            defaultConfig.setTargetPassword(defaultTargetPassword);
            envList.add(defaultConfig);
            saveToFile();
        }
        refreshDataSources();
    }

    private synchronized void loadFromFile() {
        File file = new File(ENVS_FILE_PATH);
        if (file.exists()) {
            try {
                envList = objectMapper.readValue(file, new TypeReference<List<EnvConfig>>() {});
                log.info("Loaded {} environments from {}", envList.size(), ENVS_FILE_PATH);
            } catch (IOException e) {
                log.error("Failed to read envs.json", e);
                envList = new ArrayList<>();
            }
        }
    }

    private synchronized void saveToFile() {
        try {
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(new File(ENVS_FILE_PATH), envList);
        } catch (IOException e) {
            log.error("Failed to write envs.json", e);
            throw new RuntimeException("无法保存环境配置到文件", e);
        }
    }

    public List<EnvConfig> getAllEnvs() {
        return envList;
    }

    public EnvConfig getEnvById(String envId) {
        if (envId == null || envId.trim().isEmpty()) {
            envId = DEFAULT_ENV_ID;
        }
        final String targetId = envId;
        return envList.stream()
                .filter(e -> e.getEnvId().equalsIgnoreCase(targetId))
                .findFirst()
                .orElseGet(() -> envList.isEmpty() ? null : envList.get(0));
    }

    public void addEnv(EnvConfig config) {
        if (envList.stream().anyMatch(e -> e.getEnvId().equalsIgnoreCase(config.getEnvId()))) {
            throw new RuntimeException("环境ID已存在: " + config.getEnvId());
        }
        envList.add(config);
        saveToFile();
        refreshDataSources();
    }

    public void updateEnv(EnvConfig config) {
        Optional<EnvConfig> opt = envList.stream().filter(e -> e.getEnvId().equalsIgnoreCase(config.getEnvId())).findFirst();
        if (!opt.isPresent()) {
            throw new RuntimeException("环境ID不存在: " + config.getEnvId());
        }
        EnvConfig existing = opt.get();
        envList.remove(existing);
        envList.add(config);
        saveToFile();
        refreshDataSources();
    }

    public void deleteEnv(String envId) {
        if (DEFAULT_ENV_ID.equalsIgnoreCase(envId)) {
            throw new RuntimeException("默认环境不能删除");
        }
        boolean removed = envList.removeIf(e -> e.getEnvId().equalsIgnoreCase(envId));
        if (removed) {
            saveToFile();
            refreshDataSources();
        }
    }

    public void testConnection(String url, String username, String password, String driverClassName) {
        if (url == null || url.trim().isEmpty()) {
            throw new RuntimeException("JDBC URL 不能为空");
        }
        String driver = (driverClassName != null && !driverClassName.trim().isEmpty()) ? driverClassName.trim() : "com.mysql.cj.jdbc.Driver";
        try {
            Class.forName(driver);
        } catch (ClassNotFoundException e) {
            throw new RuntimeException("无法加载数据库驱动类: " + driver);
        }

        Properties props = new Properties();
        if (username != null) props.put("user", username);
        if (password != null) props.put("password", password);
        props.put("connectTimeout", "5000");

        try (java.sql.Connection conn = java.sql.DriverManager.getConnection(url, props)) {
            try (java.sql.Statement stmt = conn.createStatement()) {
                stmt.executeQuery("SELECT 1");
            }
        } catch (Exception e) {
            throw new RuntimeException("数据库连接失败: " + e.getMessage());
        }
    }

    public synchronized void refreshDataSources() {
        Map<Object, Object> sourceDsMap = new HashMap<>();
        Map<Object, Object> targetDsMap = new HashMap<>();

        for (EnvConfig config : envList) {
            String sourceKey = config.getEnvId() + "_source";
            String targetKey = config.getEnvId() + "_target";

            DataSource sourceDs = createHikariDataSource(
                    config.getSourceUrl(),
                    config.getSourceUsername(),
                    config.getSourcePassword(),
                    config.getSourceDriver(),
                    sourceKey
            );
            DataSource targetDs = createHikariDataSource(
                    config.getTargetUrl(),
                    config.getTargetUsername(),
                    config.getTargetPassword(),
                    config.getTargetDriver(),
                    targetKey
            );

            sourceDsMap.put(sourceKey, sourceDs);
            targetDsMap.put(targetKey, targetDs);
        }

        if (sourceRoutingDataSource != null) {
            sourceRoutingDataSource.setTargetDataSources(sourceDsMap);
            sourceRoutingDataSource.afterPropertiesSet();
        }
        if (targetRoutingDataSource != null) {
            targetRoutingDataSource.setTargetDataSources(targetDsMap);
            targetRoutingDataSource.afterPropertiesSet();
        }
    }

    private DataSource createHikariDataSource(String url, String username, String password, String driverClassName, String poolName) {
        HikariDataSource ds = new HikariDataSource();
        ds.setJdbcUrl(url);
        ds.setUsername(username);
        ds.setPassword(password);
        ds.setDriverClassName((driverClassName != null && !driverClassName.trim().isEmpty()) ? driverClassName : "com.mysql.cj.jdbc.Driver");
        ds.setPoolName(poolName);
        ds.setMaximumPoolSize(10);
        ds.setMinimumIdle(2);
        ds.setConnectionTimeout(30000);
        return ds;
    }
}
