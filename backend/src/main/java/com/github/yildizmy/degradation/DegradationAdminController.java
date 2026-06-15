package com.github.yildizmy.degradation;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/degradation")
@RequiredArgsConstructor
public class DegradationAdminController {

    private final DegradationManager degradationManager;
    private final CacheFallbackStore cacheFallbackStore;
    private final PendingWriteRepository pendingWriteRepository;
    private final DegradationConfig config;

    @PreAuthorize("hasRole(T(com.github.yildizmy.domain.enums.RoleType).ROLE_USER)")
    @GetMapping("/status")
    public ResponseEntity<DegradationManager.DegradationStatus> getStatus() {
        return ResponseEntity.ok(degradationManager.getStatus());
    }

    @PreAuthorize("hasRole(T(com.github.yildizmy.domain.enums.RoleType).ROLE_USER)")
    @GetMapping("/cache/stats")
    public ResponseEntity<CacheFallbackStore.CacheStats> getCacheStats() {
        return ResponseEntity.ok(cacheFallbackStore.getStats());
    }

    @PreAuthorize("hasRole(T(com.github.yildizmy.domain.enums.RoleType).ROLE_USER)")
    @GetMapping("/pending-writes/count")
    public ResponseEntity<Map<String, Long>> getPendingWriteCounts() {
        return ResponseEntity.ok(Map.of(
                "pending", pendingWriteRepository.countByStatus(PendingWrite.PendingWriteStatus.PENDING),
                "processing", pendingWriteRepository.countByStatus(PendingWrite.PendingWriteStatus.PROCESSING),
                "deadLetter", pendingWriteRepository.countByStatus(PendingWrite.PendingWriteStatus.DEAD_LETTER),
                "completed", pendingWriteRepository.countByStatus(PendingWrite.PendingWriteStatus.COMPLETED)
        ));
    }

    @PreAuthorize("hasRole(T(com.github.yildizmy.domain.enums.RoleType).ROLE_USER)")
    @PostMapping("/circuit/open")
    public ResponseEntity<Map<String, String>> forceOpen() {
        degradationManager.forceOpen();
        return ResponseEntity.ok(Map.of("action", "CIRCUIT_OPEN", "message", "Circuit breaker forcibly opened"));
    }

    @PreAuthorize("hasRole(T(com.github.yildizmy.domain.enums.RoleType).ROLE_USER)")
    @PostMapping("/circuit/close")
    public ResponseEntity<Map<String, String>> forceClose() {
        degradationManager.forceClose();
        return ResponseEntity.ok(Map.of("action", "CIRCUIT_CLOSE", "message", "Circuit breaker forcibly closed"));
    }

    @PreAuthorize("hasRole(T(com.github.yildizmy.domain.enums.RoleType).ROLE_USER)")
    @PostMapping("/circuit/half-open")
    public ResponseEntity<Map<String, String>> forceHalfOpen() {
        degradationManager.forceDegraded();
        return ResponseEntity.ok(Map.of("action", "CIRCUIT_HALF_OPEN", "message", "Circuit breaker set to degraded (half-open)"));
    }

    @PreAuthorize("hasRole(T(com.github.yildizmy.domain.enums.RoleType).ROLE_USER)")
    @DeleteMapping("/cache")
    public ResponseEntity<Map<String, String>> clearCache() {
        cacheFallbackStore.invalidateAll();
        return ResponseEntity.ok(Map.of("action", "CACHE_CLEAR", "message", "Fallback cache cleared"));
    }
}
