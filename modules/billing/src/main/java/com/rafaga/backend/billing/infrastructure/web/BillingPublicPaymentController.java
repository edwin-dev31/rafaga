package com.rafaga.backend.billing.infrastructure.web;

import com.rafaga.backend.billing.application.dto.PublicChargeLookupResponseDto;
import com.rafaga.backend.billing.application.dto.PublicPaymentInfoDto;
import com.rafaga.backend.billing.application.service.BillingPublicPaymentService;
import com.rafaga.backend.billing.infrastructure.web.request.PublicChargeLookupRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/public/billing")
@RequiredArgsConstructor
public class BillingPublicPaymentController {

    private final BillingPublicPaymentService publicPaymentService;

    @GetMapping("/charges/{reference}/payment-info")
    public ResponseEntity<PublicPaymentInfoDto> getPaymentInfo(@PathVariable("reference") String reference) {
        PublicPaymentInfoDto info = publicPaymentService.getPaymentInfo(reference);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(info);
    }

    @PostMapping("/lookup")
    public ResponseEntity<PublicChargeLookupResponseDto> lookupPayableCharges(
            @Valid @RequestBody PublicChargeLookupRequest request) {
        PublicChargeLookupResponseDto response = publicPaymentService.lookupPayableCharges(request.identifier());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(response);
    }
}
