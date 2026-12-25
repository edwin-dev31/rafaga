package com.rafaga.backend.infrastructure.web.catalogimport;

import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.ImportBatchRequest;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.ImportBatchResponse;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.ImportGuideResponse;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.ValidateImportRequest;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.ValidateImportResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Bulk catalog import endpoints (ZIP / Excel client-unpacked flow):
 * - GET  /api/catalog/import/guide    : exact format spec, plan quotas, and R2 example templates
 * - POST /api/catalog/import/validate : pre-flight validation before uploading images to R2 (400 with guide on errors)
 * - POST /api/catalog/import/batch    : creates up to 10 products per batch with FOR UPDATE plan-limit locking
 */
@RestController
@RequestMapping("/api/catalog/import")
public class CatalogBulkImportController {
    private final CatalogBulkImportService importService;

    public CatalogBulkImportController(CatalogBulkImportService importService) {
        this.importService = importService;
    }

    @GetMapping("/guide")
    public ImportGuideResponse guide() {
        return importService.getGuide();
    }

    @PostMapping("/validate")
    public ResponseEntity<ValidateImportResponse> validate(@Valid @RequestBody ValidateImportRequest request) {
        ValidateImportResponse result = importService.validate(request);
        return result.valid()
                ? ResponseEntity.ok(result)
                : ResponseEntity.badRequest().body(result);
    }

    @PostMapping("/batch")
    public ImportBatchResponse importBatch(@Valid @RequestBody ImportBatchRequest request) {
        return importService.importBatch(request);
    }
}
