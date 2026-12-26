package com.rafaga.backend.infrastructure.web.catalogimport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.catalog.application.command.CreateProduct;
import com.rafaga.backend.catalog.application.exception.CatalogConflictException;
import com.rafaga.backend.catalog.application.service.CategoryNode;
import com.rafaga.backend.catalog.application.service.CategoryService;
import com.rafaga.backend.catalog.application.service.CategoryView;
import com.rafaga.backend.catalog.application.service.ProductService;
import com.rafaga.backend.catalog.application.service.ProductView;
import com.rafaga.backend.catalog.domain.model.ProductStatus;
import com.rafaga.backend.catalog.domain.model.VariantStatus;
import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.ImportBatchRequest;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.ImportPriceTierItem;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.ImportProductItem;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.ImportVariantItem;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.ValidateImportRequest;
import com.rafaga.backend.inventory.application.service.StockService;
import com.rafaga.backend.media.application.MediaOperations;
import com.rafaga.backend.tenant.application.TenantLimitExceededException;
import com.rafaga.backend.tenant.application.TenantLimits;
import com.rafaga.backend.tenant.application.TenantLimitsQuery;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;

class CatalogBulkImportServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-25T16:00:00Z");

    private ProductService productService;
    private CategoryService categoryService;
    private TenantLimitsQuery limitsQuery;
    private MediaOperations mediaOps;
    private StockService stockService;
    private CatalogImportProperties props;
    private CatalogBulkImportService service;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        TenantContext.setCurrentTenantId("tenant-1");
        productService = mock(ProductService.class);
        categoryService = mock(CategoryService.class);
        limitsQuery = mock(TenantLimitsQuery.class);
        mediaOps = mock(MediaOperations.class);
        stockService = mock(StockService.class);
        props = new CatalogImportProperties();
        props.setApparelTemplateUrl("https://media.rafaga.app/templates/plantilla_catalogo_ropa.xlsx");
        props.setHardwareTemplateUrl("https://media.rafaga.app/templates/plantilla_catalogo_ferreteria_pvc.xlsx");

        ObjectProvider<MediaOperations> mediaOpsProv = mock(ObjectProvider.class);
        ObjectProvider<StockService> stockProv = mock(ObjectProvider.class);
        when(mediaOpsProv.getIfAvailable()).thenReturn(mediaOps);
        when(stockProv.getIfAvailable()).thenReturn(stockService);

        TenantLimits limits = new TenantLimits("tenant-1", "starter", 10, 50, 100_000_000L, 1, 1, NOW);
        when(limitsQuery.getLimits("tenant-1")).thenReturn(limits);
        when(limitsQuery.lockAndFindLimits("tenant-1")).thenReturn(Optional.of(limits));
        when(mediaOps.quotaFor("tenant-1")).thenReturn(new MediaOperations.TenantQuota(50, 100_000_000L, 5, 1_000_000L, 0, 0));

        service = new CatalogBulkImportService(
                productService, categoryService, limitsQuery, mediaOpsProv, stockProv, props);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void returnsGuideWithLiveQuotasAndTwoIndustryTemplates() {
        when(productService.countProducts()).thenReturn(3L);
        var guide = service.getGuide();

        assertThat(guide.tenantQuota().planId()).isEqualTo("starter");
        assertThat(guide.tenantQuota().products().remaining()).isEqualTo(7L);
        assertThat(guide.tenantQuota().assets().remaining()).isEqualTo(45L);
        assertThat(guide.maxProductsPerBatch()).isEqualTo(10);
        assertThat(guide.maxImagesPerProduct()).isEqualTo(8);
        assertThat(guide.exampleTemplates()).hasSize(2);
        assertThat(guide.exampleTemplates().get(0).downloadUrl()).contains("plantilla_catalogo_ropa.xlsx");
        assertThat(guide.exampleTemplates().get(1).downloadUrl()).contains("plantilla_catalogo_ferreteria_pvc.xlsx");
    }

    @Test
    void validateRejectsPlanOverflowAndReturnsGuideWhileSkippingExistingSkus() {
        when(productService.countProducts()).thenReturn(9L); // only 1 remaining!
        when(productService.existsBySku("EXIST-1")).thenReturn(true);
        when(productService.existsBySku("NEW-1")).thenReturn(false);
        when(productService.existsBySku("NEW-2")).thenReturn(false);

        var req = new ValidateImportRequest(
                5_000_000L,
                12,
                2_000_000L,
                List.of(
                        sampleItem(2, "EXIST-1", "Ya existe", List.of()),
                        sampleItem(3, "NEW-1", "Nuevo 1", List.of("1.jpg", "2.jpg", "3.jpg", "4.jpg", "5.jpg", "6.jpg", "7.jpg", "8.jpg", "9.jpg")),
                        sampleItem(4, "NEW-2", "Nuevo 2", List.of("a.jpg"))));

        var res = service.validate(req);
        assertThat(res.valid()).isFalse();
        assertThat(res.skippedExistingCount()).isEqualTo(1);
        assertThat(res.newProductsToCreate()).isEqualTo(2);
        assertThat(res.errors()).anyMatch(e -> "PLAN_PRODUCTS_LIMIT_EXCEEDED".equals(e.code()));
        assertThat(res.warnings()).anyMatch(w -> "PRODUCT_ALREADY_EXISTS".equals(w.code()));
        assertThat(res.warnings()).anyMatch(w -> "EXCESS_IMAGES_IGNORED".equals(w.code()));
        assertThat(res.guide()).isNotNull();
    }

    @Test
    void importBatchCreatesNewProductsSkipsExistingCapsImagesAt8AndPreventsOverflow() {
        when(productService.countProducts()).thenReturn(9L); // only 1 slot left!
        when(productService.existsBySku("EXIST-1")).thenReturn(true);
        when(productService.existsBySku("PVC-1")).thenReturn(false);
        when(productService.existsBySku("PVC-2")).thenReturn(false);
        when(categoryService.getCategoryTree()).thenReturn(List.of());
        UUID catId = UUID.randomUUID();
        when(categoryService.createCategory(eq("Placas PVC"), eq("placas-pvc"), eq(null), eq(0)))
                .thenReturn(new CategoryView(catId, "Placas PVC", "placas-pvc", null, 0));

        UUID prodId = UUID.randomUUID();
        UUID varId = UUID.randomUUID();
        when(productService.createProduct(any(CreateProduct.class))).thenReturn(new ProductView(
                prodId, "PVC-1", "Placa PVC 15mm", "Desc",
                BigDecimal.valueOf(85000), ProductStatus.ACTIVE,
                Set.of(catId),
                List.of(new ProductView.VariantView(varId, "PVC-1-15", "15mm", Map.of("espesor", "15mm"), BigDecimal.ZERO, VariantStatus.ACTIVE)),
                NOW, NOW));

        when(mediaOps.associateProductImages(eq(prodId), any())).thenAnswer(inv -> {
            List<?> ids = inv.getArgument(1);
            assertThat(ids).hasSize(8); // capped at 8 even though 10 were sent!
            return new MediaOperations.AssociationOutcome(8, 0);
        });

        List<UUID> tenImages = java.util.stream.IntStream.range(0, 10).mapToObj(i -> UUID.randomUUID()).toList();
        ImportProductItem pvc1 = new ImportProductItem(
                2, "PVC-1", "Placa PVC 15mm", null, "Desc", BigDecimal.valueOf(85000), null, false, null,
                List.of("Placas PVC"),
                List.of(new ImportVariantItem("PVC-1-15", "15mm", Map.of("espesor", "15mm"), BigDecimal.ZERO, 30)),
                List.of(), null, List.of(), tenImages);

        var resp = service.importBatch(new ImportBatchRequest(List.of(
                sampleItem(1, "EXIST-1", "Existente", List.of()),
                pvc1,
                sampleItem(3, "PVC-2", "Segundo que excede plan", List.of()))));

        assertThat(resp.createdCount()).isEqualTo(1);
        assertThat(resp.skippedCount()).isEqualTo(1);
        assertThat(resp.errorCount()).isEqualTo(1);
        assertThat(resp.created().get(0).imagesAssociated()).isEqualTo(8);
        assertThat(resp.skipped().get(0).code()).isEqualTo("PRODUCT_ALREADY_EXISTS");
        assertThat(resp.errors().get(0).code()).isEqualTo("PLAN_PRODUCTS_LIMIT_EXCEEDED");
        assertThat(resp.warnings()).anyMatch(w -> "EXCESS_IMAGES_IGNORED".equals(w.code()));
        verify(stockService).adjustStock(prodId, varId, 30, "Bulk import initial stock");
    }

    @Test
    void importBatchRejectsMoreThan10ProductsPerBlock() {
        List<ImportProductItem> eleven = java.util.stream.IntStream.range(0, 11)
                .mapToObj(i -> sampleItem(i + 2, "SKU-" + i, "Prod " + i, List.of()))
                .toList();
        assertThatThrownBy(() -> service.importBatch(new ImportBatchRequest(eleven)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("máximo 10");
    }

    @Test
    void validateCoversAllFieldAndQuotaValidationBranches() {
        when(productService.countProducts()).thenReturn(0L);
        var invalidItems = List.of(
                new ImportProductItem(2, " ", " ", null, null, BigDecimal.valueOf(-1), null, false, null,
                        List.of(), List.of(new ImportVariantItem(" ", " ", Map.of(), BigDecimal.ZERO, 0)), List.of(), 0, List.of(), List.of()),
                new ImportProductItem(3, "DUP-1", "Prod A", null, null, BigDecimal.valueOf(100), BigDecimal.valueOf(50), false, null,
                        List.of(), List.of(
                                new ImportVariantItem("V-1", "Var 1", Map.of(), BigDecimal.ZERO, 1),
                                new ImportVariantItem("v-1", "Var Dup", Map.of(), BigDecimal.ZERO, 1)),
                        List.of(), 0, List.of(), List.of()),
                new ImportProductItem(4, "dup-1", "Prod Dup", null, null, BigDecimal.valueOf(100), null, false, null,
                        List.of(), List.of(), List.of(), 0, List.of(), List.of()));

        var res = service.validate(new ValidateImportRequest(
                props.getMaxZipSizeBytes() + 1L, 100, 200_000_000L, invalidItems));

        assertThat(res.valid()).isFalse();
        assertThat(res.errors()).extracting("code").contains(
                "ZIP_TOO_LARGE", "MISSING_SKU", "MISSING_NAME", "INVALID_BASE_PRICE",
                "INVALID_COMPARE_AT_PRICE", "INVALID_VARIANT", "DUPLICATE_VARIANT_SKU",
                "DUPLICATE_SKU_IN_FILE", "PLAN_IMAGES_LIMIT_EXCEEDED", "PLAN_STORAGE_LIMIT_EXCEEDED");
    }

    @Test
    void importBatchHandlesBaseStockPriceTiersExistingCategoryPartialImageAndExceptions() {
        when(productService.countProducts()).thenReturn(0L);
        UUID existingCatId = UUID.randomUUID();
        when(categoryService.getCategoryTree()).thenReturn(List.of(
                new CategoryNode(existingCatId, "Sastrería", "sastreria", 0, List.of())));

        UUID prodId = UUID.randomUUID();
        when(productService.createProduct(any(CreateProduct.class)))
                .thenReturn(new ProductView(prodId, "SIMPLE-1", "Simple", "Desc",
                        BigDecimal.valueOf(50000), ProductStatus.ACTIVE, Set.of(existingCatId), List.of(), NOW, NOW))
                .thenThrow(new CatalogConflictException("SKU conflict"))
                .thenThrow(new TenantLimitExceededException("products", 10, 10))
                .thenThrow(new IllegalStateException("Unexpected error"));
        when(mediaOps.associateProductImages(eq(prodId), any()))
                .thenReturn(new MediaOperations.AssociationOutcome(1, 1));

        ImportProductItem simpleWithTier = new ImportProductItem(
                2, "SIMPLE-1", "Simple", "simple-slug", "Desc", BigDecimal.valueOf(50000), BigDecimal.valueOf(60000),
                true, 1, List.of("Sastrería", " "), List.of(),
                List.of(new ImportPriceTierItem("WHOLESALE", "Mayor", 6, null, BigDecimal.valueOf(20))),
                12, List.of(), List.of(UUID.randomUUID(), UUID.randomUUID()));

        var resp = service.importBatch(new ImportBatchRequest(List.of(
                simpleWithTier,
                sampleItem(3, "CONF-1", "Conflict", List.of()),
                sampleItem(4, "LIM-1", "Limit", List.of()),
                sampleItem(5, "ERR-1", "Error", List.of()))));

        assertThat(resp.createdCount()).isEqualTo(1);
        assertThat(resp.skippedCount()).isEqualTo(1);
        assertThat(resp.errorCount()).isEqualTo(2);
        assertThat(resp.warnings()).anyMatch(w -> "PARTIAL_IMAGE_ASSOCIATION".equals(w.code()));
        verify(stockService).adjustStock(prodId, null, 12, "Bulk import initial stock");
    }

    @Test
    void controllerAndPropertiesExposeExpectedResponses() {
        when(productService.countProducts()).thenReturn(0L);
        props.setMaxZipSizeBytes(209_715_200L);
        props.setMaxProductsPerBatch(10);
        props.setMaxImagesPerProduct(8);
        props.setMaxImageInputBytes(10_485_760L);
        props.setMinImageEdgePixels(640);

        CatalogBulkImportController controller = new CatalogBulkImportController(service);
        assertThat(controller.guide().maxProductsPerBatch()).isEqualTo(10);

        var ok = controller.validate(new ValidateImportRequest(1000L, 1, 1000L, List.of(sampleItem(2, "OK-1", "Ok", List.of()))));
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);

        var bad = controller.validate(new ValidateImportRequest(props.getMaxZipSizeBytes() + 10L, 1, 1000L, List.of(sampleItem(2, "OK-2", "Ok", List.of()))));
        assertThat(bad.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    private static ImportProductItem sampleItem(int row, String sku, String name, List<String> imageNames) {
        return new ImportProductItem(
                row, sku, name, null, "Desc", BigDecimal.valueOf(50000), null, false, null,
                List.of(), List.of(), List.of(), 5, imageNames, List.of());
    }
}
