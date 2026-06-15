package com.github.yildizmy.degradation;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@Slf4j
@Component
public class DegradationManager {

    private final DegradationConfig config;

    private final AtomicReference<DegradationLevel> currentLevel = new AtomicReference<>(DegradationLevel.NORMAL);
    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private final AtomicInteger halfOpenCallCount = new AtomicInteger(0);
    private volatile long circuitOpenedAt = 0;
    private volatile long lastHalfOpenProbeAt = 0;

    public DegradationManager(DegradationConfig config) {
        this.config = config;
    }

    public DegradationLevel getCurrentLevel() {
        return currentLevel.get();
    }

    public boolean isDegraded() {
        DegradationLevel level = currentLevel.get();
        return level == DegradationLevel.DEGRADED || level == DegradationLevel.CIRCUIT_OPEN;
    }

    public boolean isCircuitOpen() {
        return currentLevel.get() == DegradationLevel.CIRCUIT_OPEN;
    }

    public boolean allowRequest() {
        if (!config.isEnabled()) {
            return true;
        }

        DegradationLevel level = currentLevel.get();

        if (level == DegradationLevel.NORMAL) {
            return true;
        }

        if (level == DegradationLevel.CIRCUIT_OPEN) {
            long now = Instant.now().toEpochMilli();
            if (now - circuitOpenedAt >= config.getCircuitOpenDurationMs()) {
                if (now - lastHalfOpenProbeAt >= config.getHalfOpenProbeIntervalMs()) {
                    currentLevel.compareAndSet(DegradationLevel.CIRCUIT_OPEN, DegradationLevel.DEGRADED);
                    halfOpenCallCount.set(1);
                    lastHalfOpenProbeAt = now;
                    log.warn("Circuit breaker entering HALF-OPEN state, allowing probe requests");
                    return true;
                }
            }
            return false;
        }

        if (level == DegradationLevel.DEGRADED) {
            int count = halfOpenCallCount.incrementAndGet();
            if (count <= config.getHalfOpenAllowedCalls()) {
                return true;
            }
            return false;
        }

        return true;
    }

    public void recordSuccess() {
        if (!config.isEnabled()) {
            return;
        }

        DegradationLevel level = currentLevel.get();
        if (level == DegradationLevel.DEGRADED) {
            consecutiveFailures.set(0);
            if (halfOpenCallCount.get() >= config.getHalfOpenAllowedCalls()) {
                currentLevel.compareAndSet(DegradationLevel.DEGRADED, DegradationLevel.NORMAL);
                log.info("Circuit breaker recovered to NORMAL state");
            }
        } else if (level == DegradationLevel.NORMAL) {
            consecutiveFailures.set(0);
        }
    }

    public void recordFailure() {
        if (!config.isEnabled()) {
            return;
        }

        int failures = consecutiveFailures.incrementAndGet();
        DegradationLevel level = currentLevel.get();

        if (level == DegradationLevel.DEGRADED) {
            currentLevel.compareAndSet(DegradationLevel.DEGRADED, DegradationLevel.CIRCUIT_OPEN);
            circuitOpenedAt = Instant.now().toEpochMilli();
            log.error("Circuit breaker re-opened due to failure in HALF-OPEN state, failures={}", failures);
        } else if (level == DegradationLevel.NORMAL && failures >= config.getFailureThreshold()) {
            currentLevel.compareAndSet(DegradationLevel.NORMAL, DegradationLevel.CIRCUIT_OPEN);
            circuitOpenedAt = Instant.now().toEpochMilli();
            log.error("Circuit breaker opened due to {} consecutive failures", failures);
        }
    }

    public void recordSlowQuery(long durationMs) {
        if (!config.isEnabled()) {
            return;
        }

        if (durationMs >= config.getDbLatencyThresholdMs()) {
            log.warn("Slow query detected: {}ms (threshold: {}ms)", durationMs, config.getDbLatencyThresholdMs());
            if (currentLevel.get() == DegradationLevel.NORMAL) {
                currentLevel.set(DegradationLevel.DEGRADED);
                halfOpenCallCount.set(0);
                log.warn("Degradation level changed to DEGRADED due to slow DB query");
            }
        }
    }

    public void forceOpen() {
        currentLevel.set(DegradationLevel.CIRCUIT_OPEN);
        circuitOpenedAt = Instant.now().toEpochMilli();
        log.warn("Circuit breaker forcibly opened by admin");
    }

    public void forceClose() {
        currentLevel.set(DegradationLevel.NORMAL);
        consecutiveFailures.set(0);
        halfOpenCallCount.set(0);
        log.info("Circuit breaker forcibly closed by admin");
    }

    public void forceDegraded() {
        currentLevel.set(DegradationLevel.DEGRADED);
        halfOpenCallCount.set(0);
        lastHalfOpenProbeAt = Instant.now().toEpochMilli();
        log.warn("Circuit breaker forcibly set to DEGRADED by admin");
    }

    public DegradationStatus getStatus() {
        return new DegradationStatus(
                currentLevel.get(),
                consecutiveFailures.get(),
                circuitOpenedAt,
                config.isEnabled()
        );
    }

    public record DegradationStatus(
            DegradationLevel level,
            int consecutiveFailures,
            long circuitOpenedAt,
            boolean enabled
    ) {}
}
