package com.github.yildizmy.degradation;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;

@Slf4j
@Component
public class CompensationScheduler {

    private final PendingWriteRepository pendingWriteRepository;
    private final DegradationManager degradationManager;
    private final DegradationConfig config;
    private final ObjectMapper objectMapper;
    private final List<Object> services;

    public CompensationScheduler(PendingWriteRepository pendingWriteRepository,
                                  DegradationManager degradationManager,
                                  DegradationConfig config,
                                  ObjectMapper objectMapper,
                                  List<Object> services) {
        this.pendingWriteRepository = pendingWriteRepository;
        this.degradationManager = degradationManager;
        this.config = config;
        this.objectMapper = objectMapper;
        this.services = services;
    }

    @Scheduled(fixedDelayString = "${app.degradation.compensation-retry-interval-ms:60000}")
    public void retryPendingWrites() {
        if (!config.isEnabled()) {
            return;
        }

        if (degradationManager.isCircuitOpen()) {
            log.debug("Skipping compensation retry - circuit breaker is open");
            return;
        }

        List<PendingWrite> pendingWrites = pendingWriteRepository
                .findByStatusAndNextRetryAtBeforeOrderByCreatedAtAsc(
                        PendingWrite.PendingWriteStatus.PENDING, Instant.now());

        if (pendingWrites.isEmpty()) {
            return;
        }

        log.info("Processing {} pending write compensations", pendingWrites.size());

        for (PendingWrite pw : pendingWrites) {
            try {
                pw.setStatus(PendingWrite.PendingWriteStatus.PROCESSING);
                pendingWriteRepository.save(pw);

                Object result = invokeServiceMethod(pw);

                pw.setStatus(PendingWrite.PendingWriteStatus.COMPLETED);
                pendingWriteRepository.save(pw);
                log.info("Compensation completed: id={}, service={}, method={}", pw.getId(), pw.getServiceName(), pw.getMethodName());

                degradationManager.recordSuccess();
            } catch (Exception e) {
                handleCompensationFailure(pw, e);
            }
        }
    }

    private Object invokeServiceMethod(PendingWrite pw) throws Exception {
        Object service = findService(pw.getServiceName());
        if (service == null) {
            throw new IllegalStateException("Service not found: " + pw.getServiceName());
        }

        Class<?>[] paramTypes = deserializeParamTypes(pw.getPayload());
        Object[] args = deserializeArgs(pw.getPayload(), paramTypes);

        Method method = service.getClass().getMethod(pw.getMethodName(), paramTypes);
        return method.invoke(service, args);
    }

    @SuppressWarnings("unchecked")
    private Class<?>[] deserializeParamTypes(String payload) throws Exception {
        var tree = objectMapper.readTree(payload);
        var typesNode = tree.has("paramTypes") ? tree.get("paramTypes") : null;
        if (typesNode == null) {
            return new Class<?>[0];
        }
        Class<?>[] types = new Class<?>[typesNode.size()];
        for (int i = 0; i < typesNode.size(); i++) {
            types[i] = Class.forName(typesNode.get(i).asText());
        }
        return types;
    }

    @SuppressWarnings("unchecked")
    private Object[] deserializeArgs(String payload, Class<?>[] paramTypes) throws Exception {
        var tree = objectMapper.readTree(payload);
        var argsNode = tree.has("args") ? tree.get("args") : null;
        if (argsNode == null) {
            return new Object[0];
        }
        Object[] args = new Object[argsNode.size()];
        for (int i = 0; i < argsNode.size() && i < paramTypes.length; i++) {
            args[i] = objectMapper.treeToValue(argsNode.get(i), paramTypes[i]);
        }
        return args;
    }

    private void handleCompensationFailure(PendingWrite pw, Exception e) {
        int newRetryCount = pw.getRetryCount() + 1;
        pw.setRetryCount(newRetryCount);
        pw.setLastError(truncate(e.getMessage(), 500));

        degradationManager.recordFailure();

        if (newRetryCount >= config.getCompensationMaxRetries()) {
            pw.setStatus(PendingWrite.PendingWriteStatus.DEAD_LETTER);
            log.error("Compensation moved to dead letter: id={}, retries={}", pw.getId(), newRetryCount);
        } else {
            pw.setStatus(PendingWrite.PendingWriteStatus.PENDING);
            pw.setNextRetryAt(Instant.now().plusMillis(calculateBackoff(newRetryCount)));
            log.warn("Compensation retry scheduled: id={}, retryCount={}, nextRetry={}",
                    pw.getId(), newRetryCount, pw.getNextRetryAt());
        }

        pendingWriteRepository.save(pw);
    }

    private long calculateBackoff(int retryCount) {
        long base = config.getCompensationRetryIntervalMs();
        long delay = base * (1L << Math.min(retryCount - 1, 5));
        long jitter = (long) (delay * 0.1 * Math.random());
        return delay + jitter;
    }

    private Object findService(String serviceName) {
        return services.stream()
                .filter(s -> s.getClass().getSimpleName().equals(serviceName))
                .findFirst()
                .orElse(null);
    }

    private String truncate(String s, int maxLen) {
        if (s == null) return null;
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }
}
