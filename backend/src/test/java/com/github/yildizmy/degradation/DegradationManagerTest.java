package com.github.yildizmy.degradation;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DegradationManagerTest {

    private DegradationManager manager;
    private DegradationConfig config;

    @BeforeEach
    void setUp() {
        config = new DegradationConfig();
        config.setEnabled(true);
        config.setFailureThreshold(3);
        config.setCircuitOpenDurationMs(1000);
        config.setHalfOpenProbeIntervalMs(500);
        config.setHalfOpenAllowedCalls(2);
        manager = new DegradationManager(config);
    }

    @Test
    void initialLevelIsNormal() {
        assertEquals(DegradationLevel.NORMAL, manager.getCurrentLevel());
        assertFalse(manager.isDegraded());
        assertFalse(manager.isCircuitOpen());
    }

    @Test
    void recordFailureOpensCircuitAfterThreshold() {
        manager.recordFailure();
        manager.recordFailure();
        assertEquals(DegradationLevel.NORMAL, manager.getCurrentLevel());

        manager.recordFailure();
        assertEquals(DegradationLevel.CIRCUIT_OPEN, manager.getCurrentLevel());
        assertTrue(manager.isCircuitOpen());
    }

    @Test
    void recordSuccessResetsFailureCount() {
        manager.recordFailure();
        manager.recordFailure();
        manager.recordSuccess();
        manager.recordFailure();
        assertEquals(DegradationLevel.NORMAL, manager.getCurrentLevel());
    }

    @Test
    void circuitOpenBlocksRequests() {
        for (int i = 0; i < 3; i++) manager.recordFailure();
        assertFalse(manager.allowRequest());
    }

    @Test
    void circuitTransitionsToHalfOpenAfterDuration() throws InterruptedException {
        for (int i = 0; i < 3; i++) manager.recordFailure();
        assertFalse(manager.allowRequest());

        Thread.sleep(1100);

        assertTrue(manager.allowRequest());
        assertEquals(DegradationLevel.DEGRADED, manager.getCurrentLevel());
    }

    @Test
    void halfOpenAllowsLimitedCalls() throws InterruptedException {
        for (int i = 0; i < 3; i++) manager.recordFailure();
        Thread.sleep(1100);

        assertTrue(manager.allowRequest());
        assertTrue(manager.allowRequest());
        assertFalse(manager.allowRequest());
    }

    @Test
    void halfOpenSuccessRecoversToNormal() throws InterruptedException {
        for (int i = 0; i < 3; i++) manager.recordFailure();
        Thread.sleep(1100);

        manager.allowRequest();
        manager.recordSuccess();
        manager.allowRequest();
        manager.recordSuccess();

        assertEquals(DegradationLevel.NORMAL, manager.getCurrentLevel());
    }

    @Test
    void halfOpenFailureReopensCircuit() throws InterruptedException {
        for (int i = 0; i < 3; i++) manager.recordFailure();
        Thread.sleep(1100);

        manager.allowRequest();
        manager.recordFailure();

        assertEquals(DegradationLevel.CIRCUIT_OPEN, manager.getCurrentLevel());
    }

    @Test
    void slowQueryTriggersDegradedState() {
        manager.recordSlowQuery(5000);
        assertEquals(DegradationLevel.DEGRADED, manager.getCurrentLevel());
    }

    @Test
    void slowQueryBelowThresholdDoesNotDegrade() {
        manager.recordSlowQuery(1000);
        assertEquals(DegradationLevel.NORMAL, manager.getCurrentLevel());
    }

    @Test
    void forceOpenSetsCircuitOpen() {
        manager.forceOpen();
        assertEquals(DegradationLevel.CIRCUIT_OPEN, manager.getCurrentLevel());
    }

    @Test
    void forceCloseResetsToNormal() {
        manager.forceOpen();
        manager.forceClose();
        assertEquals(DegradationLevel.NORMAL, manager.getCurrentLevel());
    }

    @Test
    void forceDegradedSetsToDegraded() {
        manager.forceDegraded();
        assertEquals(DegradationLevel.DEGRADED, manager.getCurrentLevel());
    }

    @Test
    void disabledConfigDoesNotChangeState() {
        config.setEnabled(false);
        for (int i = 0; i < 10; i++) manager.recordFailure();
        assertEquals(DegradationLevel.NORMAL, manager.getCurrentLevel());
    }

    @Test
    void getStatusReturnsCorrectInfo() {
        manager.forceOpen();
        var status = manager.getStatus();
        assertEquals(DegradationLevel.CIRCUIT_OPEN, status.level());
        assertTrue(status.enabled());
    }
}
