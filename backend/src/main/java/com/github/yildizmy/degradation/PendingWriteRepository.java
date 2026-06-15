package com.github.yildizmy.degradation;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Repository
public interface PendingWriteRepository extends JpaRepository<PendingWrite, Long> {

    List<PendingWrite> findByStatusAndNextRetryAtBeforeOrderByCreatedAtAsc(
            PendingWrite.PendingWriteStatus status, Instant now);

    List<PendingWrite> findByStatusOrderByCreatedAtAsc(PendingWrite.PendingWriteStatus status);

    long countByStatus(PendingWrite.PendingWriteStatus status);
}
