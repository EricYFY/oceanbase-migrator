package com.oceanbase.migrator.entity;

import lombok.Data;

@Data
public class EnvConfig {
    private String envId;
    private String envName;
    
    // 源数据库 (Source DB - e.g. GoldenDB / MySQL)
    private String sourceUrl;
    private String sourceUsername;
    private String sourcePassword;
    private String sourceDriver = "com.mysql.cj.jdbc.Driver";
    
    // 目标数据库 (Target DB - e.g. OceanBase)
    private String targetUrl;
    private String targetUsername;
    private String targetPassword;
    private String targetDriver = "com.mysql.cj.jdbc.Driver";
}
