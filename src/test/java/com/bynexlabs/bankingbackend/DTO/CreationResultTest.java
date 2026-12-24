package com.bynexlabs.bankingbackend.DTO;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

import java.net.URI;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CreationResultTest {

    private static final String TRANSACTION_PATH = "/api/v1/transactions/{transactionId}";

    @Test
    void aNewRecordAnswers201WithItsReadBackPath() {
        UUID id = UUID.randomUUID();

        ResponseEntity<String> response = CreationResult.created("deposit").toResponse(TRANSACTION_PATH, id);

        assertThat(response.getStatusCode().value()).isEqualTo(201);
        assertThat(response.getHeaders().getLocation()).isEqualTo(URI.create("/api/v1/transactions/" + id));
        assertThat(response.getBody()).isEqualTo("deposit");
    }

    @Test
    void aRepeatAnswers200WithTheEarlierRecordAndNoLocation() {
        ResponseEntity<String> response = CreationResult.repeated("deposit")
                .toResponse(TRANSACTION_PATH, UUID.randomUUID());

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().containsHeader(HttpHeaders.LOCATION)).isFalse();
        assertThat(response.getBody()).isEqualTo("deposit");
    }

    @Test
    void pathValuesAreEncoded() {
        ResponseEntity<String> response = CreationResult.created("staff").toResponse("/api/v1/staff/{staffId}", "90 01");

        assertThat(response.getHeaders().getFirst(HttpHeaders.LOCATION)).isEqualTo("/api/v1/staff/90%2001");
    }
}
