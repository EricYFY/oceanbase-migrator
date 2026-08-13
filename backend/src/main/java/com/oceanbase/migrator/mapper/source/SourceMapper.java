package com.oceanbase.migrator.mapper.source;

import org.apache.ibatis.annotations.Param;
import java.util.List;
import java.util.Map;

public interface SourceMapper {
    List<String> getSourceTables();
    List<Map<String, Object>> getColumns(@Param("tableName") String tableName);
    Map<String, Object> getCreateTableDdl(@Param("tableName") String tableName);
    Long getTableRowCount(@Param("tableName") String tableName);
    List<String> getTaskCustomerNos(@Param("taskId") String taskId, @Param("limit") int limit, @Param("offset") int offset);
    List<Map<String, Object>> getFullTableData(@Param("tableName") String tableName, @Param("limit") int limit, @Param("offset") long offset);
    List<Map<String, Object>> getDataByCustNos(@Param("tableName") String tableName, @Param("custNos") List<String> custNos);
    List<Map<String, Object>> verifyMigrationAggregate(@Param("tableName") String tableName, @Param("verifyFields") List<String> verifyFields, @Param("custNos") List<String> custNos);
    Map<String, Object> verifyFullTableMigrationAggregate(@Param("tableName") String tableName, @Param("verifyFields") List<String> verifyFields);
    List<Map<String, Object>> getSampleData(@Param("tableName") String tableName, @Param("limit") int limit);
    void createTrackingTableIfNotExists();
    void insertTaskCustomersBatch(@Param("list") List<Map<String, String>> list);
    List<String> getTaskCustomerListPaginated(@Param("taskId") String taskId, @Param("limit") int limit, @Param("offset") int offset);
    Long getTaskCustomersCount(@Param("taskId") String taskId);
    List<String> getPrimaryKeyColumns(@Param("tableName") String tableName);
    List<Map<String, Object>> getDataByAssociatedCustNos(@Param("tableName") String tableName, @Param("assocTable") String assocTable, @Param("custNos") List<String> custNos);
    List<Map<String, Object>> verifyAssociatedMigrationAggregate(@Param("tableName") String tableName, @Param("assocTable") String assocTable, @Param("verifyFields") List<String> verifyFields, @Param("custNos") List<String> custNos);
    Long getAssociatedSourceDataCount(@Param("tableName") String tableName, @Param("assocTable") String assocTable, @Param("taskId") String taskId);
}
