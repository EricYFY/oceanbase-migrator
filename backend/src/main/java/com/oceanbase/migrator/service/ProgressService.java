package com.oceanbase.migrator.service;

import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class ProgressService {

    public enum Status {
        RUNNING, SUCCESS, FAILED
    }

    public static class ProgressInfo {
        private String id;
        private Status status;
        private int percentage;
        private String message;
        private Object resultData;

        public ProgressInfo(String id) {
            this.id = id;
            this.status = Status.RUNNING;
            this.percentage = 0;
            this.message = "Started";
        }

        public String getId() { return id; }
        public Status getStatus() { return status; }
        public void setStatus(Status status) { this.status = status; }
        public int getPercentage() { return percentage; }
        public void setPercentage(int percentage) { this.percentage = percentage; }
        public String getMessage() { return message; }
        public void setMessage(String message) { this.message = message; }
        public Object getResultData() { return resultData; }
        public void setResultData(Object resultData) { this.resultData = resultData; }
    }

    private final Map<String, ProgressInfo> taskMap = new ConcurrentHashMap<>();

    public String initTask(String id) {
        taskMap.put(id, new ProgressInfo(id));
        return id;
    }

    public void updateProgress(String id, int percentage, String message) {
        ProgressInfo info = taskMap.get(id);
        if (info != null && info.getStatus() == Status.RUNNING) {
            info.setPercentage(percentage);
            info.setMessage(message);
        }
    }

    public void completeTask(String id, Object resultData, String message) {
        ProgressInfo info = taskMap.get(id);
        if (info != null) {
            info.setStatus(Status.SUCCESS);
            info.setPercentage(100);
            info.setMessage(message);
            info.setResultData(resultData);
        }
    }

    public void failTask(String id, String errorMessage) {
        ProgressInfo info = taskMap.get(id);
        if (info != null) {
            info.setStatus(Status.FAILED);
            info.setMessage(errorMessage);
        }
    }

    public ProgressInfo getProgress(String id) {
        return taskMap.get(id);
    }
}
