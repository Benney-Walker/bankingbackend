package com.bynexlabs.bankingbackend.Repository;

import com.bynexlabs.bankingbackend.models.UsedServiceStatusCommand;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;

@Repository
public interface UsedServiceStatusCommandRepo extends JpaRepository<UsedServiceStatusCommand, String> {

    @Modifying
    @Query("delete from UsedServiceStatusCommand c where c.expiresAt < :cutoff")
    int deleteExpiredBefore(@Param("cutoff") OffsetDateTime cutoff);
}
