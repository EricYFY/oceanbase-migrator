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

    public Map<String, Object> checkSchema(String tableName, String taskId) {
        Map<String, Object> result = checkSchema(tableName);
        if (taskId != null) {
            result.put("isMigrated", getMigratedTables(taskId).contains(tableName));
        }
        return result;
    }

    public Map<String, Object> checkSchema(String tableName) {
        Map<String, Object> result = new HashMap<>();

        // 1. Check source table
        List<Map<String, Object>> sourceColumns = sourceMapper.getColumns(tableName);
        if (sourceColumns.isEmpty()) {
            throw new RuntimeException("源数据库中不存在表：" + tableName);
        }
        Map<String, Object> ddlMap = sourceMapper.getCreateTableDdl(tableName);
        String sourceDdl = ddlMap != null ? (String) ddlMap.get("Create Table") : null;
        Long sourceDataCount = sourceMapper.getTableRowCount(tableName);

        // 2. Check target table
        List<Map<String, Object>> targetStatusList = new ArrayList<>();
        targetStatusList.add(checkSingleTargetTable(sourceColumns, tableName));

        boolean canProceed = true;
        for (Map<String, Object> st : targetStatusList) {
            String s = (String) st.get("status");
            if (!"MATCH".equals(s)) {
                canProceed = false;
            }
        }

        boolean hasCustNo = sourceColumns.stream().anyMatch(c -> "CUST_NO".equalsIgnoreCase((String) c.get("COLUMN_NAME")));

        result.put("sourceTableName", tableName);
        result.put("sourceDdl", sourceDdl);
        result.put("sourceDataCount", sourceDataCount);
        result.put("targetStatusList", targetStatusList);
        result.put("canProceed", canProceed);
        result.put("hasCustNo", hasCustNo);
        result.put("sourceColumns", sourceColumns);

        return result;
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
                diffItem.put("sourceColName", "-");
                diffItem.put("sourceColType", "-");
                diffItem.put("targetColName", tName);
                diffItem.put("targetColType", tType != null ? tType : "");
                diffItem.put("diffType", "TARGET_ONLY");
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

        try {
            targetMapper.dropTableIfExists(targetTableName);
            targetMapper.executeDdl(targetDdl);
        } catch (Exception e) {
            throw new RuntimeException("Failed to create table " + targetTableName + ": " + e.getMessage());
        }
    }

    @Async
    public void startTempMigrationAsync(String progressId, String taskId, String tableName, String envId) {
        if (envId != null && !envId.trim().isEmpty()) {
            com.oceanbase.migrator.config.EnvContextHolder.setEnvId(envId);
        }
        try {
            String tempPrefix = startTempMigrationInternal(progressId, taskId, tableName);
            progressService.completeTask(progressId, tempPrefix, "预迁移成功");
        } catch (Exception e) {
            log.error("预迁移异步任务抛出异常", e);
            progressService.failTask(progressId, e.getMessage());
        } finally {
            com.oceanbase.migrator.config.EnvContextHolder.clear();
        }
    }

    private String startTempMigrationInternal(String progressId, String taskId, String tableName) {
        String tempPrefix = "temp_" + tableName + "_" + taskId.substring(0, 8);
        
        // 1. Create temp table
        List<Map<String, Object>> columnsInfo = sourceMapper.getColumns(tableName);
        List<String> columns = columnsInfo.stream().map(c -> (String) c.get("COLUMN_NAME")).collect(Collectors.toList());
        createOrRecreateTable(tableName, tempPrefix);
        
        // 2. Fetch customers and copy data
        boolean hasCustNo = columnsInfo.stream().anyMatch(c -> "CUST_NO".equalsIgnoreCase((String) c.get("COLUMN_NAME")));
        
        if (hasCustNo) {
            int pageSize = 1000;
            int offset = 0;
            Long totalCount = sourceMapper.getTaskCustomersCount(taskId);
            if (totalCount == null) totalCount = 1L;
            
            while (true) {
                List<String> custNos = sourceMapper.getTaskCustomerNos(taskId, pageSize, offset);
                if (custNos.isEmpty()) break;
                
                int percent = (int) (10 + ((double) offset / totalCount) * 80);
                progressService.updateProgress(progressId, percent, "正在迁移客户数据: 已处理 " + offset + " 个");
                
                copyData(tableName, tempPrefix, custNos, columns);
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
                
                List<List<Object>> rowsArgs = new ArrayList<>();
                for (Map<String, Object> row : rows) {
                    List<Object> args = new ArrayList<>();
                    for (String colName : columns) {
                        args.add(row.get(colName));
                    }
                    rowsArgs.add(args);
                }
                // Sub-batch insert (max 500 rows per SQL statement)
                int subBatchSize = 500;
                for (int i = 0; i < rowsArgs.size(); i += subBatchSize) {
                    int end = Math.min(i + subBatchSize, rowsArgs.size());
                    List<List<Object>> subList = rowsArgs.subList(i, end);
                    targetMapper.batchInsert(tempPrefix, columns, subList);
                }
                offset += pageSize;
            }
        }
        progressService.updateProgress(progressId, 95, "正在完成预迁移...");
        return tempPrefix;
    }

    private void copyData(String sourceTable, String targetTable, List<String> custNos, List<String> columns) {
        if (custNos.isEmpty()) return;
        
        List<Map<String, Object>> rows = sourceMapper.getDataByCustNos(sourceTable, custNos);
        if (rows.isEmpty()) return;
        
        List<List<Object>> rowsArgs = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            List<Object> args = new ArrayList<>();
            for (String colName : columns) {
                args.add(row.get(colName));
            }
            rowsArgs.add(args);
        }
        
        // Sub-batch insert (max 500 rows per SQL statement) to prevent PacketTooBigException
        int subBatchSize = 500;
        for (int i = 0; i < rowsArgs.size(); i += subBatchSize) {
            int end = Math.min(i + subBatchSize, rowsArgs.size());
            List<List<Object>> subList = rowsArgs.subList(i, end);
            targetMapper.batchInsert(targetTable, columns, subList);
        }
    }

    @Async
    public void verifyMigrationAsync(String progressId, String taskId, String tableName, String tempPrefix, List<String> verifyFields, String envId) {
        if (envId != null && !envId.trim().isEmpty()) {
            com.oceanbase.migrator.config.EnvContextHolder.setEnvId(envId);
        }
        try {
            Map<String, Object> result = verifyMigrationInternal(progressId, taskId, tableName, tempPrefix, verifyFields);
            progressService.completeTask(progressId, result, "校验成功");
        } catch (Exception e) {
            log.error("数据校验异步任务抛出异常", e);
            progressService.failTask(progressId, e.getMessage());
        } finally {
            com.oceanbase.migrator.config.EnvContextHolder.clear();
        }
    }

    private Map<String, Object> verifyMigrationInternal(String progressId, String taskId, String tableName, String tempPrefix, List<String> verifyFields) {
        Map<String, Object> result = new HashMap<>();
        progressService.updateProgress(progressId, 10, "正在获取字段信息...");
        
        List<Map<String, Object>> columns = sourceMapper.getColumns(tableName);
        if (verifyFields == null) verifyFields = new ArrayList<>();
        List<String> numericCols = verifyFields.stream().filter(s -> s != null && !s.trim().isEmpty()).collect(Collectors.toList());
        boolean hasCustNo = false;
        for (Map<String, Object> col : columns) {
            String colName = (String) col.get("COLUMN_NAME");
            if ("CUST_NO".equalsIgnoreCase(colName)) hasCustNo = true;
        }
        
        if (!hasCustNo) {
            return verifyFullTableMigration(progressId, tableName, tempPrefix, columns, numericCols);
        }
        
        List<String> sampleCustNos = sourceMapper.getTaskCustomerNos(taskId, 1000000, 0); // Get all task cust nos to compare
        if (sampleCustNos.isEmpty()) {
             sampleCustNos = new ArrayList<>();
             sampleCustNos.add("-1"); // Dummy
        }

        progressService.updateProgress(progressId, 30, "正在从源库和目标库提取聚合数据...");
        List<Map<String, Object>> sourceStats = sourceMapper.verifyMigrationAggregate(tableName, numericCols, sampleCustNos);
        List<Map<String, Object>> targetStats = new ArrayList<>();

        List<Map<String, Object>> ts = targetMapper.verifyMigrationAggregate(tempPrefix, numericCols, sampleCustNos);
        if (ts != null) targetStats.addAll(ts);
        
        progressService.updateProgress(progressId, 85, "正在进行最后的数据校验核对...");
        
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
        
        // 全量客户数据对比 (对本次任务中的所有客户逐一对比数据行与状态)
        List<String> allCustNos = sourceMapper.getTaskCustomerNos(taskId, 1000000, 0);
        
        List<Map<String, Object>> sampleDetails = new ArrayList<>();
        boolean sampleMatch = true;
        
        for (String cNo : allCustNos) {
            Map<String, Object> detail = new HashMap<>();
            detail.put("custNo", cNo);
            
            List<String> sc = Collections.singletonList(cNo);
            List<Map<String, Object>> sRows = sourceMapper.getDataByCustNos(tableName, sc);
            List<Map<String, Object>> tRows = new ArrayList<>();
            try {
                tRows = targetMapper.getDataByCustNos(tempPrefix, sc);
            } catch(Exception ignored) {}
            
            detail.put("sourceCount", sRows.size());
            detail.put("targetCount", tRows.size());
            detail.put("sourceData", sRows.isEmpty() ? null : sRows.get(0));
            detail.put("targetData", tRows.isEmpty() ? null : tRows.get(0));
            
            boolean rowMatch = (sRows.size() == tRows.size());
            if (rowMatch && !sRows.isEmpty()) {
                Map<String, Object> sRow = sRows.get(0);
                Map<String, Object> tRow = tRows.get(0);
                rowMatch = sRow.entrySet().stream().allMatch(e -> {
                    Object tVal = tRow.get(e.getKey());
                    return e.getValue() == null ? tVal == null : e.getValue().toString().equals(tVal != null ? tVal.toString() : "");
                });
            }
            detail.put("match", rowMatch);
            if (!rowMatch) sampleMatch = false;
            
            sampleDetails.add(detail);
        }
        
        result.put("sampleMatch", sampleMatch);
        result.put("sampleDetails", sampleDetails);
        result.put("hasCustNo", true);
        
        return result;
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
    public void commitMigrationAsync(String progressId, String taskId, String tableName, String tempPrefix, String envId) {
        if (envId != null && !envId.trim().isEmpty()) {
            com.oceanbase.migrator.config.EnvContextHolder.setEnvId(envId);
        }
        try {
            commitMigrationInternal(progressId, tableName, tempPrefix);
            recordMigratedTable(taskId, tableName);
            progressService.completeTask(progressId, null, "正式迁移完成");
        } catch (Exception e) {
            log.error("正式迁移合并异步任务抛出异常", e);
            progressService.failTask(progressId, e.getMessage());
        } finally {
            com.oceanbase.migrator.config.EnvContextHolder.clear();
        }
    }

    private void commitMigrationInternal(String progressId, String tableName, String tempPrefix) {
        progressService.updateProgress(progressId, 50, "正在合并全表数据...");
        commitSingleTable(tempPrefix, tableName);
    }

    private void commitSingleTable(String tempTable, String formalTable) {
        List<Map<String, Object>> columns = targetMapper.getColumns(tempTable);
        if (columns.isEmpty()) return;
        List<String> cols = columns.stream().map(c -> (String) c.get("COLUMN_NAME")).collect(Collectors.toList());
        
        targetMapper.insertSelect(formalTable, tempTable, cols);
        targetMapper.dropTableIfExists(tempTable);
    }

    public void cleanupTempTables(String tempPrefix) {
        targetMapper.dropTableIfExists(tempPrefix);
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
}
