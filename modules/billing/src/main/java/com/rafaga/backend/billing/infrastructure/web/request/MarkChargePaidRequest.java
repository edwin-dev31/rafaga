package com.rafaga.backend.billing.infrastructure.web.request;

import jakarta.validation.constraints.Size;

public record MarkChargePaidRequest(
        @Size(max = 64) String paymentMethodType,
        @Size(max = 128) String externalReference,
        Boolean sendConfirmationEmail) {
}
