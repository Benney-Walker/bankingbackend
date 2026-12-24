package com.bynexlabs.bankingbackend.Repository;

import com.bynexlabs.bankingbackend.models.MemberKycRecord;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Page;
import com.bynexlabs.bankingbackend.constant.KycStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface MemberKycRecordRepo extends JpaRepository<MemberKycRecord, UUID> {
    Optional<MemberKycRecord> findByMember_Id(UUID memberId);

    // Review list (roadmap 3.7): managers see every record with the status...
    Page<MemberKycRecord> findByStatus(KycStatus status, Pageable pageable);

    // ...agents only those of their own branch's members (owner, 2026-12-24).
    Page<MemberKycRecord> findByStatusAndMember_Branch_Id(KycStatus status, UUID branchId, Pageable pageable);

    // Owner rule: an ID document number belongs to one member only.
    boolean existsByIdNumberAndMember_IdNot(String idNumber, UUID memberId);

    // Locks the record during a re-upload or a review, so two of them can't both go through.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from MemberKycRecord r where r.id = :id")
    Optional<MemberKycRecord> lockById(@Param("id") UUID id);
}
