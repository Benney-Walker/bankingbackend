package com.bynexlabs.bankingbackend.models;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;

/** A service status command already applied, remembered until it expires to refuse replays. */
@Getter
@Setter
@Builder
@AllArgsConstructor
@NoArgsConstructor
@Entity
@Table(name = "used_service_status_command")
public class UsedServiceStatusCommand {

    @Id
    @Column(name = "command_id")
    private String commandId;

    @Column(name = "expires_at", nullable = false)
    private OffsetDateTime expiresAt;
}
