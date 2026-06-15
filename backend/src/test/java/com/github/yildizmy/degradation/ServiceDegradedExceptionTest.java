package com.github.yildizmy.degradation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ServiceDegradedExceptionTest {

    @Test
    void exceptionContainsAllFields() {
        ServiceDegradedException ex = new ServiceDegradedException(
                "Service unavailable",
                "DEGRADATION_WRITE_DEFERRED",
                30,
                "comp-123"
        );

        assertEquals("Service unavailable", ex.getMessage());
        assertEquals("DEGRADATION_WRITE_DEFERRED", ex.getErrorCode());
        assertEquals(30, ex.getRetryAfterSeconds());
        assertEquals("comp-123", ex.getCompensationId());
    }

    @Test
    void exceptionWithNullCompensationId() {
        ServiceDegradedException ex = new ServiceDegradedException(
                "No cache available",
                "DEGRADATION_NO_CACHE",
                60,
                null
        );

        assertNull(ex.getCompensationId());
    }
}
