#!/usr/bin/env bash
set -euo pipefail

BASE_URL="${1:-http://localhost:8080}"
AUTH_TOKEN=""
CONCURRENT=50
DURATION_SEC=30
RAMP_UP_SEC=5

log() { echo "[$(date '+%H:%M:%S')] $*"; }

get_token() {
    local resp
    resp=$(curl -sf "${BASE_URL}/api/v1/auth/login" \
        -H "Content-Type: application/json" \
        -d '{"username":"admin","password":"admin123"}' 2>/dev/null || echo '{}')
    AUTH_TOKEN=$(echo "$resp" | grep -o '"token":"[^"]*"' | cut -d'"' -f4)
    if [ -z "$AUTH_TOKEN" ]; then
        log "WARN: Could not obtain JWT token, some tests will fail"
    fi
}

api_get() {
    local endpoint="$1"
    curl -sf -o /dev/null -w "%{http_code} %{time_total}" \
        "${BASE_URL}${endpoint}" \
        -H "Authorization: Bearer ${AUTH_TOKEN}" 2>/dev/null || echo "000 0.000"
}

api_post() {
    local endpoint="$1"
    local body="$2"
    curl -sf -o /dev/null -w "%{http_code} %{time_total}" \
        "${BASE_URL}${endpoint}" \
        -H "Authorization: Bearer ${AUTH_TOKEN}" \
        -H "Content-Type: application/json" \
        -d "$body" 2>/dev/null || echo "000 0.000"
}

degradation_status() {
    curl -sf "${BASE_URL}/api/v1/degradation/status" \
        -H "Authorization: Bearer ${AUTH_TOKEN}" 2>/dev/null || echo '{"level":"UNKNOWN"}'
}

force_circuit_open() {
    curl -sf -X POST "${BASE_URL}/api/v1/degradation/circuit/open" \
        -H "Authorization: Bearer ${AUTH_TOKEN}" 2>/dev/null || echo '{}'
}

force_circuit_close() {
    curl -sf -X POST "${BASE_URL}/api/v1/degradation/circuit/close" \
        -H "Authorization: Bearer ${AUTH_TOKEN}" 2>/dev/null || echo '{}'
}

cache_stats() {
    curl -sf "${BASE_URL}/api/v1/degradation/cache/stats" \
        -H "Authorization: Bearer ${AUTH_TOKEN}" 2>/dev/null || echo '{}'
}

pending_writes() {
    curl -sf "${BASE_URL}/api/v1/degradation/pending-writes/count" \
        -H "Authorization: Bearer ${AUTH_TOKEN}" 2>/dev/null || echo '{}'
}

read_pressure_test() {
    log "=== Phase 1: Read Interface Pressure Test ==="
    local total=0 ok=0 degraded_cache=0 errors=0
    local end_time=$((SECONDS + DURATION_SEC))

    while [ $SECONDS -lt $end_time ]; do
        result=$(api_get "/api/v1/wallets")
        code=$(echo "$result" | awk '{print $1}')
        latency=$(echo "$result" | awk '{print $2}')
        total=$((total + 1))

        case "$code" in
            200) ok=$((ok + 1)) ;;
            503) degraded_cache=$((degraded_cache + 1)) ;;
            *) errors=$((errors + 1)) ;;
        esac
    done

    log "Read Test Results: total=$total ok=$ok degraded=$degraded_cache errors=$errors"
}

write_pressure_test() {
    log "=== Phase 2: Write Interface Pressure Test ==="
    local total=0 ok=0 deferred=0 errors=0
    local end_time=$((SECONDS + DURATION_SEC))
    local iban_prefix="DE8937040044"

    while [ $SECONDS -lt $end_time ]; do
        local rand_iban="${iban_prefix}$(printf '%010d' $RANDOM)"
        result=$(api_post "/api/v1/wallets" \
            "{\"userId\":1,\"iban\":\"${rand_iban}\",\"name\":\"test-wallet-${RANDOM}\",\"balance\":100.00}")
        code=$(echo "$result" | awk '{print $1}')
        total=$((total + 1))

        case "$code" in
            201) ok=$((ok + 1)) ;;
            503) deferred=$((deferred + 1)) ;;
            *) errors=$((errors + 1)) ;;
        esac
    done

    log "Write Test Results: total=$total ok=$ok deferred=$deferred errors=$errors"
}

concurrent_mixed_load() {
    log "=== Phase 3: Concurrent Mixed Load (${CONCURRENT} virtual users) ==="
    local pids=()

    for i in $(seq 1 $CONCURRENT); do
        (
            local end_time=$((SECONDS + DURATION_SEC))
            while [ $SECONDS -lt $end_time ]; do
                if [ $((RANDOM % 3)) -eq 0 ]; then
                    api_post "/api/v1/wallets/addFunds" \
                        "{\"toWalletIban\":\"DE89370400440532013000\",\"amount\":10.00,\"description\":\"load test\"}" >/dev/null 2>&1
                else
                    api_get "/api/v1/wallets" >/dev/null 2>&1
                fi
            done
        ) &
        pids+=($!)
    done

    for pid in "${pids[@]}"; do
        wait "$pid" 2>/dev/null || true
    done
    log "Concurrent load test completed"
}

degradation_drill() {
    log "============================================"
    log "  DEGRADATION DRILL - Simulated DB Failure"
    log "============================================"

    log "[Step 0] Current degradation status:"
    degradation_status

    log "[Step 1] Forcing circuit breaker OPEN (simulate DB down)"
    force_circuit_open

    log "[Step 2] Verify degradation status:"
    degradation_status

    log "[Step 3] Test read fallback (expect cached data or 503)"
    for i in 1 2 3; do
        result=$(api_get "/api/v1/wallets")
        log "  Read attempt $i: $result"
    done

    log "[Step 4] Test write deferral (expect 503 with compensation ID)"
    for i in 1 2 3; do
        result=$(api_post "/api/v1/wallets/addFunds" \
            "{\"toWalletIban\":\"DE89370400440532013000\",\"amount\":5.00,\"description\":\"drill test\"}")
        log "  Write attempt $i: $result"
    done

    log "[Step 5] Check cache stats and pending writes"
    cache_stats
    pending_writes

    log "[Step 6] Verify security boundary - unauthenticated request must still be rejected"
    local unauth_code
    unauth_code=$(curl -sf -o /dev/null -w "%{http_code}" "${BASE_URL}/api/v1/wallets" 2>/dev/null || echo "000")
    if [ "$unauth_code" = "401" ] || [ "$unauth_code" = "403" ]; then
        log "  PASS: Unauthenticated request rejected ($unauth_code)"
    else
        log "  FAIL: Unauthenticated request NOT rejected ($unauth_code)"
    fi

    log "[Step 7] Force circuit breaker CLOSED (simulate DB recovered)"
    force_circuit_close

    log "[Step 8] Verify normal operation restored:"
    degradation_status
    result=$(api_get "/api/v1/wallets")
    log "  Read after recovery: $result"

    log "============================================"
    log "  DEGRADATION DRILL COMPLETE"
    log "============================================"
}

full_capacity_test() {
    log "============================================"
    log "  CAPACITY PRESSURE TEST"
    log "============================================"
    log "Config: ${CONCURRENT} concurrent users, ${DURATION_SEC}s per phase"

    get_token
    if [ -z "$AUTH_TOKEN" ]; then
        log "ERROR: Cannot proceed without authentication token"
        exit 1
    fi

    log "[Baseline] Current status:"
    degradation_status

    log ""
    read_pressure_test

    log ""
    write_pressure_test

    log ""
    concurrent_mixed_load

    log ""
    log "[Post-Test] Final degradation status:"
    degradation_status
    cache_stats
    pending_writes

    log ""
    log "============================================"
    log "  CAPACITY TEST COMPLETE"
    log "============================================"
}

case "${2:-full}" in
    drill)
        get_token
        degradation_drill
        ;;
    read)
        get_token
        read_pressure_test
        ;;
    write)
        get_token
        write_pressure_test
        ;;
    mixed)
        get_token
        concurrent_mixed_load
        ;;
    full|*)
        full_capacity_test
        ;;
esac
