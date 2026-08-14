package com.oceanbase.migrator.controller;

import com.oceanbase.migrator.dto.ApiResponse;
import com.oceanbase.migrator.mapper.source.SourceMapper;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.beans.factory.annotation.Autowired;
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
    private SourceMapper sourceMapper;

    @PostMapping("/upload")
    public ApiResponse<Map<String, Object>> uploadCustomerList(@RequestParam("file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return ApiResponse.error("上传的文件为空，请重新选择文件");
        }

        String taskId = UUID.randomUUID().toString().replace("-", "");
        
        try {
            // Ensure the tracking table exists in the source database
            createTrackingTableIfNotExists();

            List<Map<String, String>> batchArgs = new ArrayList<>();
            int count = 0;
            try (Reader reader = new InputStreamReader(file.getInputStream());
                 CSVParser csvParser = new CSVParser(reader, CSVFormat.DEFAULT)) {

                for (CSVRecord csvRecord : csvParser) {
                    if (csvRecord.size() > 0) {
                        String custNo = csvRecord.get(0).trim();
                        if (!custNo.isEmpty()) {
                            Map<String, String> item = new HashMap<>();
                            item.put("taskId", taskId);
                            item.put("custNo", custNo);
                            batchArgs.add(item);
                            count++;
                        }
                    }
                    
                    if (batchArgs.size() >= 1000) {
                        insertBatch(batchArgs);
                        batchArgs.clear();
                    }
                }
                if (!batchArgs.isEmpty()) {
                    insertBatch(batchArgs);
                }

            } catch (Exception e) {
                return ApiResponse.error("解析或保存文件记录失败: " + e.getMessage());
            }

            Map<String, Object> result = new HashMap<>();
            result.put("taskId", taskId);
            result.put("totalCustomers", count);

            return ApiResponse.success(result);
        } catch (Exception e) {
            e.printStackTrace();
            return ApiResponse.error("文件上传处理失败: " + e.getMessage());
        }
    }

    @GetMapping("/list")
    public ApiResponse<Map<String, Object>> getCustomerList(
            @RequestParam("taskId") String taskId,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "10") int size) {
        int offset = (page - 1) * size;
        List<String> list = sourceMapper.getTaskCustomerListPaginated(taskId, size, offset);
        Long total = sourceMapper.getTaskCustomersCount(taskId);
        
        Map<String, Object> result = new HashMap<>();
        result.put("list", list);
        result.put("total", total);
        return ApiResponse.success(result);
    }

    private void createTrackingTableIfNotExists() {
        try {
            sourceMapper.createTrackingTableIfNotExists();
        } catch (Exception e) {
            // Table might already exist or minor warning, continue
        }
    }

    private void insertBatch(List<Map<String, String>> batchArgs) {
        sourceMapper.insertTaskCustomersBatch(batchArgs);
    }
}
