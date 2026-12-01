package com.rafaga.backend.billing.infrastructure.web;

import com.rafaga.backend.billing.application.dto.result.SchedulerRunResultDto;
import com.rafaga.backend.billing.application.service.automation.BillingSchedulerService;
import com.rafaga.backend.billing.infrastructure.security.BillingSchedulerHmacVerifier;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/internal/billing/scheduler")
@RequiredArgsConstructor
public class BillingSchedulerController {

    private final BillingSchedulerHmacVerifier hmacVerifier;
    private final BillingSchedulerService schedulerService;

    @PostMapping("/run")
    public SchedulerRunResultDto runDailyCycle(
            @RequestHeader(name = BillingSchedulerHmacVerifier.TIMESTAMP_HEADER, required = false) String timestamp,
            @RequestHeader(name = BillingSchedulerHmacVerifier.SIGNATURE_HEADER, required = false) String signature,
            @RequestBody(required = false) String rawBody) {
        hmacVerifier.verify(timestamp, signature, rawBody);
        return schedulerService.runDailyCycle();
    }
}
