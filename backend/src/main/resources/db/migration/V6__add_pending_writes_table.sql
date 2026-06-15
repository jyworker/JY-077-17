CREATE SEQUENCE IF NOT EXISTS pending_write_seq START WITH 1 INCREMENT BY 1;

CREATE TABLE pending_writes (
    id          BIGINT PRIMARY KEY,
    service_name VARCHAR(100) NOT NULL,
    method_name VARCHAR(100) NOT NULL,
    operation_type VARCHAR(50) NOT NULL,
    payload     TEXT NOT NULL,
    created_at  TIMESTAMP NOT NULL,
    retry_count INT NOT NULL DEFAULT 0,
    next_retry_at TIMESTAMP NOT NULL,
    status      VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    last_error  TEXT
);

CREATE INDEX idx_pending_writes_status ON pending_writes (status);
CREATE INDEX idx_pending_writes_next_retry ON pending_writes (status, next_retry_at);
