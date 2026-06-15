package com.github.yildizmy.degradation;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "app.degradation")
public class DegradationConfig {

    private long dbLatencyThresholdMs = 3000;
    private long authTimeoutThresholdMs = 5000;
    private int failureThreshold = 5;
    private long circuitOpenDurationMs = 30000;
    private long halfOpenProbeIntervalMs = 10000;
    private int halfOpenAllowedCalls = 3;
    private long cacheTtlSeconds = 60;
    private long cacheMaxSize = 1000;
    private long compensationRetryIntervalMs = 60000;
    private int compensationMaxRetries = 5;
    private boolean enabled = true;
    private long healthCheckIntervalMs = 5000;
}
