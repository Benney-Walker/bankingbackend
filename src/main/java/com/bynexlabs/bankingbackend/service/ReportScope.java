package com.bynexlabs.bankingbackend.service;

import java.util.UUID;

/** Which branch a report covers: null branch means every branch (administrators only). */
record ReportScope(UUID branchId, String branchName) {
}
