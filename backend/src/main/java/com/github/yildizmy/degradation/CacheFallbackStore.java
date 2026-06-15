package com.github.yildizmy.degradation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

@Slf4j
@Component
public class CacheFallbackStore {

    private final Cache<String, CachedEntry> cache;
    private final ObjectMapper objectMapper;

    public CacheFallbackStore(DegradationConfig config, ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.cache = Caffeine.newBuilder()
                .maximumSize(config.getCacheMaxSize())
                .expireAfterWrite(Duration.ofSeconds(config.getCacheTtlSeconds()))
                .recordStats()
                .build();
    }

    public void put(String key, Object value) {
        try {
            String json = objectMapper.writeValueAsString(value);
            cache.put(key, new CachedEntry(value.getClass().getName(), json, System.currentTimeMillis()));
        } catch (Exception e) {
            log.error("Failed to cache value for key={}: {}", key, e.getMessage());
        }
    }

    public <T> Optional<T> get(String key, Class<T> type) {
        CachedEntry entry = cache.getIfPresent(key);
        if (entry == null) {
            return Optional.empty();
        }
        try {
            Class<?> storedType = Class.forName(entry.typeName());
            if (!type.isAssignableFrom(storedType)) {
                log.warn("Cache type mismatch for key={}: expected={}, actual={}", key, type.getName(), storedType.getName());
                return Optional.empty();
            }
            T value = objectMapper.readValue(entry.json(), type);
            return Optional.of(value);
        } catch (Exception e) {
            log.error("Failed to deserialize cache entry for key={}: {}", key, e.getMessage());
            cache.invalidate(key);
            return Optional.empty();
        }
    }

    @SuppressWarnings("unchecked")
    public <T> Optional<T> get(String key) {
        CachedEntry entry = cache.getIfPresent(key);
        if (entry == null) {
            return Optional.empty();
        }
        try {
            Class<?> type = Class.forName(entry.typeName());
            Object value = objectMapper.readValue(entry.json(), type);
            return Optional.of((T) value);
        } catch (Exception e) {
            log.error("Failed to deserialize cache entry for key={}: {}", key, e.getMessage());
            cache.invalidate(key);
            return Optional.empty();
        }
    }

    public void invalidate(String key) {
        cache.invalidate(key);
    }

    public void invalidateAll() {
        cache.invalidateAll();
    }

    public CacheStats getStats() {
        com.github.benmanes.caffeine.cache.stats.CacheStats stats = cache.stats();
        return new CacheStats(
                cache.estimatedSize(),
                stats.hitCount(),
                stats.missCount(),
                stats.hitRate(),
                stats.evictionCount()
        );
    }

    public record CachedEntry(String typeName, String json, long cachedAt) {}
    public record CacheStats(long size, long hits, long misses, double hitRate, long evictions) {}
}
