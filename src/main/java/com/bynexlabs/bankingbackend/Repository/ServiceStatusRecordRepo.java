package com.bynexlabs.bankingbackend.Repository;

import com.bynexlabs.bankingbackend.models.ServiceStatusRecord;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ServiceStatusRecordRepo extends JpaRepository<ServiceStatusRecord, Short> {

    // Commands are applied one at a time, so two arriving together can't both see the old status.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ServiceStatusRecord s where s.id = :id")
    Optional<ServiceStatusRecord> lockById(@Param("id") Short id);
}
