package com.bynexlabs.bankingbackend.models;

import com.bynexlabs.bankingbackend.constant.ServiceStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;

/** The single row (id 1, seeded by V51) holding the service status Bynex Labs last set. */
@Getter
@Setter
@Builder
@AllArgsConstructor
@NoArgsConstructor
@Entity
@Table(name = "service_status")
public class ServiceStatusRecord {

    public static final short SINGLE_ROW_ID = 1;

    @Id
    private Short id;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ServiceStatus status;

    @Column(name = "reason", length = 500)
    private String reason;

    // The credit union's ID on the company side (the command's "sub"), for logs and support.
    @Column(name = "company_reference")
    private String companyReference;

    @Column(name = "last_command_id")
    private String lastCommandId;

    @Column(name = "changed_at", nullable = false)
    private OffsetDateTime changedAt;
}
