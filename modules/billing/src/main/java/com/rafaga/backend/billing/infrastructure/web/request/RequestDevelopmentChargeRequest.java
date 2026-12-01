package com.rafaga.backend.billing.infrastructure.web.request;

import java.time.LocalDate;

public record RequestDevelopmentChargeRequest(
        Long amountCop,
        LocalDate dueDate) {
}
