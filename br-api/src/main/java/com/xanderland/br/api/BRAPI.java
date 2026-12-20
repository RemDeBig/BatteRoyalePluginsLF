package com.xanderland.br.api;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared in-memory service registry owned by the BattleRoyaleAPI plugin classloader.
 * All BR plugins hard-depend on that plugin, so they resolve the same API classes.
 */
public final class BRAPI {
    private static final Map<String, Object> SERVICES = new ConcurrentHashMap<>();

    private BRAPI() {}

    public static <T> void register(Class<T> type, T provider) {
        SERVICES.put(type.getName(), provider);
    }

    public static <T> void unregister(Class<T> type, T provider) {
        SERVICES.remove(type.getName(), provider);
    }

    public static <T> T service(Class<T> type) {
        Object provider = SERVICES.get(type.getName());
        return provider == null ? null : type.cast(provider);
    }

    public static <T> T requireService(Class<T> type) {
        T service = service(type);
        if (service == null) {
            throw new IllegalStateException("Missing Battle Royale service: " + type.getName());
        }
        return service;
    }
}
