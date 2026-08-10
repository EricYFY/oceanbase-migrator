package com.oceanbase.migrator.service;

import com.oceanbase.migrator.mapper.source.SourceMapper;
import com.oceanbase.migrator.mapper.target.TargetMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
public class TechMigrationService {

    @Autowired
    private SourceMapper sourceMapper;

    @Autowired
    private TargetMapper targetMapper;

    public List<String> getSourceTables() {
        return sourceMapper.getSourceTables();
    }

    public Map<String, Object> verifyTechTable(String tableName) {
        Map<String, Object> result = new HashMap<>();
        result.put("tableName", tableName);

        // 1. 检查目标库是否存在该表
        List<Map<String, Object>> targetCols = targetMapper.getColumns(tableName);
        boolean exists = targetCols != null && !targetCols.isEmpty();
        result.put("exists", exists);

        Long sourceCount = sourceMapper.getTableRowCount(tableName);
        if (sourceCount == null) sourceCount = 0L;
        result.put("sourceCount", sourceCount);

        if (!exists) {
            result.put("targetCount", 0L);
            result.put("status", "MISSING");
            result.put("statusLabel", "目标库无此表");
            result.put("isMatch", false);
            result.put("diffRows", Collections.emptyList());
            return result;
        }

        Long targetCount = targetMapper.getTableRowCount(tableName);
        if (targetCount == null) targetCount = 0L;
        result.put("targetCount", targetCount);

        // 2. 获取所有主键列 (支持单主键及复合主键, 例如 TENANT_ID + DICT_KEY + DICT_ID)
        List<String> pkCols = sourceMapper.getPrimaryKeyColumns(tableName);
        boolean hasPk = pkCols != null && !pkCols.isEmpty();
        String pkDisplay = hasPk ? String.join(" + ", pkCols) : "(无显式主键)";
        result.put("pkColumn", pkDisplay);

        List<Map<String, Object>> diffRows = new ArrayList<>();
        boolean isMatch = true;

        if (!Objects.equals(sourceCount, targetCount)) {
            isMatch = false;
        }

        // 3. 分批读取源库数据，按复合主键组合逐批去目标库按 PK 精确匹配对比
        int pageSize = 500;
        long offset = 0;

        while (offset < sourceCount && diffRows.size() < 100) {
            List<Map<String, Object>> sRows = sourceMapper.getFullTableData(tableName, pageSize, offset);
            if (sRows.isEmpty()) break;

            if (hasPk) {
                // 提取源库本批数据的复合主键列表
                List<List<Object>> rowsPkValues = new ArrayList<>();
                for (Map<String, Object> sRow : sRows) {
                    List<Object> pkVals = new ArrayList<>();
                    for (String pkCol : pkCols) {
                        pkVals.add(sRow.get(pkCol));
                    }
                    rowsPkValues.add(pkVals);
                }

                Map<String, Map<String, Object>> targetRowMap = new HashMap<>();
                if (!rowsPkValues.isEmpty()) {
                    // 按本批数据的复合主键组合，去目标表批量查询获取对应的行数据
                    List<Map<String, Object>> tRows = targetMapper.getDataByCompositePk(tableName, pkCols, rowsPkValues);
                    for (Map<String, Object> tr : tRows) {
                        String compositeKeyStr = buildCompositeKey(tr, pkCols);
                        if (compositeKeyStr != null) targetRowMap.put(compositeKeyStr, tr);
                    }
                }

                // 逐条通过复合主键去目标库检索结果中找到对应的数据并对比
                for (Map<String, Object> sRow : sRows) {
                    String sKeyStr = buildCompositeKey(sRow, pkCols);
                    Map<String, Object> tRow = targetRowMap.get(sKeyStr);

                    if (tRow == null) {
                        isMatch = false;
                        Map<String, Object> diff = new HashMap<>();
                        diff.put("pk", "主键: " + sKeyStr);
                        diff.put("diffType", "SOURCE_ONLY");
                        diff.put("sourceData", sRow);
                        diff.put("targetData", null);
                        diff.put("match", false);
                        diffRows.add(diff);
                    } else {
                        // 主键在目标库查到了对应数据，全字段对比
                        boolean rowMatch = sRow.entrySet().stream().allMatch(e -> {
                            Object tVal = tRow.get(e.getKey());
                            return e.getValue() == null ? tVal == null : e.getValue().toString().equals(tVal != null ? tVal.toString() : "");
                        });

                        if (!rowMatch) {
                            isMatch = false;
                            Map<String, Object> diff = new HashMap<>();
                            diff.put("pk", "主键: " + sKeyStr);
                            diff.put("diffType", "VALUE_DIFF");
                            diff.put("sourceData", sRow);
                            diff.put("targetData", tRow);
                            diff.put("match", false);
                            diffRows.add(diff);
                        }
                    }
                }
            } else {
                // 无显式主键时，退回为按 LIMIT/OFFSET 对比
                List<Map<String, Object>> tRows = targetMapper.getFullTableData(tableName, pageSize, offset);
                for (int i = 0; i < sRows.size(); i++) {
                    Map<String, Object> sRow = sRows.get(i);
                    Map<String, Object> tRow = i < tRows.size() ? tRows.get(i) : null;
                    if (tRow == null) {
                        isMatch = false;
                        Map<String, Object> diff = new HashMap<>();
                        diff.put("pk", "第 " + (offset + i + 1) + " 行");
                        diff.put("diffType", "SOURCE_ONLY");
                        diff.put("sourceData", sRow);
                        diff.put("targetData", null);
                        diff.put("match", false);
                        diffRows.add(diff);
                    } else {
                        boolean rowMatch = sRow.entrySet().stream().allMatch(e -> {
                            Object tVal = tRow.get(e.getKey());
                            return e.getValue() == null ? tVal == null : e.getValue().toString().equals(tVal != null ? tVal.toString() : "");
                        });
                        if (!rowMatch) {
                            isMatch = false;
                            Map<String, Object> diff = new HashMap<>();
                            diff.put("pk", "第 " + (offset + i + 1) + " 行");
                            diff.put("diffType", "VALUE_DIFF");
                            diff.put("sourceData", sRow);
                            diff.put("targetData", tRow);
                            diff.put("match", false);
                            diffRows.add(diff);
                        }
                    }
                }
            }

            offset += pageSize;
        }

        // 4. 检查目标库数据量是否大于源库
        if (targetCount > sourceCount && diffRows.size() < 100) {
            isMatch = false;
            Map<String, Object> diff = new HashMap<>();
            diff.put("pk", "目标库存在多余数据");
            diff.put("diffType", "TARGET_ONLY");
            diff.put("sourceData", null);
            diff.put("targetData", Collections.singletonMap("note", "目标库数据量(" + targetCount + "条)大于源库(" + sourceCount + "条)"));
            diff.put("match", false);
            diffRows.add(diff);
        }

        result.put("isMatch", isMatch);
        if (isMatch) {
            result.put("status", "MATCH");
            result.put("statusLabel", "数据完全一致");
        } else {
            result.put("status", "DIFF");
            result.put("statusLabel", "数据存在差异");
        }
        result.put("diffRows", diffRows);

        return result;
    }

    private String buildCompositeKey(Map<String, Object> row, List<String> pkCols) {
        if (pkCols == null || pkCols.isEmpty() || row == null) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pkCols.size(); i++) {
            if (i > 0) sb.append(" | ");
            Object val = row.get(pkCols.get(i));
            sb.append(val != null ? val.toString() : "NULL");
        }
        return sb.toString();
    }

    public Map<String, Object> migrateTechTableDirectly(String tableName) {
        // 1. Get DDL from source
        Map<String, Object> ddlMap = sourceMapper.getCreateTableDdl(tableName);
        String sourceDdl = ddlMap != null ? (String) ddlMap.get("Create Table") : null;
        if (sourceDdl == null) {
            throw new RuntimeException("无法获取源库表 DDL：" + tableName);
        }

        // 2. Drop and Create in target
        targetMapper.dropTableIfExists(tableName);
        targetMapper.executeDdl(sourceDdl);

        // 3. Fetch columns and data from source
        List<Map<String, Object>> columnsInfo = sourceMapper.getColumns(tableName);
        List<String> columns = columnsInfo.stream().map(c -> (String) c.get("COLUMN_NAME")).collect(Collectors.toList());

        int pageSize = 1000;
        long offset = 0;
        long totalCopied = 0;

        while (true) {
            List<Map<String, Object>> rows = sourceMapper.getFullTableData(tableName, pageSize, offset);
            if (rows.isEmpty()) break;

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
                targetMapper.batchInsert(tableName, columns, subList);
            }
            offset += pageSize;
            totalCopied += rows.size();
        }

        Map<String, Object> res = new HashMap<>();
        res.put("tableName", tableName);
        res.put("totalCopied", totalCopied);
        res.put("status", "SUCCESS");
        return res;
    }

    public Map<String, Object> createTableOnly(String tableName) {
        Map<String, Object> ddlMap = sourceMapper.getCreateTableDdl(tableName);
        String sourceDdl = ddlMap != null ? (String) ddlMap.get("Create Table") : null;
        if (sourceDdl == null) {
            throw new RuntimeException("无法获取源库表 DDL：" + tableName);
        }

        targetMapper.dropTableIfExists(tableName);
        targetMapper.executeDdl(sourceDdl);

        Map<String, Object> res = new HashMap<>();
        res.put("tableName", tableName);
        res.put("status", "SUCCESS");
        res.put("message", "建表成功（空表）");
        return res;
    }
}
