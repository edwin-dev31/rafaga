package com.rafaga.backend.billing.infrastructure.web.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record PublicChargeLookupRequest(
        @NotBlank @Size(max = 100) String identifier) {
}
