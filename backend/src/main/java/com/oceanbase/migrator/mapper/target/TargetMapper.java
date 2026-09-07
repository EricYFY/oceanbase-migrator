package com.oceanbase.migrator.mapper.target;

import org.apache.ibatis.annotations.Param;
import java.util.List;
import java.util.Map;

public interface TargetMapper {
    void executeDdl(@Param("ddl") String ddl);
    void dropTableIfExists(@Param("tableName") String tableName);
    void batchInsert(@Param("tableName") String tableName, @Param("columns") List<String> columns, @Param("rowsArgs") List<List<Object>> rowsArgs);
    Long getTableRowCount(@Param("tableName") String tableName);
    List<Map<String, Object>> verifyMigrationAggregate(@Param("tableName") String tableName, @Param("verifyFields") List<String> verifyFields, @Param("custNos") List<String> custNos);
    Map<String, Object> verifyFullTableMigrationAggregate(@Param("tableName") String tableName, @Param("verifyFields") List<String> verifyFields);
    List<Map<String, Object>> getSampleData(@Param("tableName") String tableName, @Param("limit") int limit);
    List<Map<String, Object>> getDataByCustNos(@Param("tableName") String tableName, @Param("custNos") List<String> custNos);
    List<Map<String, Object>> getDataByPk(@Param("tableName") String tableName, @Param("pkColumn") String pkColumn, @Param("pkValues") List<Object> pkValues);
    List<Map<String, Object>> getColumns(@Param("tableName") String tableName);
    List<Map<String, Object>> getFullTableData(@Param("tableName") String tableName, @Param("limit") int limit, @Param("offset") long offset);
    List<Map<String, Object>> getDataByCompositePk(@Param("tableName") String tableName, @Param("pkColumns") List<String> pkColumns, @Param("rowsPkValues") List<List<Object>> rowsPkValues);
    void insertSelect(@Param("targetTable") String targetTable, @Param("sourceTable") String sourceTable, @Param("columns") List<String> columns);
    List<Map<String, Object>> getAllSubTablesColumns(@Param("prefix") String prefix);
    List<Map<String, Object>> getAllSubTablesRows(@Param("prefix") String prefix);
    List<String> getTargetTables();
    Map<String, Object> getCreateTableDdl(@Param("tableName") String tableName);
}
