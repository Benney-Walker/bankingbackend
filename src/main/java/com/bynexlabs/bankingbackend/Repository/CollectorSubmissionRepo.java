package com.bynexlabs.bankingbackend.Repository;

import com.bynexlabs.bankingbackend.constant.CollectorSubmissionStatus;
import com.bynexlabs.bankingbackend.models.CollectorSubmission;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface CollectorSubmissionRepo extends JpaRepository<CollectorSubmission, UUID> {

    /** A collector's submission of one day (V55: one per day). */
    Optional<CollectorSubmission> findByCollector_IdAndCollectionDate(UUID collectorId, LocalDate collectionDate);

    boolean existsByCollector_IdAndCollectionDate(UUID collectorId, LocalDate collectionDate);

    boolean existsByCollector_IdAndCollectionDateAndStatus(UUID collectorId, LocalDate collectionDate,
                                                          CollectorSubmissionStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from CollectorSubmission s where s.id = :id")
    Optional<CollectorSubmission> lockById(@Param("id") UUID id);

    Page<CollectorSubmission> findByCollector_Id(UUID collectorId, Pageable pageable);

    Page<CollectorSubmission> findByStatus(CollectorSubmissionStatus status, Pageable pageable);

    Page<CollectorSubmission> findByStatusAndBranch_Id(CollectorSubmissionStatus status, UUID branchId, Pageable pageable);
}
