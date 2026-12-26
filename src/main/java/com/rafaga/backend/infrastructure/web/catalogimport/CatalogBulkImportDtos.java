package com.rafaga.backend.infrastructure.web.catalogimport;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class CatalogBulkImportDtos {
    private CatalogBulkImportDtos() {
    }

    public record QuotaSnapshot(
            String planId,
            QuotaBucket products,
            QuotaBucket assets,
            QuotaBucket storageBytes) {
    }

    public record QuotaBucket(long used, long limit, long remaining) {
        public static QuotaBucket of(long used, long limit) {
            return new QuotaBucket(used, limit, Math.max(0L, limit - used));
        }
    }

    public record ColumnSpec(
            String name,
            boolean required,
            String type,
            String dependsOn,
            String description,
            String example) {
    }

    public record TemplateExample(
            String industry,
            String title,
            String description,
            String downloadUrl,
            String sampleAttributesFormat) {
    }

    public record ImportGuideResponse(
            QuotaSnapshot tenantQuota,
            long maxZipSizeBytes,
            int maxProductsPerBatch,
            int maxImagesPerProduct,
            long maxImageInputBytes,
            int minImageEdgePixels,
            List<String> allowedImageContentTypes,
            String zipStructure,
            List<String> behaviorRules,
            List<ColumnSpec> requiredColumns,
            List<ColumnSpec> optionalColumns,
            List<TemplateExample> exampleTemplates) {
    }

    public record ValidateImportRequest(
            Long zipSizeBytes,
            Integer totalImagesInZip,
            Long totalImageBytesInZip,
            @NotEmpty @Valid List<ImportProductItem> items) {
    }

    public record ImportBatchRequest(
            @NotEmpty @Valid List<ImportProductItem> items) {
    }

    public record ImportProductItem(
            Integer rowNumber,
            String sku,
            String name,
            String slug,
            String description,
            BigDecimal basePrice,
            BigDecimal compareAtPrice,
            Boolean featured,
            Integer featuredOrder,
            List<String> categories,
            List<ImportVariantItem> variants,
            List<ImportPriceTierItem> priceTiers,
            Integer initialStock,
            List<String> imageFileNames,
            List<UUID> imageAssetIds) {
    }

    public record ImportVariantItem(
            String sku,
            String name,
            Map<String, String> attributes,
            BigDecimal priceAdjustment,
            Integer initialStock) {
    }

    public record ImportPriceTierItem(
            String tierCode,
            String label,
            Integer minQuantity,
            BigDecimal unitPrice,
            BigDecimal discountPercent) {
    }

    public record RowIssue(
            Integer rowNumber,
            String sku,
            String code,
            String message) {
    }

    public record ValidateImportResponse(
            boolean valid,
            int totalItems,
            int newProductsToCreate,
            int skippedExistingCount,
            List<RowIssue> errors,
            List<RowIssue> warnings,
            QuotaSnapshot tenantQuota,
            ImportGuideResponse guide) {
    }

    public record CreatedProductSummary(
            UUID productId,
            String sku,
            String name,
            int variantsCreated,
            int imagesAssociated) {
    }

    public record ImportBatchResponse(
            int requestedCount,
            int createdCount,
            int skippedCount,
            int errorCount,
            List<CreatedProductSummary> created,
            List<RowIssue> skipped,
            List<RowIssue> errors,
            List<RowIssue> warnings,
            QuotaSnapshot remainingQuota) {
    }
}
