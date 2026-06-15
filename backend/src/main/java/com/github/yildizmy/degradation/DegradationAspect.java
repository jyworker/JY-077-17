package com.github.yildizmy.degradation;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.UUID;

@Slf4j
@Aspect
@Component
@Order(1)
public class DegradationAspect {

    private final DegradationManager degradationManager;
    private final CacheFallbackStore cacheFallbackStore;
    private final PendingWriteRepository pendingWriteRepository;
    private final DegradationConfig config;
    private final ObjectMapper objectMapper;

    public DegradationAspect(DegradationManager degradationManager,
                             CacheFallbackStore cacheFallbackStore,
                             PendingWriteRepository pendingWriteRepository,
                             DegradationConfig config,
                             ObjectMapper objectMapper) {
        this.degradationManager = degradationManager;
        this.cacheFallbackStore = cacheFallbackStore;
        this.pendingWriteRepository = pendingWriteRepository;
        this.config = config;
        this.objectMapper = objectMapper;
    }

    @Around("execution(* com.github.yildizmy.service.WalletService.findById(..)) || " +
            "execution(* com.github.yildizmy.service.WalletService.findByIban(..)) || " +
            "execution(* com.github.yildizmy.service.WalletService.findByUserId(..)) || " +
            "execution(* com.github.yildizmy.service.WalletService.findAll(..)) || " +
            "execution(* com.github.yildizmy.service.TransactionService.findById(..)) || " +
            "execution(* com.github.yildizmy.service.TransactionService.findByReferenceNumber(..)) || " +
            "execution(* com.github.yildizmy.service.TransactionService.findAllByUserId(..)) || " +
            "execution(* com.github.yildizmy.service.TransactionService.findAll(..)) || " +
            "execution(* com.github.yildizmy.service.UserService.findById(..)) || " +
            "execution(* com.github.yildizmy.service.TypeService.findById(..)) || " +
            "execution(* com.github.yildizmy.service.TypeService.findAll(..))")
    public Object aroundReadOperation(ProceedingJoinPoint joinPoint) throws Throwable {
        if (!config.isEnabled()) {
            return joinPoint.proceed();
        }

        String cacheKey = buildCacheKey(joinPoint);

        if (degradationManager.isCircuitOpen()) {
            if (degradationManager.allowRequest()) {
                return executeWithFallback(joinPoint, cacheKey, true);
            }
            return serveFromCacheOrThrow(joinPoint, cacheKey);
        }

        if (degradationManager.isDegraded()) {
            return executeWithFallback(joinPoint, cacheKey, true);
        }

        return executeWithMetrics(joinPoint, cacheKey);
    }

    @Around("execution(* com.github.yildizmy.service.WalletService.create(..)) || " +
            "execution(* com.github.yildizmy.service.WalletService.update(..)) || " +
            "execution(* com.github.yildizmy.service.WalletService.deleteById(..)) || " +
            "execution(* com.github.yildizmy.service.WalletService.transferFunds(..)) || " +
            "execution(* com.github.yildizmy.service.WalletService.addFunds(..)) || " +
            "execution(* com.github.yildizmy.service.WalletService.withdrawFunds(..)) || " +
            "execution(* com.github.yildizmy.service.TransactionService.create(..)) || " +
            "execution(* com.github.yildizmy.service.AuthService.signup(..)) || " +
            "execution(* com.github.yildizmy.service.AuthService.login(..))")
    public Object aroundWriteOperation(ProceedingJoinPoint joinPoint) throws Throwable {
        if (!config.isEnabled()) {
            return joinPoint.proceed();
        }

        if (degradationManager.isCircuitOpen()) {
            if (!degradationManager.allowRequest()) {
                return handleWriteDegradation(joinPoint);
            }
        }

        if (degradationManager.isDegraded()) {
            return executeWriteWithFallback(joinPoint);
        }

        return executeWriteWithMetrics(joinPoint);
    }

    private Object executeWithFallback(ProceedingJoinPoint joinPoint, String cacheKey, boolean isRead) throws Throwable {
        try {
            long start = System.currentTimeMillis();
            Object result = joinPoint.proceed();
            long duration = System.currentTimeMillis() - start;

            degradationManager.recordSuccess();
            if (isRead) {
                cacheFallbackStore.put(cacheKey, result);
            }
            degradationManager.recordSlowQuery(duration);

            return result;
        } catch (Exception e) {
            degradationManager.recordFailure();
            if (isRead) {
                return serveFromCacheOrThrow(joinPoint, cacheKey);
            }
            throw e;
        }
    }

    private Object executeWithMetrics(ProceedingJoinPoint joinPoint, String cacheKey) throws Throwable {
        try {
            long start = System.currentTimeMillis();
            Object result = joinPoint.proceed();
            long duration = System.currentTimeMillis() - start;

            degradationManager.recordSuccess();
            cacheFallbackStore.put(cacheKey, result);
            degradationManager.recordSlowQuery(duration);

            return result;
        } catch (Exception e) {
            degradationManager.recordFailure();
            return serveFromCacheOrThrow(joinPoint, cacheKey);
        }
    }

    private Object serveFromCacheOrThrow(ProceedingJoinPoint joinPoint, String cacheKey) throws Throwable {
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        Class<?> returnType = signature.getReturnType();

        var cached = cacheFallbackStore.get(cacheKey, returnType);
        if (cached.isPresent()) {
            log.warn("Serving stale cache for {} (key={})", signature.getMethod().getName(), cacheKey);
            return cached.get();
        }

        throw new ServiceDegradedException(
                "Service temporarily unavailable and no cached data available",
                "DEGRADATION_NO_CACHE",
                (int) (config.getCircuitOpenDurationMs() / 1000),
                null
        );
    }

    private Object executeWriteWithFallback(ProceedingJoinPoint joinPoint) throws Throwable {
        try {
            Object result = joinPoint.proceed();
            degradationManager.recordSuccess();
            return result;
        } catch (Exception e) {
            degradationManager.recordFailure();
            return handleWriteDegradation(joinPoint);
        }
    }

    private Object executeWriteWithMetrics(ProceedingJoinPoint joinPoint) throws Throwable {
        try {
            long start = System.currentTimeMillis();
            Object result = joinPoint.proceed();
            long duration = System.currentTimeMillis() - start;

            degradationManager.recordSuccess();
            degradationManager.recordSlowQuery(duration);

            return result;
        } catch (Exception e) {
            degradationManager.recordFailure();
            throw e;
        }
    }

    private Object handleWriteDegradation(ProceedingJoinPoint joinPoint) {
        String compensationId = persistCompensation(joinPoint);
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();

        throw new ServiceDegradedException(
                "Write operation deferred due to service degradation. Retry later.",
                "DEGRADATION_WRITE_DEFERRED",
                (int) (config.getCircuitOpenDurationMs() / 1000),
                compensationId
        );
    }

    private String persistCompensation(ProceedingJoinPoint joinPoint) {
        try {
            MethodSignature signature = (MethodSignature) joinPoint.getSignature();
            Method method = signature.getMethod();
            String serviceName = joinPoint.getTarget().getClass().getSimpleName();
            String methodName = method.getName();

            Object[] args = joinPoint.getArgs();
            String payload = objectMapper.writeValueAsString(args);

            String compensationId = UUID.randomUUID().toString();

            PendingWrite pendingWrite = new PendingWrite();
            pendingWrite.setServiceName(serviceName);
            pendingWrite.setMethodName(methodName);
            pendingWrite.setOperationType(isTransactional(method) ? "TRANSACTIONAL" : "IDEMPOTENT");
            pendingWrite.setPayload(payload);
            pendingWrite.setCreatedAt(Instant.now());
            pendingWrite.setRetryCount(0);
            pendingWrite.setNextRetryAt(Instant.now().plusMillis(config.getCompensationRetryIntervalMs()));
            pendingWrite.setStatus(PendingWrite.PendingWriteStatus.PENDING);

            try {
                pendingWriteRepository.save(pendingWrite);
            } catch (Exception dbEx) {
                log.error("Failed to persist compensation to DB, service may be fully down: {}", dbEx.getMessage());
            }

            log.warn("Write operation deferred: {}.{} with compensationId={}", serviceName, methodName, compensationId);
            return compensationId;
        } catch (Exception e) {
            log.error("Failed to create compensation record: {}", e.getMessage());
            return null;
        }
    }

    private boolean isTransactional(Method method) {
        return method.getAnnotation(Transactional.class) != null;
    }

    private String buildCacheKey(ProceedingJoinPoint joinPoint) {
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        StringBuilder keyBuilder = new StringBuilder();
        keyBuilder.append(joinPoint.getTarget().getClass().getSimpleName())
                .append(":")
                .append(signature.getMethod().getName());

        Object[] args = joinPoint.getArgs();
        if (args != null && args.length > 0) {
            for (Object arg : args) {
                keyBuilder.append(":").append(arg != null ? arg.toString() : "null");
            }
        }

        return keyBuilder.toString();
    }
}
