package com.oceanbase.migrator.service;

import com.oceanbase.migrator.mapper.source.SourceMapper;
import com.oceanbase.migrator.mapper.target.TargetMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.*;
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

    // ==========================================
    // 导出目标库技术表 SQL (DDL / DML 独立导出)
    // ==========================================

    /**
     * 扫描并获取目标库的所有表清单
     */
    public List<String> getTargetTables() {
        List<String> tables = targetMapper.getTargetTables();
        if (tables == null) return Collections.emptyList();
        // 过滤掉临时表和追踪表
        return tables.stream()
                .filter(t -> !t.startsWith("temp_") && !t.equalsIgnoreCase("migration_task_customers"))
                .collect(Collectors.toList());
    }

    // ------------------------------------------
    // 1. DDL 独立导出逻辑
    // ------------------------------------------

    /**
     * 生成所选表的 DDL SQL 字符串
     */
    public String generateDdlSql(List<String> tableNames) {
        StringBuilder sb = new StringBuilder();
        sb.append("-- ========================================================\n");
        sb.append("-- OceanBase Migrator - Table Structure (DDL)\n");
        sb.append("-- Export Time: ").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date())).append("\n");
        sb.append("-- Total Tables: ").append(tableNames.size()).append("\n");
        sb.append("-- ========================================================\n\n");
        sb.append("SET FOREIGN_KEY_CHECKS = 0;\n\n");

        for (String tbl : tableNames) {
            sb.append("-- ----------------------------\n");
            sb.append("-- Table structure for `").append(tbl).append("`\n");
            sb.append("-- ----------------------------\n");
            sb.append("DROP TABLE IF EXISTS `").append(tbl).append("`;\n");

            try {
                Map<String, Object> ddlMap = targetMapper.getCreateTableDdl(tbl);
                String ddl = ddlMap != null ? (String) ddlMap.get("Create Table") : null;
                if (ddl != null && !ddl.trim().isEmpty()) {
                    sb.append(ddl).append(";\n\n");
                } else {
                    sb.append("-- Warning: Could not retrieve DDL for table ").append(tbl).append("\n\n");
                }
            } catch (Exception e) {
                sb.append("-- Error getting DDL for `").append(tbl).append("`: ").append(e.getMessage()).append("\n\n");
            }
        }

        sb.append("SET FOREIGN_KEY_CHECKS = 1;\n");
        return sb.toString();
    }

    /**
     * 导出 DDL 文件流
     */
    public void exportDdlFile(List<String> tableNames, java.io.OutputStream outputStream) throws java.io.IOException {
        java.io.OutputStreamWriter osw = new java.io.OutputStreamWriter(outputStream, java.nio.charset.StandardCharsets.UTF_8);
        osw.write(generateDdlSql(tableNames));
        osw.flush();
    }

    /**
     * 获取 DDL 预览信息
     */
    public Map<String, Object> previewDdl(List<String> tableNames) {
        Map<String, Object> result = new HashMap<>();
        result.put("totalTables", tableNames.size());
        result.put("ddlContent", generateDdlSql(tableNames));
        return result;
    }

    // ------------------------------------------
    // 2. DML 独立导出逻辑 (>1000条自动拆分为独立文件)
    // ------------------------------------------

    /**
     * 获取 DML 导出元数据与文件规划（按数据量是否大于1000条拆分）
     */
    public Map<String, Object> getDmlExportPlanMetadata(List<String> tableNames) {
        Map<String, Object> result = new HashMap<>();
        if (tableNames == null || tableNames.isEmpty()) {
            result.put("fileList", Collections.emptyList());
            result.put("totalTables", 0);
            result.put("totalRecords", 0L);
            return result;
        }

        List<Map<String, Object>> fileList = new ArrayList<>();
        List<String> smallTables = new ArrayList<>();
        List<Map<String, Object>> largeTables = new ArrayList<>();
        long totalRecords = 0L;

        // 统计各表数据量，划分 <=1000 与 >1000
        for (String tbl : tableNames) {
            Long count = targetMapper.getTableRowCount(tbl);
            if (count == null) count = 0L;
            totalRecords += count;

            if (count > 1000) {
                Map<String, Object> largeTblInfo = new HashMap<>();
                largeTblInfo.put("tableName", tbl);
                largeTblInfo.put("rowCount", count);
                largeTables.add(largeTblInfo);

                Map<String, Object> largeFile = new HashMap<>();
                largeFile.put("fileName", "dml_" + tbl + ".sql");
                largeFile.put("type", "DML_LARGE");
                largeFile.put("tableName", tbl);
                largeFile.put("rowCount", count);
                largeFile.put("description", String.format("独立大表数据插入脚本 (共 %d 条数据)", count));
                fileList.add(largeFile);
            } else {
                smallTables.add(tbl);
            }
        }

        // dml.sql (包含所有数据量 <=1000 的表数据)
        if (!smallTables.isEmpty()) {
            Map<String, Object> dmlCommonFile = new HashMap<>();
            dmlCommonFile.put("fileName", "dml.sql");
            dmlCommonFile.put("type", "DML_COMMON");
            dmlCommonFile.put("tableCount", smallTables.size());
            dmlCommonFile.put("tables", smallTables);
            dmlCommonFile.put("description", String.format("包含 %d 张常规技术表数据插入语句 (每表 ≤1000 条)", smallTables.size()));
            fileList.add(0, dmlCommonFile); // 放在首位
        }

        // 生成首张表的 DML 样本预览
        java.io.StringWriter dmlSw = new java.io.StringWriter();
        if (!tableNames.isEmpty()) {
            try {
                writeTableDml(tableNames.get(0), dmlSw);
            } catch (Exception ignored) {}
        }

        result.put("fileList", fileList);
        result.put("totalTables", tableNames.size());
        result.put("totalRecords", totalRecords);
        result.put("smallTablesCount", smallTables.size());
        result.put("largeTablesCount", largeTables.size());
        result.put("dmlSamplePreview", dmlSw.toString());
        return result;
    }

    /**
     * 导出 DML 打包 ZIP 文件（内含 dml.sql 及大于1000条表的各个 dml_${tableName}.sql）
     */
    public void exportDmlZip(List<String> tableNames, java.io.OutputStream outputStream) throws java.io.IOException {
        java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(outputStream);
        java.io.OutputStreamWriter osw = new java.io.OutputStreamWriter(zos, java.nio.charset.StandardCharsets.UTF_8);

        List<String> smallTables = new ArrayList<>();
        List<String> largeTables = new ArrayList<>();
        for (String tbl : tableNames) {
            Long count = targetMapper.getTableRowCount(tbl);
            if (count != null && count > 1000) {
                largeTables.add(tbl);
            } else {
                smallTables.add(tbl);
            }
        }

        // 1. 写入常规表数据 dml.sql (<= 1000 条)
        if (!smallTables.isEmpty()) {
            zos.putNextEntry(new java.util.zip.ZipEntry("dml.sql"));
            osw.write("-- ========================================================\n");
            osw.write("-- OceanBase Migrator - Table Data (DML: Small Tables <= 1000 rows)\n");
            osw.write("-- Export Time: " + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()) + "\n");
            osw.write("-- Total Small Tables: " + smallTables.size() + "\n");
            osw.write("-- ========================================================\n\n");
            osw.write("SET FOREIGN_KEY_CHECKS = 0;\n\n");
            for (String tbl : smallTables) {
                writeTableDml(tbl, osw);
            }
            osw.write("SET FOREIGN_KEY_CHECKS = 1;\n");
            osw.flush();
            zos.closeEntry();
        }

        // 2. 大于 1000 条的数据表，单独写入 dml_${tableName}.sql
        for (String tbl : largeTables) {
            String entryName = "dml_" + tbl + ".sql";
            zos.putNextEntry(new java.util.zip.ZipEntry(entryName));
            osw.write("-- ========================================================\n");
            osw.write("-- OceanBase Migrator - Table Data (DML: Large Table `" + tbl + "` > 1000 rows)\n");
            osw.write("-- Export Time: " + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()) + "\n");
            osw.write("-- ========================================================\n\n");
            osw.write("SET FOREIGN_KEY_CHECKS = 0;\n\n");
            writeTableDml(tbl, osw);
            osw.write("SET FOREIGN_KEY_CHECKS = 1;\n");
            osw.flush();
            zos.closeEntry();
        }

        zos.finish();
        zos.flush();
    }

    /**
     * 写入单张表的 DML SQL 到 Writer 中
     */
    public void writeTableDml(String tableName, java.io.Writer writer) throws java.io.IOException {
        List<Map<String, Object>> columnsInfo = targetMapper.getColumns(tableName);
        if (columnsInfo == null || columnsInfo.isEmpty()) {
            writer.write("-- Warning: No columns found for table `" + tableName + "`\n\n");
            return;
        }
        List<String> columns = columnsInfo.stream()
                .map(c -> (String) c.get("COLUMN_NAME"))
                .collect(Collectors.toList());

        Long totalCount = targetMapper.getTableRowCount(tableName);
        if (totalCount == null) totalCount = 0L;

        writer.write("-- ----------------------------\n");
        writer.write("-- Records of `" + tableName + "` (Total: " + totalCount + ")\n");
        writer.write("-- ----------------------------\n");

        if (totalCount == 0) {
            writer.write("-- (Table has no records)\n\n");
            return;
        }

        int pageSize = 500;
        long offset = 0;
        String columnListStr = columns.stream().map(c -> "`" + c + "`").collect(Collectors.joining(", "));

        while (offset < totalCount) {
            List<Map<String, Object>> rows = targetMapper.getFullTableData(tableName, pageSize, offset);
            if (rows == null || rows.isEmpty()) break;

            writer.write("INSERT INTO `" + tableName + "` (" + columnListStr + ") VALUES\n");
            for (int i = 0; i < rows.size(); i++) {
                Map<String, Object> row = rows.get(i);
                writer.write("  (");
                for (int cIdx = 0; cIdx < columns.size(); cIdx++) {
                    String col = columns.get(cIdx);
                    Object val = row.get(col);
                    writer.write(formatSqlValue(val));
                    if (cIdx < columns.size() - 1) {
                        writer.write(", ");
                    }
                }
                writer.write(")");
                if (i < rows.size() - 1) {
                    writer.write(",\n");
                } else {
                    writer.write(";\n");
                }
            }
            writer.write("\n");
            offset += rows.size();
        }
        writer.write("\n");
    }

    /**
     * 将 SQL 字段值格式化并转义
     */
    private String formatSqlValue(Object val) {
        if (val == null) {
            return "NULL";
        }
        if (val instanceof Number) {
            return val.toString();
        }
        if (val instanceof Boolean) {
            return (Boolean) val ? "1" : "0";
        }
        if (val instanceof byte[]) {
            byte[] bytes = (byte[]) val;
            StringBuilder sb = new StringBuilder("0x");
            for (byte b : bytes) {
                sb.append(String.format("%02X", b));
            }
            return sb.toString();
        }
        String str = val.toString();
        // 转义反斜杠和单引号
        str = str.replace("\\", "\\\\").replace("'", "\\'");
        return "'" + str + "'";
    }

    /**
     * 单独导出一个指定文件（ddl.sql、dml.sql 或 dml_${tableName}.sql）
     */
    public void exportSingleFile(List<String> tableNames, String targetFileName, java.io.OutputStream outputStream) throws java.io.IOException {
        java.io.OutputStreamWriter osw = new java.io.OutputStreamWriter(outputStream, java.nio.charset.StandardCharsets.UTF_8);

        if ("ddl.sql".equalsIgnoreCase(targetFileName)) {
            osw.write(generateDdlSql(tableNames));
        } else if ("dml.sql".equalsIgnoreCase(targetFileName)) {
            osw.write("-- ========================================================\n");
            osw.write("-- OceanBase Migrator - Table Data (DML: Small Tables <= 1000 rows)\n");
            osw.write("-- Export Time: " + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()) + "\n");
            osw.write("-- ========================================================\n\n");
            osw.write("SET FOREIGN_KEY_CHECKS = 0;\n\n");
            for (String tbl : tableNames) {
                Long count = targetMapper.getTableRowCount(tbl);
                if (count == null || count <= 1000) {
                    writeTableDml(tbl, osw);
                }
            }
            osw.write("SET FOREIGN_KEY_CHECKS = 1;\n");
        } else if (targetFileName != null && targetFileName.startsWith("dml_") && targetFileName.endsWith(".sql")) {
            String tbl = targetFileName.substring(4, targetFileName.length() - 4);
            osw.write("-- ========================================================\n");
            osw.write("-- OceanBase Migrator - Table Data (DML: Large Table `" + tbl + "`)\n");
            osw.write("-- Export Time: " + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()) + "\n");
            osw.write("-- ========================================================\n\n");
            osw.write("SET FOREIGN_KEY_CHECKS = 0;\n\n");
            writeTableDml(tbl, osw);
            osw.write("SET FOREIGN_KEY_CHECKS = 1;\n");
        }
        osw.flush();
    }
}
