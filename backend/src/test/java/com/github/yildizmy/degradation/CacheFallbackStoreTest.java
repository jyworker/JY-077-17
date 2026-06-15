package com.github.yildizmy.degradation;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class CacheFallbackStoreTest {

    private CacheFallbackStore store;
    private DegradationConfig config;

    @BeforeEach
    void setUp() {
        config = new DegradationConfig();
        config.setCacheTtlSeconds(60);
        config.setCacheMaxSize(100);
        store = new CacheFallbackStore(config, new ObjectMapper());
    }

    @Test
    void putAndGetReturnsCachedValue() {
        TestDto dto = new TestDto("wallet-1", 100.0);
        store.put("WalletService:findById:1", dto);

        Optional<TestDto> result = store.get("WalletService:findById:1", TestDto.class);
        assertTrue(result.isPresent());
        assertEquals("wallet-1", result.get().name());
        assertEquals(100.0, result.get().balance());
    }

    @Test
    void getReturnsEmptyForMissingKey() {
        Optional<TestDto> result = store.get("nonexistent", TestDto.class);
        assertTrue(result.isEmpty());
    }

    @Test
    void invalidateRemovesEntry() {
        TestDto dto = new TestDto("wallet-1", 100.0);
        store.put("key1", dto);
        store.invalidate("key1");
        assertTrue(store.get("key1", TestDto.class).isEmpty());
    }

    @Test
    void invalidateAllClearsCache() {
        store.put("key1", new TestDto("a", 1.0));
        store.put("key2", new TestDto("b", 2.0));
        store.invalidateAll();
        assertTrue(store.get("key1", TestDto.class).isEmpty());
        assertTrue(store.get("key2", TestDto.class).isEmpty());
    }

    @Test
    void getStatsReturnsNonNullStats() {
        TestDto dto = new TestDto("wallet-1", 100.0);
        store.put("key1", dto);
        store.get("key1", TestDto.class);

        var stats = store.getStats();
        assertEquals(1, stats.size());
        assertTrue(stats.hits() >= 1);
    }

    @Test
    void typeMismatchReturnsEmpty() {
        TestDto dto = new TestDto("wallet-1", 100.0);
        store.put("key1", dto);

        Optional<String> result = store.get("key1", String.class);
        assertTrue(result.isEmpty());
    }

    record TestDto(String name, double balance) {}
}
