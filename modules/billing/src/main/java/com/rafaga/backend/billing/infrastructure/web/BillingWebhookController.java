package com.rafaga.backend.billing.infrastructure.web;

import com.rafaga.backend.billing.application.service.automation.BillingWebhookService;
import com.rafaga.backend.billing.domain.model.enums.WebhookProcessingResult;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/public/webhooks/billing")
@RequiredArgsConstructor
public class BillingWebhookController {

    private final BillingWebhookService webhookService;

    @PostMapping("/{provider}")
    public ResponseEntity<Map<String, String>> receiveWebhook(
            @PathVariable("provider") String provider,
            HttpHeaders headers,
            HttpServletRequest request,
            @RequestBody String rawBody) {
        Map<String, String> singleHeaders = new LinkedHashMap<>();
        headers.forEach((name, values) -> {
            if (values != null && !values.isEmpty()) {
                singleHeaders.put(name, values.getFirst());
            }
        });
        Map<String, String> queryParams = new LinkedHashMap<>();
        if (request != null && request.getParameterMap() != null) {
            request.getParameterMap().forEach((name, values) -> {
                if (values != null && values.length > 0) {
                    queryParams.put(name, values[0]);
                }
            });
        }
        WebhookProcessingResult result = webhookService.processWebhook(provider, singleHeaders, queryParams, rawBody);
        return ResponseEntity.ok(Map.of("result", result.name()));
    }
}
