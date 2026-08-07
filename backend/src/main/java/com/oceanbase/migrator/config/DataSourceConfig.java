package com.oceanbase.migrator.config;

import com.oceanbase.migrator.service.EnvConfigService;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;

import javax.sql.DataSource;
import java.util.HashMap;

@Configuration
public class DataSourceConfig {

    public static class SourceRoutingDataSource extends AbstractRoutingDataSource {
        public SourceRoutingDataSource() {
            setTargetDataSources(new HashMap<>());
        }

        @Override
        public void afterPropertiesSet() {
            try {
                super.afterPropertiesSet();
            } catch (IllegalArgumentException ignored) {}
        }

        @Override
        protected Object determineCurrentLookupKey() {
            String envId = EnvContextHolder.getEnvId();
            if (envId == null || envId.trim().isEmpty()) {
                return EnvConfigService.DEFAULT_ENV_ID + "_source";
            }
            return envId.trim() + "_source";
        }
    }

    public static class TargetRoutingDataSource extends AbstractRoutingDataSource {
        public TargetRoutingDataSource() {
            setTargetDataSources(new HashMap<>());
        }

        @Override
        public void afterPropertiesSet() {
            try {
                super.afterPropertiesSet();
            } catch (IllegalArgumentException ignored) {}
        }

        @Override
        protected Object determineCurrentLookupKey() {
            String envId = EnvContextHolder.getEnvId();
            if (envId == null || envId.trim().isEmpty()) {
                return EnvConfigService.DEFAULT_ENV_ID + "_target";
            }
            return envId.trim() + "_target";
        }
    }

    @Primary
    @Bean(name = "sourceDataSource")
    public SourceRoutingDataSource sourceDataSource() {
        return new SourceRoutingDataSource();
    }

    @Bean(name = "targetDataSource")
    public TargetRoutingDataSource targetDataSource() {
        return new TargetRoutingDataSource();
    }

    @Configuration
    @MapperScan(basePackages = "com.oceanbase.migrator.mapper.source", sqlSessionTemplateRef = "sourceSqlSessionTemplate")
    public static class SourceMyBatisConfig {
        @Primary
        @Bean(name = "sourceSqlSessionFactory")
        public SqlSessionFactory sourceSqlSessionFactory(@Qualifier("sourceDataSource") DataSource dataSource) throws Exception {
            SqlSessionFactoryBean bean = new SqlSessionFactoryBean();
            bean.setDataSource(dataSource);
            bean.setMapperLocations(new PathMatchingResourcePatternResolver().getResources("classpath:mapper/source/*.xml"));
            org.apache.ibatis.session.Configuration configuration = new org.apache.ibatis.session.Configuration();
            configuration.setCallSettersOnNulls(true);
            bean.setConfiguration(configuration);
            return bean.getObject();
        }

        @Primary
        @Bean(name = "sourceSqlSessionTemplate")
        public SqlSessionTemplate sourceSqlSessionTemplate(@Qualifier("sourceSqlSessionFactory") SqlSessionFactory sqlSessionFactory) {
            return new SqlSessionTemplate(sqlSessionFactory);
        }
    }

    @Configuration
    @MapperScan(basePackages = "com.oceanbase.migrator.mapper.target", sqlSessionTemplateRef = "targetSqlSessionTemplate")
    public static class TargetMyBatisConfig {
        @Bean(name = "targetSqlSessionFactory")
        public SqlSessionFactory targetSqlSessionFactory(@Qualifier("targetDataSource") DataSource dataSource) throws Exception {
            SqlSessionFactoryBean bean = new SqlSessionFactoryBean();
            bean.setDataSource(dataSource);
            bean.setMapperLocations(new PathMatchingResourcePatternResolver().getResources("classpath:mapper/target/*.xml"));
            org.apache.ibatis.session.Configuration configuration = new org.apache.ibatis.session.Configuration();
            configuration.setCallSettersOnNulls(true);
            bean.setConfiguration(configuration);
            return bean.getObject();
        }

        @Bean(name = "targetSqlSessionTemplate")
        public SqlSessionTemplate targetSqlSessionTemplate(@Qualifier("targetSqlSessionFactory") SqlSessionFactory sqlSessionFactory) {
            return new SqlSessionTemplate(sqlSessionFactory);
        }
    }
}
