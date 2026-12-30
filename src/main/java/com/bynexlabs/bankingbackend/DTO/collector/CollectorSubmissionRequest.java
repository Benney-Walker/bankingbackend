package com.bynexlabs.bankingbackend.DTO.collector;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

/**
 * Which day a collector submits (owner, 2026-12-30: one submission per day). Left out, or with no
 * body at all: today. An earlier day is one the collector missed, picked from their unsubmitted
 * collections.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CollectorSubmissionRequest {

    private LocalDate date;
}
