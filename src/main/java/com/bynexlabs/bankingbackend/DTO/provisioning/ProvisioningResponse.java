package com.bynexlabs.bankingbackend.DTO.provisioning;

import java.util.UUID;

/** The new administrator's staff ID (also texted to them) and the main branch's ID. */
public record ProvisioningResponse(
        String staffId,

        UUID mainBranchId,

        boolean alreadyProvisioned) {
}
