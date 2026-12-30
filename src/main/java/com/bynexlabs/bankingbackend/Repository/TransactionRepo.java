package com.bynexlabs.bankingbackend.Repository;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import com.bynexlabs.bankingbackend.constant.TransactionChannel;
import com.bynexlabs.bankingbackend.constant.TransactionStatus;
import com.bynexlabs.bankingbackend.constant.TransactionType;
import com.bynexlabs.bankingbackend.models.Transaction;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface TransactionRepo extends JpaRepository<Transaction, UUID> {

    Optional<Transaction> findByIdempotencyKey(String idempotencyKey);

    // Corrections lock the row they change, so they can't overlap with each other or with the
    // finaliser applying the same payment.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Transaction t where t.id = :id")
    Optional<Transaction> lockById(@Param("id") UUID id);

    /**
     * Holds a PostgreSQL advisory lock on the idempotency key until the caller's transaction
     * ends, so two requests with the same key are handled one after the other: the second sees
     * the first's payment instead of failing on the unique key. Keys whose hashes collide only
     * wait for each other briefly.
     */
    @Query(value = "select count(*) from (select pg_advisory_xact_lock(hashtextextended(:key, 0))) as key_lock",
            nativeQuery = true)
    long lockIdempotencyKey(@Param("key") String key);

    /** A collector's payments not yet handed in with a submission (COMPLETED and FAILED; never PENDING). */
    @Query("""
            select t from Transaction t
            where t.initiatedBy.id = :collectorId and t.channel = com.bynexlabs.bankingbackend.constant.TransactionChannel.COLLECTOR
              and t.collectorSubmission is null and t.status <> com.bynexlabs.bankingbackend.constant.TransactionStatus.PENDING
            order by t.createdAt
            """)
    List<Transaction> findUnsubmittedCollectorPayments(@Param("collectorId") UUID collectorId);

    /** The same, made (by the phone's clock) on one day: what a submission of that day covers. */
    @Query("""
            select t from Transaction t
            where t.initiatedBy.id = :collectorId and t.channel = com.bynexlabs.bankingbackend.constant.TransactionChannel.COLLECTOR
              and t.collectorSubmission is null and t.status <> com.bynexlabs.bankingbackend.constant.TransactionStatus.PENDING
              and t.createdAt >= :from and t.createdAt < :to
            order by t.createdAt
            """)
    List<Transaction> findUnsubmittedCollectorPaymentsMadeBetween(@Param("collectorId") UUID collectorId,
                                                                  @Param("from") LocalDateTime from,
                                                                  @Param("to") LocalDateTime to);

    // Collectors' unsubmitted payments by collector and day (owner, 2026-12-30). Managers' and
    // agents' mobile payments are office cash and never submitted, so only COLLECTOR staff count.
    // Columns, in UnsubmittedCollectionResponse.fromRow's order: staff ID, first and last name,
    // branch ID and name, day, completed count and amount, failed count and amount.
    String UNSUBMITTED_COLLECTIONS = """
            select s.staff_id, s.first_name, s.last_name, b.id, b.name, cast(t.created_at as date) as day,
                   count(*) filter (where t.status = 'COMPLETED'),
                   coalesce(sum(t.amount) filter (where t.status = 'COMPLETED'), 0),
                   count(*) filter (where t.status = 'FAILED'),
                   coalesce(sum(t.amount) filter (where t.status = 'FAILED'), 0)
            from transaction t
            join staffs s on s.id = t.initiated_by
            join branch_table b on b.id = s.branch
            where t.channel = 'COLLECTOR' and t.collector_submission_id is null and t.status <> 'PENDING'
              and exists (select 1 from staff_roles r where r.staff_id = s.id and r.role = 'COLLECTOR')
            """;

    String BY_COLLECTOR_AND_DAY = " group by s.staff_id, s.first_name, s.last_name, b.id, b.name, day order by day, s.staff_id";

    @Query(value = UNSUBMITTED_COLLECTIONS + " and s.id = :collectorId" + BY_COLLECTOR_AND_DAY, nativeQuery = true)
    List<Object[]> unsubmittedCollectionsOf(@Param("collectorId") UUID collectorId);

    @Query(value = UNSUBMITTED_COLLECTIONS + " and s.branch = :branchId" + BY_COLLECTOR_AND_DAY, nativeQuery = true)
    List<Object[]> unsubmittedCollectionsInBranch(@Param("branchId") UUID branchId);

    @Query(value = UNSUBMITTED_COLLECTIONS + BY_COLLECTOR_AND_DAY, nativeQuery = true)
    List<Object[]> unsubmittedCollections();

    /** A collector's payments still PENDING (saved under the old 10-minute window), oldest first. */
    @Query("""
            select t from Transaction t
            where t.initiatedBy.id = :collectorId and t.channel = com.bynexlabs.bankingbackend.constant.TransactionChannel.COLLECTOR
              and t.status = com.bynexlabs.bankingbackend.constant.TransactionStatus.PENDING
            order by t.createdAt
            """)
    List<Transaction> findPendingCollectorPayments(@Param("collectorId") UUID collectorId);

    List<Transaction> findByCollectorSubmission_IdOrderByCreatedAtAsc(UUID submissionId);

    /** Payments named by the location points of a collector's trail. */
    List<Transaction> findByIdempotencyKeyIn(Collection<String> keys);

    /** PENDING collector payments saved before the given time, oldest first (old 10-minute window). */
    @Query(value = """
            select id from transaction
            where status = 'PENDING' and channel = 'COLLECTOR' and created_at <= :closedBefore
            order by created_at
            limit :limit
            """, nativeQuery = true)
    List<UUID> findDuePendingCollectorPayments(@Param("closedBefore") LocalDateTime closedBefore,
                                               @Param("limit") int limit);

    // SKIP LOCKED: if a correction (or another app instance) holds the row, the finaliser leaves
    // it for its next run instead of waiting.
    @Query(value = """
            select * from transaction
            where id = :id and status = 'PENDING' and channel = 'COLLECTOR'
            for update skip locked
            """, nativeQuery = true)
    Optional<Transaction> lockPendingCollectorPayment(@Param("id") UUID id);

    List<Transaction> findByInitiatedBy_IdAndChannelAndCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderByCreatedAtDesc(
            UUID staffId, TransactionChannel channel, LocalDateTime from, LocalDateTime to);

    /** Whether the member has made their first deposit (into any of their accounts). */
    boolean existsByMemberAccount_Member_IdAndTransactionTypeAndStatus(UUID memberId, TransactionType type,
                                                                      TransactionStatus status);

    @Query("""
            select coalesce(sum(t.amount), 0) from Transaction t
            where t.memberAccount.id = :accountId and t.transactionType = :type and t.status = :status
              and t.createdAt >= :from and t.createdAt < :to
            """)
    BigDecimal sumAmounts(@Param("accountId") UUID accountId, @Param("type") TransactionType type,
                          @Param("status") TransactionStatus status,
                          @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** Transactions where the account is either side: the main account or the counterparty. */
    @Query(value = """
            select t from Transaction t left join t.counterpartyAccount c
            where t.memberAccount.id = :accountId or c.id = :accountId
            """, countQuery = """
            select count(t) from Transaction t left join t.counterpartyAccount c
            where t.memberAccount.id = :accountId or c.id = :accountId
            """)
    Page<Transaction> findForAccount(@Param("accountId") UUID accountId, Pageable pageable);

    /**
     * COMPLETED transactions where the account is either side, made on or after the given time,
     * oldest first. For a collector payment created_at is the phone's time (V45). Used for
     * statements: the balance before the period is the current balance minus all of these.
     */
    @Query("""
            select t from Transaction t join fetch t.memberAccount m left join fetch t.counterpartyAccount c
            where (m.id = :accountId or c.id = :accountId)
              and t.status = com.bynexlabs.bankingbackend.constant.TransactionStatus.COMPLETED
              and t.createdAt >= :from
            order by t.createdAt, t.receivedAt, t.id
            """)
    List<Transaction> findCompletedForAccountSince(@Param("accountId") UUID accountId,
                                                   @Param("from") LocalDateTime from);
}
