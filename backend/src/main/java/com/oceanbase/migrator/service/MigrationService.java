package com.oceanbase.migrator.service;

import com.oceanbase.migrator.mapper.source.SourceMapper;
import com.oceanbase.migrator.mapper.target.TargetMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

@Service
public class MigrationService {

    @Autowired
    private SourceMapper sourceMapper;

    @Autowired
    private TargetMapper targetMapper;

    @Autowired
    private ProgressService progressService;

    public List<String> getSourceTables() {
        return sourceMapper.getSourceTables();
    }

    public Map<String, Object> checkSchema(String tableName, boolean sharding) {
        Map<String, Object> result = new HashMap<>();

        // 1. Check source table
        List<Map<String, Object>> sourceColumns = sourceMapper.getColumns(tableName);
        if (sourceColumns.isEmpty()) {
            throw new RuntimeException("源数据库中不存在表：" + tableName);
        }
        Map<String, Object> ddlMap = sourceMapper.getCreateTableDdl(tableName);
        String sourceDdl = ddlMap != null ? (String) ddlMap.get("Create Table") : null;
        Long sourceDataCount = sourceMapper.getTableRowCount(tableName);

        // 2. Check target tables
        List<Map<String, Object>> targetStatusList = new ArrayList<>();
        if (sharding) {
            for (int i = 0; i < 100; i++) {
                String targetTableName = String.format("%s_%02d", tableName, i);
                targetStatusList.add(checkSingleTargetTable(sourceColumns, targetTableName));
            }
        } else {
            targetStatusList.add(checkSingleTargetTable(sourceColumns, tableName));
        }

        // Aggregate overall status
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

    public void createShardingTables(String tableName) {
        Map<String, Object> ddlMap = sourceMapper.getCreateTableDdl(tableName);
        String sourceDdl = ddlMap != null ? (String) ddlMap.get("Create Table") : null;
        if (sourceDdl == null) {
            throw new RuntimeException("源数据库中不存在表：" + tableName);
        }
        for (int i = 0; i < 100; i++) {
            String targetTableName = String.format("%s_%02d", tableName, i);
            String targetDdl = sourceDdl.replaceFirst("CREATE TABLE `?" + tableName + "`?", "CREATE TABLE `" + targetTableName + "`");
            try {
                targetMapper.dropTableIfExists(targetTableName);
                targetMapper.executeDdl(targetDdl);
            } catch (Exception e) {
                throw new RuntimeException("Failed to create sharding table " + targetTableName + ": " + e.getMessage());
            }
        }
    }

    @Async
    public void startTempMigrationAsync(String progressId, String taskId, String tableName, boolean sharding) {
        try {
            String tempPrefix = startTempMigrationInternal(progressId, taskId, tableName, sharding);
            progressService.completeTask(progressId, tempPrefix, "预迁移成功");
        } catch (Exception e) {
            progressService.failTask(progressId, e.getMessage());
        }
    }

    private String startTempMigrationInternal(String progressId, String taskId, String tableName, boolean sharding) {
        String tempPrefix = "temp_" + tableName + "_" + taskId.substring(0, 8);
        
        // 1. Create temp tables
        List<Map<String, Object>> columnsInfo = sourceMapper.getColumns(tableName);
        List<String> columns = columnsInfo.stream().map(c -> (String) c.get("COLUMN_NAME")).collect(Collectors.toList());
        if (sharding) {
            for (int i = 0; i < 100; i++) {
                createOrRecreateTable(tableName, String.format("%s_%02d", tempPrefix, i));
            }
        } else {
            createOrRecreateTable(tableName, tempPrefix);
        }
        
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
                
                if (sharding) {
                    Map<String, List<String>> shardingMap = new HashMap<>();
                    for (String custNo : custNos) {
                        String suffix = custNo.length() >= 2 ? custNo.substring(custNo.length() - 2) : String.format("%02d", Integer.parseInt(custNo));
                        shardingMap.computeIfAbsent(suffix, k -> new ArrayList<>()).add(custNo);
                    }
                    
                    for (Map.Entry<String, List<String>> entry : shardingMap.entrySet()) {
                        String targetTempTable = tempPrefix + "_" + entry.getKey();
                        copyData(tableName, targetTempTable, entry.getValue(), columns);
                    }
                } else {
                    copyData(tableName, tempPrefix, custNos, columns);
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
                
                String targetTempTable = tempPrefix; // sharding is false if !hasCustNo
                
                List<List<Object>> rowsArgs = new ArrayList<>();
                for (Map<String, Object> row : rows) {
                    List<Object> args = new ArrayList<>();
                    for (String colName : columns) {
                        args.add(row.get(colName));
                    }
                    rowsArgs.add(args);
                }
                targetMapper.batchInsert(targetTempTable, columns, rowsArgs);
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
        targetMapper.batchInsert(targetTable, columns, rowsArgs);
    }

    @Async
    public void verifyMigrationAsync(String progressId, String taskId, String tableName, String tempPrefix, boolean sharding, List<String> verifyFields) {
        try {
            Map<String, Object> result = verifyMigrationInternal(progressId, taskId, tableName, tempPrefix, sharding, verifyFields);
            progressService.completeTask(progressId, result, "校验成功");
        } catch (Exception e) {
            progressService.failTask(progressId, e.getMessage());
        }
    }

    private Map<String, Object> verifyMigrationInternal(String progressId, String taskId, String tableName, String tempPrefix, boolean sharding, List<String> verifyFields) {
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
             // Handle empty correctly
             sampleCustNos = new ArrayList<>();
             sampleCustNos.add("-1"); // Dummy
        }

        progressService.updateProgress(progressId, 30, "正在从源库和目标库提取聚合数据...");
        List<Map<String, Object>> sourceStats = sourceMapper.verifyMigrationAggregate(tableName, numericCols, sampleCustNos);
        List<Map<String, Object>> targetStats = new ArrayList<>();

        if (sharding) {
            for (int i = 0; i < 100; i++) {
                String tempTable = String.format("%s_%02d", tempPrefix, i);
                try {
                    List<Map<String, Object>> ts = targetMapper.verifyMigrationAggregate(tempTable, numericCols, sampleCustNos);
                    if (ts != null) targetStats.addAll(ts);
                } catch(Exception e) {} // table might not exist
                
                if (i % 10 == 0) {
                    progressService.updateProgress(progressId, 30 + (i / 2), "正在聚合目标分表数据... (" + i + "%)");
                }
            }
        } else {
            List<Map<String, Object>> ts = targetMapper.verifyMigrationAggregate(tempPrefix, numericCols, sampleCustNos);
            if (ts != null) targetStats.addAll(ts);
        }
        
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
        
        // Data Sampling (Up to 3 customers)
        List<String> threeCustNos = sourceMapper.getTaskCustomerNos(taskId, 3, 0);
        
        List<Map<String, Object>> sampleDetails = new ArrayList<>();
        boolean sampleMatch = true;
        
        for (String cNo : threeCustNos) {
            Map<String, Object> detail = new HashMap<>();
            detail.put("custNo", cNo);
            
            // Source row
            List<String> sc = new ArrayList<>();
            sc.add(cNo);
            List<Map<String, Object>> sRows = sourceMapper.getDataByCustNos(tableName, sc);
            Map<String, Object> sRow = sRows.isEmpty() ? null : sRows.get(0);
            detail.put("sourceData", sRow);
            
            // Target row
            Map<String, Object> tRow = null;
            if (sharding) {
                String suffix = cNo.length() >= 2 ? cNo.substring(cNo.length() - 2) : String.format("%02d", Integer.parseInt(cNo));
                String targetTempTable = tempPrefix + "_" + suffix;
                try {
                    List<Map<String, Object>> tRows = targetMapper.getDataByCustNos(targetTempTable, sc);
                    if (!tRows.isEmpty()) tRow = tRows.get(0);
                } catch(Exception e) {}
            } else {
                try {
                    List<Map<String, Object>> tRows = targetMapper.getDataByCustNos(tempPrefix, sc);
                    if (!tRows.isEmpty()) tRow = tRows.get(0);
                } catch(Exception e) {}
            }
            detail.put("targetData", tRow);
            
            // Compare
            boolean rowMatch = false;
            final Map<String, Object> finalTRow = tRow;
            if (sRow != null && finalTRow != null) {
                rowMatch = sRow.entrySet().stream().allMatch(e -> {
                    Object tVal = finalTRow.get(e.getKey());
                    return e.getValue() == null ? tVal == null : e.getValue().toString().equals(tVal != null ? tVal.toString() : "");
                });
            } else if (sRow == null && finalTRow == null) {
                rowMatch = true;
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
            String pkColumn = pkColumns.get(0); // Use the first PK
            List<Map<String, Object>> sRows = sourceMapper.getSampleData(tableName, 3);
            if (!sRows.isEmpty()) {
                List<Object> pkValues = sRows.stream().map(r -> r.get(pkColumn)).filter(v -> v != null).collect(Collectors.toList());
                if (!pkValues.isEmpty()) {
                    List<Map<String, Object>> tRows = targetMapper.getDataByPk(tempPrefix, pkColumn, pkValues);
                    
                    // Match them by PK
                    for (Map<String, Object> sRow : sRows) {
                        Object pkVal = sRow.get(pkColumn);
                        Map<String, Object> tRow = tRows.stream().filter(r -> pkVal != null && pkVal.toString().equals(r.get(pkColumn) != null ? r.get(pkColumn).toString() : "")).findFirst().orElse(null);
                        
                        Map<String, Object> detail = new HashMap<>();
                        detail.put("custNo", "主键: " + pkVal);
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
    public void commitMigrationAsync(String progressId, String tableName, String tempPrefix, boolean sharding) {
        try {
            commitMigrationInternal(progressId, tableName, tempPrefix, sharding);
            progressService.completeTask(progressId, null, "正式迁移完成");
        } catch (Exception e) {
            progressService.failTask(progressId, e.getMessage());
        }
    }

    private void commitMigrationInternal(String progressId, String tableName, String tempPrefix, boolean sharding) {
        if (sharding) {
            for (int i = 0; i < 100; i++) {
                String tempTable = String.format("%s_%02d", tempPrefix, i);
                String targetTable = String.format("%s_%02d", tableName, i);
                commitSingleTable(tempTable, targetTable);
                progressService.updateProgress(progressId, i, "正在合并目标分表数据... (" + i + "%)");
            }
        } else {
            progressService.updateProgress(progressId, 50, "正在合并全表数据...");
            commitSingleTable(tempPrefix, tableName);
        }
    }

    private void commitSingleTable(String tempTable, String formalTable) {
        List<Map<String, Object>> columns = targetMapper.getColumns(tempTable);
        if (columns.isEmpty()) return;
        List<String> cols = columns.stream().map(c -> (String) c.get("COLUMN_NAME")).collect(Collectors.toList());
        
        targetMapper.insertSelect(formalTable, tempTable, cols);
        targetMapper.dropTableIfExists(tempTable);
    }

    public void cleanupTempTables(String tempPrefix, boolean sharding) {
        if (sharding) {
            for (int i = 0; i < 100; i++) {
                String tempTable = String.format("%s_%02d", tempPrefix, i);
                targetMapper.dropTableIfExists(tempTable);
            }
        } else {
            targetMapper.dropTableIfExists(tempPrefix);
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
}
