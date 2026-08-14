package com.oceanbase.migrator.service;

import com.oceanbase.migrator.mapper.source.SourceMapper;
import com.oceanbase.migrator.mapper.target.TargetMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Slf4j
@Service
public class MigrationService {

    @Autowired
    private SourceMapper sourceMapper;

    @Autowired
    private TargetMapper targetMapper;

    @Autowired
    private ProgressService progressService;

    private final Map<String, Set<String>> taskMigratedTablesMap = new ConcurrentHashMap<>();

    public List<String> getSourceTables() {
        return sourceMapper.getSourceTables();
    }

    public void recordMigratedTable(String taskId, String tableName) {
        if (taskId != null && tableName != null) {
            taskMigratedTablesMap.computeIfAbsent(taskId, k -> ConcurrentHashMap.newKeySet()).add(tableName);
        }
    }

    public Set<String> getMigratedTables(String taskId) {
        if (taskId == null) return Collections.emptySet();
        return taskMigratedTablesMap.getOrDefault(taskId, Collections.emptySet());
    }

    public Map<String, Object> checkSchema(String tableName, String taskId, boolean isSharded) {
        Map<String, Object> result = new HashMap<>();

        // 1. Check source table
        List<Map<String, Object>> sourceColumns = sourceMapper.getColumns(tableName);
        if (sourceColumns.isEmpty()) {
            throw new RuntimeException("源数据库中不存在表：" + tableName);
        }
        Map<String, Object> ddlMap = sourceMapper.getCreateTableDdl(tableName);
        String sourceDdl = ddlMap != null ? (String) ddlMap.get("Create Table") : null;

        Long sourceDataCount = 0L;
        if ("tbsp_data".equalsIgnoreCase(tableName)) {
            if (taskId != null && !taskId.trim().isEmpty()) {
                try {
                    Long assocCount = sourceMapper.getAssociatedSourceDataCount(tableName, "itsp_jnl", taskId);
                    if (assocCount != null) sourceDataCount = assocCount;
                } catch (Exception e) {
                    log.warn("获取 tbsp_data 关联统计数失败", e);
                }
            }
        } else {
            try {
                sourceDataCount = sourceMapper.getTableRowCount(tableName);
            } catch (Exception e) {
                log.warn("获取源表数据量失败: " + tableName, e);
            }
        }

        // 2. Check target table(s)
        List<Map<String, Object>> targetStatusList = new ArrayList<>();
        boolean canProceed = true;

        if (!isSharded) {
            Map<String, Object> st = checkSingleTargetTable(sourceColumns, tableName);
            targetStatusList.add(st);
            if (!"MATCH".equals(st.get("status"))) {
                canProceed = false;
            }
            result.put("isSharded", false);
        } else {
            // High performance sharded check: fetch target sub-tables columns & rows in 2 single SQL queries
            List<Map<String, Object>> allTargetCols = new ArrayList<>();
            List<Map<String, Object>> allTargetRows = new ArrayList<>();
            try {
                allTargetCols = targetMapper.getAllSubTablesColumns(tableName);
                allTargetRows = targetMapper.getAllSubTablesRows(tableName);
            } catch (Exception e) {
                log.warn("获取目标库分表列及数据量信息失败", e);
            }

            Map<String, List<Map<String, Object>>> subTableColsMap = new HashMap<>();
            for (Map<String, Object> col : allTargetCols) {
                String tName = (String) col.get("TABLE_NAME");
                if (tName != null) {
                    subTableColsMap.computeIfAbsent(tName, k -> new ArrayList<>()).add(col);
                }
            }

            Map<String, Long> subTableRowsMap = new HashMap<>();
            for (Map<String, Object> r : allTargetRows) {
                String tName = (String) r.get("table_name_val");
                Long rCount = r.get("record_count") != null ? ((Number) r.get("record_count")).longValue() : 0L;
                if (tName != null) {
                    subTableRowsMap.put(tName, rCount);
                }
            }

            int matchCount = 0;
            int missingCount = 0;
            int diffCount = 0;
            List<Map<String, Object>> shardedDetails = new ArrayList<>();

            for (int i = 0; i < 100; i++) {
                String subTableName = String.format("%s_%02d", tableName, i);
                List<Map<String, Object>> targetCols = subTableColsMap.get(subTableName);
                Long dCount = subTableRowsMap.getOrDefault(subTableName, 0L);

                Map<String, Object> st = new HashMap<>();
                st.put("tableName", subTableName);
                st.put("isSharded", true);
                st.put("dataCount", dCount);

                if (targetCols == null || targetCols.isEmpty()) {
                    st.put("status", "MISSING");
                    st.put("columnDiffs", new ArrayList<>());
                    st.put("matchCount", 0);
                    st.put("typeDiffCount", 0);
                    st.put("sourceOnlyCount", sourceColumns.size());
                    st.put("targetOnlyCount", 0);
                    missingCount++;
                } else {
                    List<Map<String, Object>> columnDiffs = buildColumnDiffList(tableName, sourceColumns, targetCols);
                    long mCnt = columnDiffs.stream().filter(d -> "MATCH".equals(d.get("diffType"))).count();
                    long tDiff = columnDiffs.stream().filter(d -> "TYPE_DIFF".equals(d.get("diffType"))).count();
                    long sOnly = columnDiffs.stream().filter(d -> "SOURCE_ONLY".equals(d.get("diffType"))).count();
                    long tOnly = columnDiffs.stream().filter(d -> "TARGET_ONLY".equals(d.get("diffType"))).count();

                    boolean isSchemaMatch = (tDiff == 0 && sOnly == 0 && tOnly == 0);
                    if (!isSchemaMatch) {
                        st.put("status", dCount > 0 ? "DIFF_WITH_DATA" : "DIFF_NO_DATA");
                    } else {
                        st.put("status", "MATCH");
                    }
                    st.put("columnDiffs", columnDiffs);
                    st.put("matchCount", mCnt);
                    st.put("typeDiffCount", tDiff);
                    st.put("sourceOnlyCount", sOnly);
                    st.put("targetOnlyCount", tOnly);

                    if (isSchemaMatch) matchCount++;
                    else diffCount++;
                }
                shardedDetails.add(st);
            }

            canProceed = (matchCount == 100);

            Map<String, Object> summaryStatus = new HashMap<>();
            summaryStatus.put("tableName", tableName + " (100分表模式: 00~99)");
            summaryStatus.put("isSharded", true);
            summaryStatus.put("status", canProceed ? "MATCH" : (missingCount > 0 ? "MISSING" : "DIFF_NO_DATA"));
            summaryStatus.put("dataCount", 0);
            summaryStatus.put("missingCount", missingCount);
            summaryStatus.put("diffCount", diffCount);
            summaryStatus.put("matchCount", matchCount);
            targetStatusList.add(summaryStatus);

            result.put("isSharded", true);
            result.put("shardedMatchCount", matchCount);
            result.put("shardedMissingCount", missingCount);
            result.put("shardedDiffCount", diffCount);
            result.put("shardedDetails", shardedDetails);
        }

        boolean hasCustNo = sourceColumns.stream().anyMatch(c -> "CUST_NO".equalsIgnoreCase((String) c.get("COLUMN_NAME")));

        result.put("sourceTableName", tableName);
        result.put("sourceDdl", sourceDdl);
        result.put("sourceDataCount", sourceDataCount);
        result.put("targetStatusList", targetStatusList);
        result.put("canProceed", canProceed);
        result.put("hasCustNo", hasCustNo);
        result.put("sourceColumns", sourceColumns);
        if (taskId != null) {
            result.put("isMigrated", getMigratedTables(taskId).contains(tableName));
        }

        return result;
    }

    public Map<String, Object> checkSchema(String tableName, boolean isSharded) {
        return checkSchema(tableName, null, isSharded);
    }

    public Map<String, Object> checkSchema(String tableName) {
        return checkSchema(tableName, false);
    }

    public void batchCreateShardedTables(String sourceTableName) {
        Map<String, Object> ddlMap = sourceMapper.getCreateTableDdl(sourceTableName);
        String sourceDdl = ddlMap != null ? (String) ddlMap.get("Create Table") : null;
        if (sourceDdl == null) {
            throw new RuntimeException("源表 DDL 解析失败：" + sourceTableName);
        }
        for (int i = 0; i < 100; i++) {
            String targetSubTable = String.format("%s_%02d", sourceTableName, i);
            createOrRecreateTable(sourceTableName, targetSubTable);
        }
    }

    private Map<String, Object> checkSingleTargetTable(List<Map<String, Object>> sourceColumns, String targetTableName) {
        Map<String, Object> status = new HashMap<>();
        status.put("tableName", targetTableName);

        List<Map<String, Object>> targetColumns = targetMapper.getColumns(targetTableName);
        if (targetColumns.isEmpty()) {
            status.put("status", "MISSING");
            status.put("dataCount", 0);
            status.put("columnDiffs", new ArrayList<>());
            status.put("matchCount", 0);
            status.put("typeDiffCount", 0);
            status.put("sourceOnlyCount", sourceColumns.size());
            status.put("targetOnlyCount", 0);
            return status;
        }

        List<Map<String, Object>> columnDiffs = buildColumnDiffList(sourceColumns, targetColumns);
        long matchCount = columnDiffs.stream().filter(d -> "MATCH".equals(d.get("diffType"))).count();
        long typeDiffCount = columnDiffs.stream().filter(d -> "TYPE_DIFF".equals(d.get("diffType"))).count();
        long sourceOnlyCount = columnDiffs.stream().filter(d -> "SOURCE_ONLY".equals(d.get("diffType"))).count();
        long targetOnlyCount = columnDiffs.stream().filter(d -> "TARGET_ONLY".equals(d.get("diffType"))).count();

        boolean isSchemaMatch = (typeDiffCount == 0 && sourceOnlyCount == 0 && targetOnlyCount == 0);
        Long count = targetMapper.getTableRowCount(targetTableName);

        if (!isSchemaMatch) {
            status.put("status", count != null && count > 0 ? "DIFF_WITH_DATA" : "DIFF_NO_DATA");
        } else {
            status.put("status", "MATCH");
        }
        status.put("dataCount", count != null ? count : 0);
        status.put("columnDiffs", columnDiffs);
        status.put("matchCount", matchCount);
        status.put("typeDiffCount", typeDiffCount);
        status.put("sourceOnlyCount", sourceOnlyCount);
        status.put("targetOnlyCount", targetOnlyCount);

        return status;
    }

    private List<Map<String, Object>> buildColumnDiffList(List<Map<String, Object>> sourceColumns, List<Map<String, Object>> targetColumns) {
        return buildColumnDiffList(null, sourceColumns, targetColumns);
    }

    private List<Map<String, Object>> buildColumnDiffList(String sourceTableName, List<Map<String, Object>> sourceColumns, List<Map<String, Object>> targetColumns) {
        boolean isTbspData = "tbsp_data".equalsIgnoreCase(sourceTableName);
        Map<String, Map<String, Object>> targetColMap = new LinkedHashMap<>();
        for (Map<String, Object> tCol : targetColumns) {
            String name = (String) tCol.get("COLUMN_NAME");
            if (name != null) {
                targetColMap.put(name.toUpperCase(), tCol);
            }
        }

        Set<String> matchedTargetCols = new HashSet<>();
        List<Map<String, Object>> diffList = new ArrayList<>();

        for (Map<String, Object> sCol : sourceColumns) {
            String sName = (String) sCol.get("COLUMN_NAME");
            String sType = (String) sCol.get("COLUMN_TYPE");
            if (sName == null) continue;

            Map<String, Object> diffItem = new HashMap<>();
            diffItem.put("sourceColName", sName);
            diffItem.put("sourceColType", sType != null ? sType : "");

            Map<String, Object> tCol = targetColMap.get(sName.toUpperCase());
            if (tCol != null) {
                matchedTargetCols.add(sName.toUpperCase());
                String tName = (String) tCol.get("COLUMN_NAME");
                String tType = (String) tCol.get("COLUMN_TYPE");
                diffItem.put("targetColName", tName);
                diffItem.put("targetColType", tType != null ? tType : "");

                if (Objects.equals(sType, tType) || (sType != null && tType != null && sType.equalsIgnoreCase(tType))) {
                    diffItem.put("diffType", "MATCH");
                } else {
                    diffItem.put("diffType", "TYPE_DIFF");
                }
            } else {
                diffItem.put("targetColName", "-");
                diffItem.put("targetColType", "-");
                diffItem.put("diffType", "SOURCE_ONLY");
            }
            diffList.add(diffItem);
        }

        for (Map<String, Object> tCol : targetColumns) {
            String tName = (String) tCol.get("COLUMN_NAME");
            String tType = (String) tCol.get("COLUMN_TYPE");
            if (tName == null) continue;

            if (!matchedTargetCols.contains(tName.toUpperCase())) {
                Map<String, Object> diffItem = new HashMap<>();
                if (isTbspData && "CUST_NO".equalsIgnoreCase(tName)) {
                    diffItem.put("sourceColName", "CUST_NO (关联填充)");
                    diffItem.put("sourceColType", tType != null ? tType : "VARCHAR(64)");
                    diffItem.put("targetColName", tName);
                    diffItem.put("targetColType", tType != null ? tType : "");
                    diffItem.put("diffType", "MATCH");
                } else {
                    diffItem.put("sourceColName", "-");
                    diffItem.put("sourceColType", "-");
                    diffItem.put("targetColName", tName);
                    diffItem.put("targetColType", tType != null ? tType : "");
                    diffItem.put("diffType", "TARGET_ONLY");
                }
                diffList.add(diffItem);
            }
        }

        return diffList;
    }

    public void createOrRecreateTable(String sourceTableName, String targetTableName) {
        Map<String, Object> ddlMap = sourceMapper.getCreateTableDdl(sourceTableName);
        String sourceDdl = ddlMap != null ? (String) ddlMap.get("Create Table") : null;
        if (sourceDdl == null) {
            throw new RuntimeException("Source table DDL not found");
        }
        
        String targetDdl = sourceDdl.replaceFirst("CREATE TABLE `?" + sourceTableName + "`?", "CREATE TABLE `" + targetTableName + "`");
        if ("tbsp_data".equalsIgnoreCase(sourceTableName) && !targetDdl.toUpperCase().contains("`CUST_NO`")) {
            int firstParen = targetDdl.indexOf("(");
            if (firstParen > 0) {
                targetDdl = targetDdl.substring(0, firstParen + 1) + "`CUST_NO` VARCHAR(64) DEFAULT NULL, " + targetDdl.substring(firstParen + 1);
            }
        }

        try {
            targetMapper.dropTableIfExists(targetTableName);
            targetMapper.executeDdl(targetDdl);
        } catch (Exception e) {
            throw new RuntimeException("Failed to create table " + targetTableName + ": " + e.getMessage());
        }
    }

    @Async
    public void startTempMigrationAsync(String progressId, String taskId, String tableName, boolean isSharded, String envId) {
        if (envId != null && !envId.trim().isEmpty()) {
            com.oceanbase.migrator.config.EnvContextHolder.setEnvId(envId);
        }
        try {
            String tempPrefix = startTempMigrationInternal(progressId, taskId, tableName, isSharded);
            progressService.completeTask(progressId, tempPrefix, "预迁移成功");
        } catch (Exception e) {
            log.error("预迁移异步任务抛出异常", e);
            progressService.failTask(progressId, e.getMessage());
        } finally {
            com.oceanbase.migrator.config.EnvContextHolder.clear();
        }
    }

    private String startTempMigrationInternal(String progressId, String taskId, String tableName, boolean isSharded) {
        String tempPrefix = "temp_" + tableName + "_" + taskId.substring(0, 8);
        List<Map<String, Object>> columnsInfo = sourceMapper.getColumns(tableName);
        List<String> columns = columnsInfo.stream().map(c -> (String) c.get("COLUMN_NAME")).collect(Collectors.toList());

        boolean isTbspData = "tbsp_data".equalsIgnoreCase(tableName);
        if (isTbspData && columns.stream().noneMatch("CUST_NO"::equalsIgnoreCase)) {
            columns.add("CUST_NO");
        }

        if (!isSharded) {
            createOrRecreateTable(tableName, tempPrefix);
        } else {
            for (int i = 0; i < 100; i++) {
                String tempSubTable = String.format("%s_%02d", tempPrefix, i);
                createOrRecreateTable(tableName, tempSubTable);
            }
        }

        boolean hasCustNo = columnsInfo.stream().anyMatch(c -> "CUST_NO".equalsIgnoreCase((String) c.get("COLUMN_NAME")));

        if (hasCustNo || isTbspData) {
            int pageSize = 1000;
            int offset = 0;
            Long totalCount = sourceMapper.getTaskCustomersCount(taskId);
            if (totalCount == null) totalCount = 1L;

            while (true) {
                List<String> custNos = sourceMapper.getTaskCustomerNos(taskId, pageSize, offset);
                if (custNos.isEmpty()) break;

                int percent = (int) (10 + ((double) offset / totalCount) * 80);
                progressService.updateProgress(progressId, percent, "正在迁移客户数据: 已处理 " + offset + " 个");

                if (!isSharded) {
                    copyData(tableName, tempPrefix, custNos, columns, isTbspData);
                } else {
                    copyDataSharded(tableName, tempPrefix, custNos, columns, isTbspData);
                }
                offset += pageSize;
            }
        } else {
            // Full table copy
            int pageSize = 1000;
            long offset = 0;
            while (true) {
                List<Map<String, Object>> rows = sourceMapper.getFullTableData(tableName, pageSize, offset);
                if (rows.isEmpty()) break;

                progressService.updateProgress(progressId, (int)(10 + (offset % 80)), "正在迁移全表数据: 已处理 " + offset + " 条");

                if (!isSharded) {
                    insertRowsToTarget(tempPrefix, columns, rows);
                } else {
                    Map<String, List<Map<String, Object>>> shardedRowMap = new HashMap<>();
                    for (Map<String, Object> row : rows) {
                        String custNo = row.get("CUST_NO") != null ? row.get("CUST_NO").toString() : null;
                        int suffixNum = 0;
                        if (custNo != null && custNo.length() >= 2) {
                            try {
                                suffixNum = Math.abs(Integer.parseInt(custNo.substring(custNo.length() - 2)));
                            } catch (Exception ignored) {}
                        }
                        String subTemp = String.format("%s_%02d", tempPrefix, suffixNum % 100);
                        shardedRowMap.computeIfAbsent(subTemp, k -> new ArrayList<>()).add(row);
                    }
                    for (Map.Entry<String, List<Map<String, Object>>> entry : shardedRowMap.entrySet()) {
                        insertRowsToTarget(entry.getKey(), columns, entry.getValue());
                    }
                }
                offset += pageSize;
            }
        }
        progressService.updateProgress(progressId, 95, "正在完成预迁移...");
        return tempPrefix;
    }

    private void copyData(String sourceTable, String targetTable, List<String> custNos, List<String> columns, boolean isTbspData) {
        if (custNos.isEmpty()) return;

        List<Map<String, Object>> rows;
        if (isTbspData) {
            rows = sourceMapper.getDataByAssociatedCustNos(sourceTable, "itsp_jnl", custNos);
            for (Map<String, Object> r : rows) {
                if (r.get("_MIGRATION_CUST_NO") != null) {
                    r.put("CUST_NO", r.get("_MIGRATION_CUST_NO"));
                }
            }
        } else {
            rows = sourceMapper.getDataByCustNos(sourceTable, custNos);
        }
        if (rows.isEmpty()) return;

        insertRowsToTarget(targetTable, columns, rows);
    }

    private void copyDataSharded(String sourceTable, String tempPrefix, List<String> custNos, List<String> columns, boolean isTbspData) {
        if (custNos.isEmpty()) return;

        List<Map<String, Object>> rows;
        if (isTbspData) {
            rows = sourceMapper.getDataByAssociatedCustNos(sourceTable, "itsp_jnl", custNos);
            for (Map<String, Object> r : rows) {
                if (r.get("_MIGRATION_CUST_NO") != null) {
                    r.put("CUST_NO", r.get("_MIGRATION_CUST_NO"));
                }
            }
        } else {
            rows = sourceMapper.getDataByCustNos(sourceTable, custNos);
        }
        if (rows.isEmpty()) return;

        Map<String, List<Map<String, Object>>> shardedRowMap = new HashMap<>();
        for (Map<String, Object> row : rows) {
            String custNo = isTbspData
                    ? (row.get("_MIGRATION_CUST_NO") != null ? row.get("_MIGRATION_CUST_NO").toString() : "")
                    : (row.get("CUST_NO") != null ? row.get("CUST_NO").toString() : "");
            int suffixNum = 0;
            if (custNo.length() >= 2) {
                try {
                    suffixNum = Math.abs(Integer.parseInt(custNo.substring(custNo.length() - 2)));
                } catch (Exception ignored) {}
            }
            String subTemp = String.format("%s_%02d", tempPrefix, suffixNum % 100);
            shardedRowMap.computeIfAbsent(subTemp, k -> new ArrayList<>()).add(row);
        }

        for (Map.Entry<String, List<Map<String, Object>>> entry : shardedRowMap.entrySet()) {
            insertRowsToTarget(entry.getKey(), columns, entry.getValue());
        }
    }

    private void insertRowsToTarget(String targetTable, List<String> columns, List<Map<String, Object>> rows) {
        List<List<Object>> rowsArgs = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            List<Object> args = new ArrayList<>();
            for (String colName : columns) {
                args.add(row.get(colName));
            }
            rowsArgs.add(args);
        }

        int subBatchSize = 500;
        for (int i = 0; i < rowsArgs.size(); i += subBatchSize) {
            int end = Math.min(i + subBatchSize, rowsArgs.size());
            List<List<Object>> subList = rowsArgs.subList(i, end);
            targetMapper.batchInsert(targetTable, columns, subList);
        }
    }

    @Async
    public void verifyMigrationAsync(String progressId, String taskId, String tableName, String tempPrefix, List<String> verifyFields, boolean isSharded, String envId) {
        if (envId != null && !envId.trim().isEmpty()) {
            com.oceanbase.migrator.config.EnvContextHolder.setEnvId(envId);
        }
        try {
            Map<String, Object> result = verifyMigrationInternal(progressId, taskId, tableName, tempPrefix, verifyFields, isSharded);
            progressService.completeTask(progressId, result, "校验成功");
        } catch (Exception e) {
            log.error("数据校验异步任务抛出异常", e);
            progressService.failTask(progressId, e.getMessage());
        } finally {
            com.oceanbase.migrator.config.EnvContextHolder.clear();
        }
    }

    private Map<String, Object> verifyMigrationInternal(String progressId, String taskId, String tableName, String tempPrefix, List<String> verifyFields, boolean isSharded) {
        Map<String, Object> result = new HashMap<>();
        progressService.updateProgress(progressId, 10, "正在获取字段信息...");

        List<Map<String, Object>> columns = sourceMapper.getColumns(tableName);
        if (verifyFields == null) verifyFields = new ArrayList<>();
        List<String> numericCols = verifyFields.stream().filter(s -> s != null && !s.trim().isEmpty()).collect(Collectors.toList());
        boolean isTbspData = "tbsp_data".equalsIgnoreCase(tableName);
        boolean hasCustNo = false;
        for (Map<String, Object> col : columns) {
            String colName = (String) col.get("COLUMN_NAME");
            if ("CUST_NO".equalsIgnoreCase(colName)) hasCustNo = true;
        }

        List<String> pkCols = sourceMapper.getPrimaryKeyColumns(tableName);
        if (pkCols == null) pkCols = new ArrayList<>();
        if (pkCols.isEmpty()) {
            boolean hasSerialNo = false;
            for (Map<String, Object> col : columns) {
                String colName = (String) col.get("COLUMN_NAME");
                if ("SERIAL_NO".equalsIgnoreCase(colName)) hasSerialNo = true;
            }
            if (hasSerialNo) {
                pkCols.add("SERIAL_NO");
            } else if (hasCustNo) {
                pkCols.add("CUST_NO");
            }
        }
        final List<String> finalPkCols = pkCols;

        List<String> sampleCustNos = sourceMapper.getTaskCustomerNos(taskId, 1000000, 0);
        if (sampleCustNos.isEmpty()) {
             sampleCustNos = new ArrayList<>();
             sampleCustNos.add("-1");
        }

        progressService.updateProgress(progressId, 30, "正在从源库和目标库提取数据统计...");
        List<Map<String, Object>> sourceStats;
        if (isTbspData) {
            sourceStats = sourceMapper.verifyAssociatedMigrationAggregate(tableName, "itsp_jnl", numericCols, sampleCustNos);
        } else {
            sourceStats = sourceMapper.verifyMigrationAggregate(tableName, numericCols, sampleCustNos);
        }
        List<Map<String, Object>> targetStats = new ArrayList<>();

        if (!isSharded) {
            List<Map<String, Object>> ts = targetMapper.verifyMigrationAggregate(tempPrefix, numericCols, sampleCustNos);
            if (ts != null) targetStats.addAll(ts);
        } else {
            for (int i = 0; i < 100; i++) {
                String subTemp = String.format("%s_%02d", tempPrefix, i);
                try {
                    List<Map<String, Object>> ts = targetMapper.verifyMigrationAggregate(subTemp, numericCols, sampleCustNos);
                    if (ts != null) targetStats.addAll(ts);
                } catch (Exception ignored) {}
            }
        }

        progressService.updateProgress(progressId, 85, "正在进行数据校验核对...");

        long sourceTotal = 0;
        for (Map<String, Object> stat : sourceStats) {
            sourceTotal += stat.get("record_count") != null ? ((Number) stat.get("record_count")).longValue() : 0;
        }
        long targetTotal = 0;
        for (Map<String, Object> stat : targetStats) {
            targetTotal += stat.get("record_count") != null ? ((Number) stat.get("record_count")).longValue() : 0;
        }

        Map<String, Map<String, Object>> targetMap = new HashMap<>();
        for (Map<String, Object> stat : targetStats) {
            targetMap.put(String.valueOf(stat.get("cust_no_val")), stat);
        }

        List<Map<String, Object>> detailedReport = new ArrayList<>();
        boolean allMatch = true;

        for (Map<String, Object> sStat : sourceStats) {
            String custNo = String.valueOf(sStat.get("cust_no_val"));
            Map<String, Object> tStat = targetMap.get(custNo);

            Map<String, Object> row = new HashMap<>();
            row.put("custNo", custNo);
            row.put("sourceCount", sStat.get("record_count"));
            row.put("targetCount", tStat != null ? tStat.get("record_count") : 0);

            boolean rowMatch = true;
            if (tStat == null || !sStat.get("record_count").toString().equals(tStat.get("record_count").toString())) {
                rowMatch = false;
            }

            Map<String, Object> metrics = new HashMap<>();
            for (String col : numericCols) {
                String avgKey = "avg_" + col;
                String maxKey = "max_" + col;
                String minKey = "min_" + col;

                String sAvg = sStat.get(avgKey) != null ? sStat.get(avgKey).toString() : "null";
                String sMax = sStat.get(maxKey) != null ? sStat.get(maxKey).toString() : "null";
                String sMin = sStat.get(minKey) != null ? sStat.get(minKey).toString() : "null";

                String tAvg = tStat != null && tStat.get(avgKey) != null ? tStat.get(avgKey).toString() : "null";
                String tMax = tStat != null && tStat.get(maxKey) != null ? tStat.get(maxKey).toString() : "null";
                String tMin = tStat != null && tStat.get(minKey) != null ? tStat.get(minKey).toString() : "null";

                boolean colMatch = isMetricEqual(sAvg, tAvg) && isMetricEqual(sMax, tMax) && isMetricEqual(sMin, tMin);
                if (!colMatch) rowMatch = false;

                Map<String, String> metricDetail = new HashMap<>();
                metricDetail.put("sourceAvg", sAvg);
                metricDetail.put("targetAvg", tAvg);
                metricDetail.put("sourceMax", sMax);
                metricDetail.put("targetMax", tMax);
                metricDetail.put("sourceMin", sMin);
                metricDetail.put("targetMin", tMin);
                metricDetail.put("match", String.valueOf(colMatch));

                metrics.put(col, metricDetail);
            }
            row.put("metrics", metrics);
            row.put("match", rowMatch);
            if (!rowMatch) allMatch = false;

            detailedReport.add(row);
        }

        result.put("sourceTotal", sourceTotal);
        result.put("targetTotal", targetTotal);
        result.put("isTotalMatch", sourceTotal == targetTotal);
        result.put("detailedReport", detailedReport);
        result.put("allMatch", allMatch);
        result.put("numericCols", numericCols);

        // 全量客户数据对比 (批量查询与动态进度优化)
        List<String> allCustNos = sourceMapper.getTaskCustomerNos(taskId, 1000000, 0);
        List<Map<String, Object>> sampleDetails = new ArrayList<>();
        boolean sampleMatch = true;
        int totalCustCount = allCustNos.size();
        int batchSize = 500;

        for (int bIndex = 0; bIndex < totalCustCount; bIndex += batchSize) {
            int toIndex = Math.min(bIndex + batchSize, totalCustCount);
            List<String> batchCustNos = allCustNos.subList(bIndex, toIndex);

            // 1. 从源库批量查询
            List<Map<String, Object>> sRowsBatch;
            if (isTbspData) {
                sRowsBatch = sourceMapper.getDataByAssociatedCustNos(tableName, "itsp_jnl", batchCustNos);
            } else {
                sRowsBatch = sourceMapper.getDataByCustNos(tableName, batchCustNos);
            }
            Map<String, List<Map<String, Object>>> sMapByCustNo = new HashMap<>();
            if (sRowsBatch != null) {
                for (Map<String, Object> r : sRowsBatch) {
                    String cNo = isTbspData ? String.valueOf(r.get("_MIGRATION_CUST_NO")) : String.valueOf(r.get("CUST_NO"));
                    sMapByCustNo.computeIfAbsent(cNo, k -> new ArrayList<>()).add(r);
                }
            }

            // 2. 从目标库 (或目标分表) 批量查询
            Map<String, List<Map<String, Object>>> tMapByCustNo = new HashMap<>();
            if (!isSharded) {
                try {
                    List<Map<String, Object>> tRowsBatch = targetMapper.getDataByCustNos(tempPrefix, batchCustNos);
                    if (tRowsBatch != null) {
                        for (Map<String, Object> r : tRowsBatch) {
                            String cNo = String.valueOf(r.get("CUST_NO"));
                            tMapByCustNo.computeIfAbsent(cNo, k -> new ArrayList<>()).add(r);
                        }
                    }
                } catch (Exception ignored) {}
            } else {
                Map<Integer, List<String>> suffixGroups = new HashMap<>();
                for (String cNo : batchCustNos) {
                    int suffixNum = 0;
                    if (cNo != null && cNo.length() >= 2) {
                        try {
                            suffixNum = Math.abs(Integer.parseInt(cNo.substring(cNo.length() - 2)));
                        } catch (Exception ignored) {}
                    }
                    suffixGroups.computeIfAbsent(suffixNum % 100, k -> new ArrayList<>()).add(cNo);
                }

                for (Map.Entry<Integer, List<String>> entry : suffixGroups.entrySet()) {
                    String subTemp = String.format("%s_%02d", tempPrefix, entry.getKey());
                    try {
                        List<Map<String, Object>> tRowsSub = targetMapper.getDataByCustNos(subTemp, entry.getValue());
                        if (tRowsSub != null) {
                            for (Map<String, Object> r : tRowsSub) {
                                String cNo = String.valueOf(r.get("CUST_NO"));
                                tMapByCustNo.computeIfAbsent(cNo, k -> new ArrayList<>()).add(r);
                            }
                        }
                    } catch (Exception ignored) {}
                }
            }

            // 3. 内存中按主键 (PK) 精确配对并进行核对
            for (String cNo : batchCustNos) {
                Map<String, Object> detail = new HashMap<>();
                detail.put("custNo", cNo);

                List<Map<String, Object>> sRows = sMapByCustNo.getOrDefault(cNo, Collections.emptyList());
                List<Map<String, Object>> tRows = tMapByCustNo.getOrDefault(cNo, Collections.emptyList());

                detail.put("sourceCount", sRows.size());
                detail.put("targetCount", tRows.size());

                // 构建目标库数据的主键 Map 索引
                Map<String, Map<String, Object>> tRowPkMap = new HashMap<>();
                for (Map<String, Object> tRow : tRows) {
                    String tPkKey = buildRowPkKey(tRow, finalPkCols);
                    tRowPkMap.put(tPkKey, tRow);
                }

                boolean rowMatch = (sRows.size() == tRows.size());

                if (rowMatch && !sRows.isEmpty()) {
                    for (Map<String, Object> sRow : sRows) {
                        String sPkKey = buildRowPkKey(sRow, finalPkCols);
                        Map<String, Object> tRow = tRowPkMap.get(sPkKey);

                        if (tRow == null) {
                            rowMatch = false;
                            break;
                        }

                        boolean fieldsMatch = sRow.entrySet().stream()
                                .filter(e -> !"_MIGRATION_CUST_NO".equalsIgnoreCase(e.getKey()))
                                .allMatch(e -> {
                                    String colName = e.getKey();
                                    Object sVal = e.getValue();
                                    Object tVal = tRow.get(colName);
                                    if (tVal == null) {
                                        for (Map.Entry<String, Object> tEntry : tRow.entrySet()) {
                                            if (tEntry.getKey() != null && tEntry.getKey().equalsIgnoreCase(colName)) {
                                                tVal = tEntry.getValue();
                                                break;
                                            }
                                        }
                                    }
                                    return sVal == null ? tVal == null : sVal.toString().trim().equals(tVal != null ? tVal.toString().trim() : "");
                                });

                        if (!fieldsMatch) {
                            rowMatch = false;
                            break;
                        }
                    }
                }

                // 界面展示抽样数据：精准配对主键一致的源数据与目标数据
                Map<String, Object> sampleSRow = sRows.isEmpty() ? null : sRows.get(0);
                Map<String, Object> sampleTRow = null;
                if (sampleSRow != null) {
                    String samplePkKey = buildRowPkKey(sampleSRow, finalPkCols);
                    sampleTRow = tRowPkMap.get(samplePkKey);
                }
                if (sampleTRow == null && !tRows.isEmpty()) {
                    sampleTRow = tRows.get(0);
                }

                detail.put("sourceData", sampleSRow);
                detail.put("targetData", sampleTRow);
                detail.put("match", rowMatch);

                if (!rowMatch) sampleMatch = false;
                sampleDetails.add(detail);
            }

            // 4. 实时更新进度条 (85% -> 99%)
            int curPct = 85 + (int) (((double) toIndex / totalCustCount) * 14);
            progressService.updateProgress(progressId, curPct, String.format("正在逐条核对客户数据 (%d/%d)...", toIndex, totalCustCount));
        }

        result.put("sampleMatch", sampleMatch);
        result.put("sampleDetails", sampleDetails);
        result.put("hasCustNo", true);
        
        return result;
    }

    private String buildRowPkKey(Map<String, Object> row, List<String> pkCols) {
        if (row == null) return "";
        StringBuilder sb = new StringBuilder();
        if (pkCols != null && !pkCols.isEmpty()) {
            for (String pk : pkCols) {
                Object val = row.get(pk);
                if (val == null) {
                    for (Map.Entry<String, Object> entry : row.entrySet()) {
                        if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(pk)) {
                            val = entry.getValue();
                            break;
                        }
                    }
                }
                sb.append(pk.toUpperCase()).append("=").append(val != null ? val.toString().trim() : "null").append(";");
            }
            return sb.toString();
        }
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            if (!"_MIGRATION_CUST_NO".equalsIgnoreCase(entry.getKey())) {
                sb.append(entry.getKey().toUpperCase()).append("=").append(entry.getValue() != null ? entry.getValue().toString().trim() : "null").append(";");
            }
        }
        return sb.toString();
    }

    private Map<String, Object> verifyFullTableMigration(String progressId, String tableName, String tempPrefix, List<Map<String, Object>> columns, List<String> numericCols) {
        progressService.updateProgress(progressId, 40, "正在查询全表总量和聚合统计...");
        Map<String, Object> result = new HashMap<>();
        
        Map<String, Object> sStat = sourceMapper.verifyFullTableMigrationAggregate(tableName, numericCols);
        Map<String, Object> tStat = targetMapper.verifyFullTableMigrationAggregate(tempPrefix, numericCols);
        
        long sourceTotal = sStat != null && sStat.get("record_count") != null ? ((Number) sStat.get("record_count")).longValue() : 0;
        long targetTotal = tStat != null && tStat.get("record_count") != null ? ((Number) tStat.get("record_count")).longValue() : 0;
        
        List<Map<String, Object>> detailedReport = new ArrayList<>();
        Map<String, Object> row = new HashMap<>();
        row.put("custNo", "全表");
        row.put("sourceCount", sourceTotal);
        row.put("targetCount", targetTotal);
        
        boolean rowMatch = (sourceTotal == targetTotal);
        Map<String, Object> metrics = new HashMap<>();
        for (String col : numericCols) {
            String avgKey = "avg_" + col;
            String maxKey = "max_" + col;
            String minKey = "min_" + col;
            
            String sAvg = sStat != null && sStat.get(avgKey) != null ? sStat.get(avgKey).toString() : "null";
            String sMax = sStat != null && sStat.get(maxKey) != null ? sStat.get(maxKey).toString() : "null";
            String sMin = sStat != null && sStat.get(minKey) != null ? sStat.get(minKey).toString() : "null";
            
            String tAvg = tStat != null && tStat.get(avgKey) != null ? tStat.get(avgKey).toString() : "null";
            String tMax = tStat != null && tStat.get(maxKey) != null ? tStat.get(maxKey).toString() : "null";
            String tMin = tStat != null && tStat.get(minKey) != null ? tStat.get(minKey).toString() : "null";
            
            boolean colMatch = isMetricEqual(sAvg, tAvg) && isMetricEqual(sMax, tMax) && isMetricEqual(sMin, tMin);
            if (!colMatch) rowMatch = false;
            
            Map<String, String> metricDetail = new HashMap<>();
            metricDetail.put("sourceAvg", sAvg);
            metricDetail.put("targetAvg", tAvg);
            metricDetail.put("sourceMax", sMax);
            metricDetail.put("targetMax", tMax);
            metricDetail.put("sourceMin", sMin);
            metricDetail.put("targetMin", tMin);
            metricDetail.put("match", String.valueOf(colMatch));
            
            metrics.put(col, metricDetail);
        }
        row.put("metrics", metrics);
        row.put("match", rowMatch);
        detailedReport.add(row);
        
        result.put("sourceTotal", sourceTotal);
        result.put("targetTotal", targetTotal);
        result.put("isTotalMatch", sourceTotal == targetTotal);
        result.put("detailedReport", detailedReport);
        result.put("allMatch", rowMatch);
        result.put("numericCols", numericCols);
        result.put("hasCustNo", false);
        
        // Data Sampling
        List<Map<String, Object>> sampleDetails = new ArrayList<>();
        boolean sampleMatch = true;
        
        List<String> pkColumns = sourceMapper.getPrimaryKeyColumns(tableName);
        if (pkColumns != null && !pkColumns.isEmpty()) {
            List<Map<String, Object>> sRows = sourceMapper.getSampleData(tableName, 3);
            if (!sRows.isEmpty()) {
                List<List<Object>> rowsPkValues = new ArrayList<>();
                for (Map<String, Object> sRow : sRows) {
                    List<Object> pkVals = new ArrayList<>();
                    for (String pkCol : pkColumns) {
                        pkVals.add(sRow.get(pkCol));
                    }
                    rowsPkValues.add(pkVals);
                }

                if (!rowsPkValues.isEmpty()) {
                    List<Map<String, Object>> tRows = targetMapper.getDataByCompositePk(tempPrefix, pkColumns, rowsPkValues);
                    
                    Map<String, Map<String, Object>> targetRowMap = new HashMap<>();
                    for (Map<String, Object> tr : tRows) {
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i < pkColumns.size(); i++) {
                            if (i > 0) sb.append(" | ");
                            Object v = tr.get(pkColumns.get(i));
                            sb.append(v != null ? v.toString() : "NULL");
                        }
                        targetRowMap.put(sb.toString(), tr);
                    }

                    // Match them by PK
                    for (Map<String, Object> sRow : sRows) {
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i < pkColumns.size(); i++) {
                            if (i > 0) sb.append(" | ");
                            Object v = sRow.get(pkColumns.get(i));
                            sb.append(v != null ? v.toString() : "NULL");
                        }
                        String keyStr = sb.toString();
                        Map<String, Object> tRow = targetRowMap.get(keyStr);
                        
                        Map<String, Object> detail = new HashMap<>();
                        detail.put("custNo", "主键: " + keyStr);
                        detail.put("sourceData", sRow);
                        detail.put("targetData", tRow);
                        
                        boolean isSampleRowMatch = false;
                        if (tRow != null) {
                            isSampleRowMatch = sRow.entrySet().stream().allMatch(e -> {
                                Object tVal = tRow.get(e.getKey());
                                return e.getValue() == null ? tVal == null : e.getValue().toString().equals(tVal != null ? tVal.toString() : "");
                            });
                        }
                        detail.put("match", isSampleRowMatch);
                        if (!isSampleRowMatch) sampleMatch = false;
                        sampleDetails.add(detail);
                    }
                }
            }
        } else {
            // No primary key, skip sample matching
            Map<String, Object> detail = new HashMap<>();
            detail.put("custNo", "N/A (无主键，跳过)");
            detail.put("sourceData", "由于源表无单一主键，已跳过数据级抽样比对。");
            detail.put("targetData", "仅依靠上方的数据条数与聚合值来确认一致性。");
            detail.put("match", true);
            sampleDetails.add(detail);
        }
        
        result.put("sampleMatch", sampleMatch);
        result.put("sampleDetails", sampleDetails);
        
        return result;
    }

    @Async
    public void commitMigrationAsync(String progressId, String taskId, String tableName, String tempPrefix, boolean isSharded, String envId) {
        if (envId != null && !envId.trim().isEmpty()) {
            com.oceanbase.migrator.config.EnvContextHolder.setEnvId(envId);
        }
        try {
            commitMigrationInternal(progressId, tableName, tempPrefix, isSharded);
            recordMigratedTable(taskId, tableName);
            progressService.completeTask(progressId, null, "正式迁移完成");
        } catch (Exception e) {
            log.error("正式迁移合并异步任务抛出异常", e);
            progressService.failTask(progressId, e.getMessage());
        } finally {
            com.oceanbase.migrator.config.EnvContextHolder.clear();
        }
    }

    private void commitMigrationInternal(String progressId, String tableName, String tempPrefix, boolean isSharded) {
        progressService.updateProgress(progressId, 50, "正在合并数据...");
        if (!isSharded) {
            commitSingleTable(tempPrefix, tableName);
        } else {
            for (int i = 0; i < 100; i++) {
                String subFormal = String.format("%s_%02d", tableName, i);
                String subTemp = String.format("%s_%02d", tempPrefix, i);
                try {
                    commitSingleTable(subTemp, subFormal);
                } catch (Exception e) {
                    log.warn("合并分表失败: " + subFormal, e);
                }
            }
        }
    }

    private void commitSingleTable(String tempTable, String formalTable) {
        List<Map<String, Object>> columns = targetMapper.getColumns(tempTable);
        if (columns.isEmpty()) return;
        List<String> cols = columns.stream().map(c -> (String) c.get("COLUMN_NAME")).collect(Collectors.toList());
        
        targetMapper.insertSelect(formalTable, tempTable, cols);
        targetMapper.dropTableIfExists(tempTable);
    }

    public void cleanupTempTables(String tempPrefix) {
        try {
            targetMapper.dropTableIfExists(tempPrefix);
        } catch (Exception ignored) {}
        for (int i = 0; i < 100; i++) {
            String subTemp = String.format("%s_%02d", tempPrefix, i);
            try {
                targetMapper.dropTableIfExists(subTemp);
            } catch (Exception ignored) {}
        }
    }

    private boolean isMetricEqual(String s1, String s2) {
        if (s1.equals(s2)) return true;
        if ("null".equals(s1) || "null".equals(s2)) return false;
        try {
            java.math.BigDecimal b1 = new java.math.BigDecimal(s1);
            java.math.BigDecimal b2 = new java.math.BigDecimal(s2);
            return b1.compareTo(b2) == 0;
        } catch (Exception e) {
            return false;
        }
    }

    // ==========================================
    // 校验迁移结果 (Verify Migration Results)
    // ==========================================
    private final Map<String, List<Map<String, Object>>> verificationDetailsCache = new ConcurrentHashMap<>();
    private final Map<String, List<Map<String, Object>>> schemaDetailsCache = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> shardedSchemaDetailsCache = new ConcurrentHashMap<>();

    @Async
    public void startVerifyResultAsync(String progressId, String taskId, List<String> tableNames, String envId) {
        if (envId != null && !envId.trim().isEmpty()) {
            com.oceanbase.migrator.config.EnvContextHolder.setEnvId(envId);
        }
        try {
            List<Map<String, Object>> tableResults = new ArrayList<>();
            int totalTables = tableNames.size();
            progressService.updateProgress(progressId, 5, String.format("准备开始核验，共勾选 %d 张表...", totalTables));

            List<String> allCustNos = sourceMapper.getTaskCustomerNos(taskId, 1000000, 0);
            if (allCustNos == null || allCustNos.isEmpty()) {
                throw new RuntimeException("当前任务未解析到任何客户号，无法执行核验！");
            }

            int processedCount = 0;
            for (String tableName : tableNames) {
                processedCount++;
                int curPct = 5 + (int) (((double) (processedCount - 1) / totalTables) * 90);
                progressService.updateProgress(progressId, curPct, String.format("正在核验表 [%s] (%d/%d)...", tableName, processedCount, totalTables));

                Map<String, Object> tableResult = verifySingleTableResult(progressId, taskId, tableName, allCustNos);
                tableResults.add(tableResult);
            }

            progressService.completeTask(progressId, tableResults, "所有表核验完成");
        } catch (Exception e) {
            log.error("核验迁移结果异步任务抛出异常", e);
            progressService.failTask(progressId, "核验失败: " + e.getMessage());
        } finally {
            com.oceanbase.migrator.config.EnvContextHolder.clear();
        }
    }

    private Map<String, Object> verifySingleTableResult(String progressId, String taskId, String tableName, List<String> allCustNos) {
        Map<String, Object> result = new HashMap<>();
        result.put("tableName", tableName);
        boolean isTbspData = "tbsp_data".equalsIgnoreCase(tableName);
        result.put("isTbspData", isTbspData);

        // 1. 表结构核验 (Schema Check)
        List<Map<String, Object>> sourceColumns = sourceMapper.getColumns(tableName);
        if (sourceColumns == null || sourceColumns.isEmpty()) {
            result.put("schemaStatus", "SOURCE_MISSING");
            result.put("schemaMessage", "源库中不存在此表");
            result.put("dataStatus", "NOT_CHECKED");
            return result;
        }

        List<String> sourceColNames = sourceColumns.stream()
                .map(c -> (String) c.get("COLUMN_NAME"))
                .filter(Objects::nonNull)
                .collect(Collectors.toList());

        boolean isSchemaMatch;
        List<Map<String, Object>> schemaDiffList = new ArrayList<>();
        Map<String, Object> shardedSchemaSummary = new HashMap<>();

        if (isTbspData) {
            // 特殊表 tbsp_data: 校验 100 张分表 tbsp_data_00 ~ tbsp_data_99
            List<Map<String, Object>> allTargetCols = new ArrayList<>();
            try {
                allTargetCols = targetMapper.getAllSubTablesColumns(tableName);
            } catch (Exception e) {
                log.warn("获取 tbsp_data 分表列信息失败", e);
            }

            Map<String, List<Map<String, Object>>> subTableColsMap = new HashMap<>();
            for (Map<String, Object> col : allTargetCols) {
                String tName = (String) col.get("TABLE_NAME");
                if (tName != null) {
                    subTableColsMap.computeIfAbsent(tName, k -> new ArrayList<>()).add(col);
                }
            }

            int matchSubCount = 0;
            int missingSubCount = 0;
            int diffSubCount = 0;
            List<Map<String, Object>> subTableDetails = new ArrayList<>();

            for (int i = 0; i < 100; i++) {
                String subTableName = String.format("%s_%02d", tableName, i);
                List<Map<String, Object>> tCols = subTableColsMap.get(subTableName);

                Map<String, Object> subSt = new HashMap<>();
                subSt.put("subTableName", subTableName);

                if (tCols == null || tCols.isEmpty()) {
                    subSt.put("status", "MISSING");
                    subSt.put("diffs", Collections.emptyList());
                    missingSubCount++;
                } else {
                    List<Map<String, Object>> diffs = buildColumnDiffList(tableName, sourceColumns, tCols);
                    boolean subMatch = diffs.stream().noneMatch(d -> "TYPE_DIFF".equals(d.get("diffType")) || "SOURCE_ONLY".equals(d.get("diffType")));
                    subSt.put("status", subMatch ? "MATCH" : "DIFF");
                    subSt.put("diffs", diffs);
                    if (subMatch) matchSubCount++;
                    else diffSubCount++;
                    if (i == 0) schemaDiffList = diffs; // Default sample diff for preview
                }
                subTableDetails.add(subSt);
            }

            isSchemaMatch = (matchSubCount == 100);
            shardedSchemaSummary.put("matchSubCount", matchSubCount);
            shardedSchemaSummary.put("missingSubCount", missingSubCount);
            shardedSchemaSummary.put("diffSubCount", diffSubCount);
            shardedSchemaSummary.put("subTableDetails", subTableDetails);
            result.put("shardedSchemaSummary", shardedSchemaSummary);
            shardedSchemaDetailsCache.put(progressId + "_" + tableName, shardedSchemaSummary);
        } else {
            // 普通表: 单表结构核验
            List<Map<String, Object>> targetColumns = targetMapper.getColumns(tableName);
            if (targetColumns == null || targetColumns.isEmpty()) {
                isSchemaMatch = false;
                result.put("schemaStatus", "MISSING");
                result.put("schemaMessage", "目标库中不存在此表");
            } else {
                schemaDiffList = buildColumnDiffList(tableName, sourceColumns, targetColumns);
                isSchemaMatch = schemaDiffList.stream().noneMatch(d -> "TYPE_DIFF".equals(d.get("diffType")) || "SOURCE_ONLY".equals(d.get("diffType")));
            }
        }

        result.put("schemaStatus", isSchemaMatch ? "MATCH" : "DIFF");
        schemaDetailsCache.put(progressId + "_" + tableName, schemaDiffList);

        // 2. 主键字段识别 (PK Identification)
        List<String> pkCols = sourceMapper.getPrimaryKeyColumns(tableName);
        if (pkCols == null) pkCols = new ArrayList<>();
        if (pkCols.isEmpty()) {
            for (String sCol : sourceColNames) {
                if ("SERIAL_NO".equalsIgnoreCase(sCol) || "TX_SERIAL_NO".equalsIgnoreCase(sCol) || "ID".equalsIgnoreCase(sCol) || "AUTO_ID".equalsIgnoreCase(sCol)) {
                    pkCols.add(sCol);
                }
            }
            if (pkCols.isEmpty() && sourceColNames.stream().anyMatch("CUST_NO"::equalsIgnoreCase)) {
                pkCols.add("CUST_NO");
            }
        }
        if (pkCols.isEmpty()) {
            for (String col : sourceColNames) {
                if (!"_MIGRATION_CUST_NO".equalsIgnoreCase(col)) {
                    pkCols.add(col);
                }
            }
        }
        final List<String> finalPkCols = pkCols;

        // 3. 分批数据核对 (Data Check with 500-Customer Batches)
        int batchSize = 500;
        int totalCustomers = allCustNos.size();
        long sourceTotalRecords = 0;
        long targetTotalRecords = 0;
        long matchRecords = 0;
        long diffRecords = 0;

        List<Map<String, Object>> detailedDiffRows = new ArrayList<>();

        for (int bIdx = 0; bIdx < totalCustomers; bIdx += batchSize) {
            int toIdx = Math.min(bIdx + batchSize, totalCustomers);
            List<String> batchCustNos = allCustNos.subList(bIdx, toIdx);

            // 3.1 提取源库数据
            List<Map<String, Object>> sRows;
            if (isTbspData) {
                sRows = sourceMapper.getDataByAssociatedCustNos(tableName, "itsp_jnl", batchCustNos);
            } else {
                sRows = sourceMapper.getDataByCustNos(tableName, batchCustNos);
            }
            if (sRows == null) sRows = Collections.emptyList();
            sourceTotalRecords += sRows.size();

            // 3.2 提取目标库数据
            List<Map<String, Object>> tRows = new ArrayList<>();
            if (isTbspData) {
                // 按客户号后两位路由到 tbsp_data_00 ~ tbsp_data_99
                Map<Integer, List<String>> suffixGroups = new HashMap<>();
                for (String cNo : batchCustNos) {
                    int suffixNum = 0;
                    if (cNo != null && cNo.length() >= 2) {
                        try {
                            suffixNum = Math.abs(Integer.parseInt(cNo.substring(cNo.length() - 2)));
                        } catch (Exception ignored) {}
                    }
                    suffixGroups.computeIfAbsent(suffixNum % 100, k -> new ArrayList<>()).add(cNo);
                }

                for (Map.Entry<Integer, List<String>> entry : suffixGroups.entrySet()) {
                    String subTable = String.format("%s_%02d", tableName, entry.getKey());
                    try {
                        List<Map<String, Object>> subRows = targetMapper.getDataByCustNos(subTable, entry.getValue());
                        if (subRows != null) tRows.addAll(subRows);
                    } catch (Exception ignored) {}
                }
            } else {
                try {
                    List<Map<String, Object>> normalTRows = targetMapper.getDataByCustNos(tableName, batchCustNos);
                    if (normalTRows != null) tRows.addAll(normalTRows);
                } catch (Exception ignored) {}
            }
            targetTotalRecords += tRows.size();

            // 3.3 内存中构建目标库主键索引并比对 (Strict PK Map)
            Map<String, Map<String, Object>> tRowPkMap = new HashMap<>();
            for (Map<String, Object> tRow : tRows) {
                String tPk = buildRowPkKey(tRow, finalPkCols);
                tRowPkMap.put(tPk, tRow);
            }

            // 按客户组织源数据
            Map<String, List<Map<String, Object>>> sMapByCustNo = new HashMap<>();
            for (Map<String, Object> sRow : sRows) {
                String cNo = isTbspData
                        ? String.valueOf(sRow.get("_MIGRATION_CUST_NO"))
                        : (sRow.get("CUST_NO") != null ? String.valueOf(sRow.get("CUST_NO")) : "UNKNOWN");
                sMapByCustNo.computeIfAbsent(cNo, k -> new ArrayList<>()).add(sRow);
            }

            Map<String, List<Map<String, Object>>> tMapByCustNo = new HashMap<>();
            for (Map<String, Object> tRow : tRows) {
                String cNo = tRow.get("CUST_NO") != null ? String.valueOf(tRow.get("CUST_NO")) : "UNKNOWN";
                tMapByCustNo.computeIfAbsent(cNo, k -> new ArrayList<>()).add(tRow);
            }

            for (String cNo : batchCustNos) {
                List<Map<String, Object>> sCustRows = sMapByCustNo.getOrDefault(cNo, Collections.emptyList());
                List<Map<String, Object>> tCustRows = tMapByCustNo.getOrDefault(cNo, Collections.emptyList());

                // 只校验源库里有数据的客户
                if (sCustRows.isEmpty()) {
                    continue;
                }

                List<Map<String, Object>> custDiffItems = new ArrayList<>();
                int custMatchCount = 0;

                for (Map<String, Object> sRow : sCustRows) {
                    String sPk = buildRowPkKey(sRow, finalPkCols);
                    Map<String, Object> tRow = tRowPkMap.get(sPk);

                    if (tRow == null) {
                        Map<String, Object> diffItem = new HashMap<>();
                        diffItem.put("pk", sPk);
                        diffItem.put("diffType", "MISSING_IN_TARGET");
                        diffItem.put("description", "目标库未找到主键为 [" + sPk + "] 的记录");
                        diffItem.put("diffColumns", Collections.singletonList("目标库缺失此记录"));
                        diffItem.put("sourceRow", sRow);
                        diffItem.put("targetRow", null);
                        custDiffItems.add(diffItem);
                        continue;
                    }

                    // 目标库找到了相同主键的记录，比对源库所拥有的全部字段
                    List<String> colDiffs = new ArrayList<>();
                    for (String sCol : sourceColNames) {
                        if ("_MIGRATION_CUST_NO".equalsIgnoreCase(sCol)) continue;
                        Object sVal = sRow.get(sCol);
                        Object tVal = tRow.get(sCol);
                        if (tVal == null) {
                            for (Map.Entry<String, Object> entry : tRow.entrySet()) {
                                if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(sCol)) {
                                    tVal = entry.getValue();
                                    break;
                                }
                            }
                        }
                        String sStr = sVal != null ? sVal.toString().trim() : "";
                        String tStr = tVal != null ? tVal.toString().trim() : "";
                        if (!sStr.equals(tStr)) {
                            colDiffs.add(String.format("%s (源: '%s', 标: '%s')", sCol, sStr, tStr));
                        }
                    }

                    if (colDiffs.isEmpty()) {
                        custMatchCount++;
                    } else {
                        Map<String, Object> diffItem = new HashMap<>();
                        diffItem.put("pk", sPk);
                        diffItem.put("diffType", "FIELD_MISMATCH");
                        diffItem.put("description", "字段值不一致: " + String.join(", ", colDiffs));
                        diffItem.put("diffColumns", colDiffs);
                        diffItem.put("sourceRow", sRow);
                        diffItem.put("targetRow", tRow);
                        custDiffItems.add(diffItem);
                    }
                }

                boolean custAllMatch = custDiffItems.isEmpty();
                if (custAllMatch) {
                    matchRecords++;
                } else {
                    diffRecords++;
                }

                // 记录明细行
                Map<String, Object> diffDetail = new HashMap<>();
                diffDetail.put("custNo", cNo);
                diffDetail.put("sourceCount", sCustRows.size());
                diffDetail.put("targetCount", tCustRows.size());
                diffDetail.put("match", custAllMatch);
                diffDetail.put("diffCount", custDiffItems.size());
                diffDetail.put("matchCount", custMatchCount);
                diffDetail.put("diffItems", custDiffItems);
                
                if (!custDiffItems.isEmpty()) {
                    Map<String, Object> firstDiff = custDiffItems.get(0);
                    diffDetail.put("sourceData", firstDiff.get("sourceRow"));
                    diffDetail.put("targetData", firstDiff.get("targetRow"));
                    diffDetail.put("samplePk", firstDiff.get("pk"));
                    diffDetail.put("diffColumns", firstDiff.get("diffColumns"));
                } else {
                    Map<String, Object> firstSRow = sCustRows.get(0);
                    String firstPk = buildRowPkKey(firstSRow, finalPkCols);
                    diffDetail.put("sourceData", firstSRow);
                    diffDetail.put("targetData", tRowPkMap.get(firstPk));
                    diffDetail.put("samplePk", firstPk);
                    diffDetail.put("diffColumns", Collections.emptyList());
                }

                detailedDiffRows.add(diffDetail);
            }
        }

        result.put("sourceTotalRecords", sourceTotalRecords);
        result.put("targetTotalRecords", targetTotalRecords);
        result.put("matchRecords", matchRecords);
        result.put("diffRecords", diffRecords);

        if (sourceTotalRecords == 0) {
            result.put("dataStatus", "NO_DATA");
        } else if (diffRecords == 0) {
            result.put("dataStatus", "MATCH");
        } else {
            result.put("dataStatus", "DIFF");
        }

        // Cache details for on-demand drill-down
        verificationDetailsCache.put(progressId + "_" + tableName, detailedDiffRows);

        return result;
    }

    public Map<String, Object> getTableVerifyDetails(String progressId, String tableName, String filterStatus, String searchKeyword, int page, int pageSize) {
        List<Map<String, Object>> allRows = verificationDetailsCache.getOrDefault(progressId + "_" + tableName, Collections.emptyList());
        
        List<Map<String, Object>> filtered = allRows.stream().filter(row -> {
            boolean match = Boolean.TRUE.equals(row.get("match"));
            if ("DIFF_ONLY".equalsIgnoreCase(filterStatus) && match) return false;
            if ("MATCH_ONLY".equalsIgnoreCase(filterStatus) && !match) return false;

            if (searchKeyword != null && !searchKeyword.trim().isEmpty()) {
                String kw = searchKeyword.trim().toLowerCase();
                String custNo = String.valueOf(row.get("custNo")).toLowerCase();
                if (!custNo.contains(kw)) return false;
            }
            return true;
        }).collect(Collectors.toList());

        int total = filtered.size();
        int fromIndex = Math.min((page - 1) * pageSize, total);
        int toIndex = Math.min(fromIndex + pageSize, total);
        List<Map<String, Object>> paged = (fromIndex < total) ? filtered.subList(fromIndex, toIndex) : Collections.emptyList();

        Map<String, Object> result = new HashMap<>();
        result.put("total", total);
        result.put("list", paged);
        result.put("diffCount", allRows.stream().filter(r -> !Boolean.TRUE.equals(r.get("match"))).count());
        result.put("matchCount", allRows.stream().filter(r -> Boolean.TRUE.equals(r.get("match"))).count());
        result.put("totalCount", allRows.size());
        return result;
    }

    public Object getTableSchemaDetails(String progressId, String tableName) {
        if ("tbsp_data".equalsIgnoreCase(tableName)) {
            Map<String, Object> shardedSummary = shardedSchemaDetailsCache.get(progressId + "_" + tableName);
            if (shardedSummary != null) return shardedSummary;
        }
        return schemaDetailsCache.getOrDefault(progressId + "_" + tableName, Collections.emptyList());
    }
}

