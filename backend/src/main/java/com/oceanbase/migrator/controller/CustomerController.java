package com.oceanbase.migrator.controller;

import com.oceanbase.migrator.dto.ApiResponse;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStreamReader;
import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/customer")
@CrossOrigin(origins = "*")
public class CustomerController {

    @Autowired
    @Qualifier("sourceJdbcTemplate")
    private JdbcTemplate sourceJdbcTemplate;

    @PostMapping("/upload")
    public ApiResponse<Map<String, Object>> uploadCustomerList(@RequestParam("file") MultipartFile file) {
        if (file.isEmpty()) {
            return ApiResponse.error("File is empty");
        }

        String taskId = UUID.randomUUID().toString().replace("-", "");
        
        // Ensure the tracking table exists in the source database
        createTrackingTableIfNotExists();

        List<Object[]> batchArgs = new ArrayList<>();
        int count = 0;
        try (Reader reader = new InputStreamReader(file.getInputStream());
             CSVParser csvParser = new CSVParser(reader, CSVFormat.DEFAULT)) {

            for (CSVRecord csvRecord : csvParser) {
                // Assuming the first column is CUST_NO
                if (csvRecord.size() > 0) {
                    String custNo = csvRecord.get(0).trim();
                    if (!custNo.isEmpty()) {
                        batchArgs.add(new Object[]{taskId, custNo});
                        count++;
                    }
                }
                
                // Batch insert every 1000 records
                if (batchArgs.size() >= 1000) {
                    insertBatch(batchArgs);
                    batchArgs.clear();
                }
            }
            // Insert remaining
            if (!batchArgs.isEmpty()) {
                insertBatch(batchArgs);
            }

        } catch (Exception e) {
            e.printStackTrace();
            return ApiResponse.error("Failed to parse and save file: " + e.getMessage());
        }

        Map<String, Object> result = new HashMap<>();
        result.put("taskId", taskId);
        result.put("totalCustomers", count);

        return ApiResponse.success(result);
    }

    @GetMapping("/list")
    public ApiResponse<Map<String, Object>> getCustomerList(
            @RequestParam("taskId") String taskId,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "10") int size) {
        int offset = (page - 1) * size;
        String sql = "SELECT cust_no FROM migration_task_customers WHERE task_id = ? ORDER BY id LIMIT " + size + " OFFSET " + offset;
        List<String> list = sourceJdbcTemplate.queryForList(sql, String.class, taskId);
        
        String countSql = "SELECT COUNT(1) FROM migration_task_customers WHERE task_id = ?";
        Long total = sourceJdbcTemplate.queryForObject(countSql, Long.class, taskId);
        
        Map<String, Object> result = new HashMap<>();
        result.put("list", list);
        result.put("total", total);
        return ApiResponse.success(result);
    }

    private void createTrackingTableIfNotExists() {
        String ddl = "CREATE TABLE IF NOT EXISTS migration_task_customers (" +
                " id BIGINT AUTO_INCREMENT PRIMARY KEY," +
                " task_id VARCHAR(64) NOT NULL," +
                " cust_no VARCHAR(64) NOT NULL," +
                " create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP," +
                " INDEX idx_task_id (task_id)," +
                " INDEX idx_cust_no (cust_no)" +
                ")";
        sourceJdbcTemplate.execute(ddl);
    }

    private void insertBatch(List<Object[]> batchArgs) {
        String sql = "INSERT INTO migration_task_customers (task_id, cust_no) VALUES (?, ?)";
        sourceJdbcTemplate.batchUpdate(sql, batchArgs);
    }
}
