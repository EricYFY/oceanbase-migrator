package com.oceanbase.migrator.config;

public class EnvContextHolder {
    private static final ThreadLocal<String> CONTEXT_HOLDER = new InheritableThreadLocal<>();

    public static void setEnvId(String envId) {
        CONTEXT_HOLDER.set(envId);
    }

    public static String getEnvId() {
        return CONTEXT_HOLDER.get();
    }

    public static void clear() {
        CONTEXT_HOLDER.remove();
    }
}
