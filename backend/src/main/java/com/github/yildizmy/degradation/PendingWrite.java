package com.github.yildizmy.degradation;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

@Getter
@Setter
@Entity
@Table(name = "pending_writes")
public class PendingWrite {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "pending_write_seq_gen")
    @SequenceGenerator(name = "pending_write_seq_gen", sequenceName = "pending_write_seq", allocationSize = 1)
    private Long id;

    @Column(nullable = false, length = 100)
    private String serviceName;

    @Column(nullable = false, length = 100)
    private String methodName;

    @Column(nullable = false, length = 50)
    private String operationType;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String payload;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private int retryCount;

    @Column(nullable = false)
    private Instant nextRetryAt;

    @Column(length = 20, nullable = false)
    @Enumerated(EnumType.STRING)
    private PendingWriteStatus status;

    @Column(columnDefinition = "TEXT")
    private String lastError;

    public enum PendingWriteStatus {
        PENDING,
        PROCESSING,
        COMPLETED,
        FAILED,
        DEAD_LETTER
    }
}
