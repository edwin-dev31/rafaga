package com.rafaga.backend.infrastructure.web.catalogimport;

import com.rafaga.backend.catalog.application.command.CreateProduct;
import com.rafaga.backend.catalog.application.exception.CatalogConflictException;
import com.rafaga.backend.catalog.application.service.CategoryNode;
import com.rafaga.backend.catalog.application.service.CategoryService;
import com.rafaga.backend.catalog.application.service.CategoryView;
import com.rafaga.backend.catalog.application.service.ProductService;
import com.rafaga.backend.catalog.application.service.ProductView;
import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.ColumnSpec;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.CreatedProductSummary;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.ImportBatchRequest;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.ImportBatchResponse;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.ImportGuideResponse;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.ImportPriceTierItem;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.ImportProductItem;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.ImportVariantItem;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.QuotaBucket;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.QuotaSnapshot;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.RowIssue;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.TemplateExample;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.ValidateImportRequest;
import com.rafaga.backend.infrastructure.web.catalogimport.CatalogBulkImportDtos.ValidateImportResponse;
import com.rafaga.backend.inventory.application.service.StockService;
import com.rafaga.backend.media.application.MediaOperations;
import com.rafaga.backend.tenant.application.TenantLimitExceededException;
import com.rafaga.backend.tenant.application.TenantLimits;
import com.rafaga.backend.tenant.application.TenantLimitsQuery;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CatalogBulkImportService {
    private final ProductService productService;
    private final CategoryService categoryService;
    private final TenantLimitsQuery limitsQuery;
    private final ObjectProvider<MediaOperations> mediaOperationsProvider;
    private final ObjectProvider<StockService> stockServiceProvider;
    private final CatalogImportProperties properties;

    public CatalogBulkImportService(
            ProductService productService,
            CategoryService categoryService,
            TenantLimitsQuery limitsQuery,
            ObjectProvider<MediaOperations> mediaOperationsProvider,
            ObjectProvider<StockService> stockServiceProvider,
            CatalogImportProperties properties) {
        this.productService = productService;
        this.categoryService = categoryService;
        this.limitsQuery = limitsQuery;
        this.mediaOperationsProvider = mediaOperationsProvider;
        this.stockServiceProvider = stockServiceProvider;
        this.properties = properties;
    }

    @Transactional(readOnly = true)
    public ImportGuideResponse getGuide() {
        QuotaSnapshot quota = currentQuotaSnapshot(TenantContext.getCurrentTenantId());
        return buildGuide(quota);
    }

    @Transactional(readOnly = true)
    public ValidateImportResponse validate(ValidateImportRequest request) {
        String tenantId = TenantContext.getCurrentTenantId();
        QuotaSnapshot quota = currentQuotaSnapshot(tenantId);

        List<RowIssue> errors = new ArrayList<>();
        List<RowIssue> warnings = new ArrayList<>();
        Set<String> seenSkusInBatch = new HashSet<>();
        int newProductsToCreate = 0;
        int skippedExistingCount = 0;

        if (request.zipSizeBytes() != null && request.zipSizeBytes() > properties.getMaxZipSizeBytes()) {
            errors.add(new RowIssue(null, null, "ZIP_TOO_LARGE",
                    "El archivo ZIP supera el tamaño máximo permitido de "
                            + (properties.getMaxZipSizeBytes() / (1024 * 1024)) + " MB"));
        }

        for (int i = 0; i < request.items().size(); i++) {
            ImportProductItem item = request.items().get(i);
            Integer row = item.rowNumber() != null ? item.rowNumber() : (i + 2);
            String sku = trimToNull(item.sku());

            int beforeErrors = errors.size();
            validateItemFields(item, row, sku, seenSkusInBatch, errors, warnings);
            if (errors.size() > beforeErrors) {
                continue;
            }

            if (productService.existsBySku(sku)) {
                skippedExistingCount++;
                warnings.add(new RowIssue(row, sku, "PRODUCT_ALREADY_EXISTS",
                        "El producto con SKU '" + sku + "' ya existe en la tienda y será omitido"));
            } else {
                newProductsToCreate++;
            }
        }

        if (newProductsToCreate > quota.products().remaining()) {
            errors.add(new RowIssue(null, null, "PLAN_PRODUCTS_LIMIT_EXCEEDED",
                    "Tu plan '" + quota.planId() + "' permite máximo " + quota.products().limit()
                            + " productos (disponibles: " + quota.products().remaining()
                            + ", intentando crear: " + newProductsToCreate + ")"));
        }

        if (request.totalImagesInZip() != null && request.totalImagesInZip() > quota.assets().remaining()) {
            errors.add(new RowIssue(null, null, "PLAN_IMAGES_LIMIT_EXCEEDED",
                    "Tu plan '" + quota.planId() + "' permite máximo " + quota.assets().limit()
                            + " imágenes (disponibles: " + quota.assets().remaining()
                            + ", intentando subir: " + request.totalImagesInZip() + ")"));
        }

        if (request.totalImageBytesInZip() != null
                && request.totalImageBytesInZip() > quota.storageBytes().remaining()) {
            errors.add(new RowIssue(null, null, "PLAN_STORAGE_LIMIT_EXCEEDED",
                    "El almacenamiento de las imágenes supera el espacio disponible de tu plan ("
                            + quota.storageBytes().remaining() + " bytes disponibles)"));
        }

        boolean valid = errors.isEmpty();
        return new ValidateImportResponse(
                valid,
                request.items().size(),
                newProductsToCreate,
                skippedExistingCount,
                errors,
                warnings,
                quota,
                valid ? null : buildGuide(quota));
    }

    @Transactional
    public ImportBatchResponse importBatch(ImportBatchRequest request) {
        int maxBatch = properties.getMaxProductsPerBatch();
        if (request.items().size() > maxBatch) {
            throw new IllegalArgumentException(
                    "Cada bloque puede contener máximo " + maxBatch + " productos (recibidos: "
                            + request.items().size() + ")");
        }

        String tenantId = TenantContext.getCurrentTenantId();
        // Pessimistic row lock on tenant_plan_limits prevents concurrent batches from overflowing plan limits.
        TenantLimits lockedLimits = limitsQuery.lockAndFindLimits(tenantId)
                .orElseGet(() -> limitsQuery.getLimits(tenantId));
        long currentProducts = productService.countProducts();

        Map<String, UUID> categorySlugToId = loadExistingCategorySlugs();
        List<CreatedProductSummary> created = new ArrayList<>();
        List<RowIssue> skipped = new ArrayList<>();
        List<RowIssue> errors = new ArrayList<>();
        List<RowIssue> warnings = new ArrayList<>();
        Set<String> seenSkus = new HashSet<>();

        for (int i = 0; i < request.items().size(); i++) {
            ImportProductItem item = request.items().get(i);
            Integer row = item.rowNumber() != null ? item.rowNumber() : (i + 1);
            String sku = trimToNull(item.sku());

            int beforeErrors = errors.size();
            validateItemFields(item, row, sku, seenSkus, errors, warnings);
            if (errors.size() > beforeErrors) {
                continue;
            }

            if (productService.existsBySku(sku)) {
                skipped.add(new RowIssue(row, sku, "PRODUCT_ALREADY_EXISTS",
                        "El producto con SKU '" + sku + "' ya existe en la tienda y fue omitido"));
                continue;
            }

            if (currentProducts + created.size() >= lockedLimits.maxProducts()) {
                errors.add(new RowIssue(row, sku, "PLAN_PRODUCTS_LIMIT_EXCEEDED",
                        "Límite del plan alcanzado (" + lockedLimits.maxProducts()
                                + " productos). No se creó el producto '" + sku + "'"));
                continue;
            }

            try {
                Set<UUID> categoryIds = resolveOrCreateCategories(item.categories(), categorySlugToId);
                List<CreateProduct.Variant> variants = toCommandVariants(item.variants());
                List<CreateProduct.PriceTier> priceTiers = toCommandPriceTiers(item.priceTiers());

                ProductView productView = productService.createProduct(new CreateProduct(
                        sku,
                        item.name().trim(),
                        item.description(),
                        item.basePrice(),
                        categoryIds,
                        variants,
                        Boolean.TRUE.equals(item.featured()),
                        trimToNull(item.slug()),
                        item.compareAtPrice(),
                        item.featuredOrder(),
                        priceTiers));

                applyInitialStock(productView, item, warnings, row);
                int imagesAssociated = associateImages(productView, item, warnings, row);

                created.add(new CreatedProductSummary(
                        productView.id(),
                        productView.sku(),
                        productView.name(),
                        productView.variants().size(),
                        imagesAssociated));
            } catch (CatalogConflictException conflict) {
                skipped.add(new RowIssue(row, sku, "PRODUCT_ALREADY_EXISTS", conflict.getMessage()));
            } catch (TenantLimitExceededException limitEx) {
                errors.add(new RowIssue(row, sku, "PLAN_PRODUCTS_LIMIT_EXCEEDED", limitEx.getMessage()));
            } catch (RuntimeException ex) {
                errors.add(new RowIssue(row, sku, "PRODUCT_IMPORT_ERROR", ex.getMessage()));
            }
        }

        QuotaSnapshot remainingQuota = currentQuotaSnapshot(tenantId);
        return new ImportBatchResponse(
                request.items().size(),
                created.size(),
                skipped.size(),
                errors.size(),
                created,
                skipped,
                errors,
                warnings,
                remainingQuota);
    }

    private void validateItemFields(
            ImportProductItem item,
            Integer row,
            String sku,
            Set<String> seenSkus,
            List<RowIssue> errors,
            List<RowIssue> warnings) {
        if (sku == null) {
            errors.add(new RowIssue(row, null, "MISSING_SKU", "El campo 'sku' es obligatorio"));
        } else if (!seenSkus.add(sku.toLowerCase(Locale.ROOT))) {
            errors.add(new RowIssue(row, sku, "DUPLICATE_SKU_IN_FILE",
                    "El SKU '" + sku + "' está repetido dentro del mismo archivo"));
        }

        if (trimToNull(item.name()) == null) {
            errors.add(new RowIssue(row, sku, "MISSING_NAME", "El campo 'name' es obligatorio"));
        }

        if (item.basePrice() == null || item.basePrice().compareTo(BigDecimal.ZERO) < 0) {
            errors.add(new RowIssue(row, sku, "INVALID_BASE_PRICE",
                    "El campo 'basePrice' es obligatorio y debe ser >= 0"));
        } else if (item.compareAtPrice() != null
                && item.compareAtPrice().compareTo(item.basePrice()) < 0) {
            errors.add(new RowIssue(row, sku, "INVALID_COMPARE_AT_PRICE",
                    "'compareAtPrice' no puede ser menor que 'basePrice'"));
        }

        if (item.variants() != null) {
            Set<String> seenVariantSkus = new HashSet<>();
            for (ImportVariantItem v : item.variants()) {
                String vSku = trimToNull(v.sku());
                if (vSku == null || trimToNull(v.name()) == null) {
                    errors.add(new RowIssue(row, sku, "INVALID_VARIANT",
                            "Cada variante debe tener 'sku' y 'name'"));
                } else if (!seenVariantSkus.add(vSku.toLowerCase(Locale.ROOT))) {
                    errors.add(new RowIssue(row, sku, "DUPLICATE_VARIANT_SKU",
                            "SKU de variante duplicado '" + vSku + "' en el producto '" + sku + "'"));
                }
            }
        }

        int imageCount = item.imageAssetIds() != null && !item.imageAssetIds().isEmpty()
                ? item.imageAssetIds().size()
                : (item.imageFileNames() != null ? item.imageFileNames().size() : 0);
        if (imageCount > properties.getMaxImagesPerProduct()) {
            warnings.add(new RowIssue(row, sku, "EXCESS_IMAGES_IGNORED",
                    "El producto '" + sku + "' tiene " + imageCount
                            + " imágenes; solo se cargarán las primeras " + properties.getMaxImagesPerProduct()));
        }
    }

    private Map<String, UUID> loadExistingCategorySlugs() {
        Map<String, UUID> map = new HashMap<>();
        collectCategorySlugs(categoryService.getCategoryTree(), map);
        return map;
    }

    private void collectCategorySlugs(List<CategoryNode> nodes, Map<String, UUID> out) {
        if (nodes == null) {
            return;
        }
        for (CategoryNode node : nodes) {
            if (node.slug() != null) {
                out.put(node.slug().toLowerCase(Locale.ROOT), node.id());
            }
            collectCategorySlugs(node.children(), out);
        }
    }

    private Set<UUID> resolveOrCreateCategories(List<String> categoryNames, Map<String, UUID> cache) {
        if (categoryNames == null || categoryNames.isEmpty()) {
            return Set.of();
        }
        Set<UUID> ids = new LinkedHashSet<>();
        for (String raw : categoryNames) {
            String trimmed = trimToNull(raw);
            if (trimmed == null) {
                continue;
            }
            String slug = slugify(trimmed);
            UUID existing = cache.get(slug);
            if (existing != null) {
                ids.add(existing);
            } else {
                CategoryView created = categoryService.createCategory(trimmed, slug, null, 0);
                cache.put(slug, created.id());
                ids.add(created.id());
            }
        }
        return ids;
    }

    private List<CreateProduct.Variant> toCommandVariants(List<ImportVariantItem> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        return items.stream()
                .map(v -> new CreateProduct.Variant(
                        v.sku().trim(),
                        v.name().trim(),
                        v.attributes() == null ? Map.of() : v.attributes(),
                        v.priceAdjustment() == null ? BigDecimal.ZERO : v.priceAdjustment()))
                .toList();
    }

    private List<CreateProduct.PriceTier> toCommandPriceTiers(List<ImportPriceTierItem> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        return items.stream()
                .map(t -> new CreateProduct.PriceTier(
                        t.tierCode().trim(),
                        t.label().trim(),
                        t.minQuantity() == null ? 1 : t.minQuantity(),
                        t.unitPrice(),
                        t.discountPercent()))
                .toList();
    }

    private void applyInitialStock(ProductView productView, ImportProductItem item,
            List<RowIssue> warnings, Integer row) {
        StockService stockService = stockServiceProvider.getIfAvailable();
        if (stockService == null) {
            return;
        }
        if (item.variants() != null && !item.variants().isEmpty()) {
            Map<String, UUID> variantIdsBySku = new HashMap<>();
            for (ProductView.VariantView v : productView.variants()) {
                variantIdsBySku.put(v.sku().toLowerCase(Locale.ROOT), v.id());
            }
            for (ImportVariantItem v : item.variants()) {
                if (v.initialStock() != null && v.initialStock() > 0) {
                    UUID variantId = variantIdsBySku.get(v.sku().trim().toLowerCase(Locale.ROOT));
                    if (variantId != null) {
                        stockService.adjustStock(productView.id(), variantId, v.initialStock(), "Bulk import initial stock");
                    }
                }
            }
        } else if (item.initialStock() != null && item.initialStock() > 0) {
            stockService.adjustStock(productView.id(), null, item.initialStock(), "Bulk import initial stock");
        }
    }

    private int associateImages(ProductView productView, ImportProductItem item,
            List<RowIssue> warnings, Integer row) {
        MediaOperations mediaOps = mediaOperationsProvider.getIfAvailable();
        if (mediaOps == null || item.imageAssetIds() == null || item.imageAssetIds().isEmpty()) {
            return 0;
        }
        int cap = properties.getMaxImagesPerProduct();
        List<UUID> capped = item.imageAssetIds().size() > cap
                ? item.imageAssetIds().subList(0, cap)
                : item.imageAssetIds();

        MediaOperations.AssociationOutcome outcome = mediaOps.associateProductImages(productView.id(), capped);
        if (outcome.rejected() > 0) {
            warnings.add(new RowIssue(row, productView.sku(), "PARTIAL_IMAGE_ASSOCIATION",
                    outcome.rejected() + " imagen(es) no pudieron asociarse al producto '" + productView.sku() + "'"));
        }
        return outcome.associated();
    }

    private static String slugify(String raw) {
        String normalized = java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-");
        int start = 0;
        int end = normalized.length();
        while (start < end && normalized.charAt(start) == '-') {
            start++;
        }
        while (end > start && normalized.charAt(end - 1) == '-') {
            end--;
        }
        String trimmed = normalized.substring(start, end);
        return trimmed.isEmpty() ? raw.toLowerCase(Locale.ROOT) : trimmed;
    }

    private QuotaSnapshot currentQuotaSnapshot(String tenantId) {
        TenantLimits limits = limitsQuery.getLimits(tenantId);
        long usedProducts = productService.countProducts();
        long usedAssets = 0L;
        long usedStorage = 0L;
        MediaOperations mediaOps = mediaOperationsProvider.getIfAvailable();
        if (mediaOps != null) {
            MediaOperations.TenantQuota q = mediaOps.quotaFor(tenantId);
            usedAssets = q.usedAssets() + q.reservedAssets();
            usedStorage = q.usedStorageBytes() + q.reservedBytes();
        }
        return new QuotaSnapshot(
                limits.planId(),
                QuotaBucket.of(usedProducts, limits.maxProducts()),
                QuotaBucket.of(usedAssets, limits.maxAssets()),
                QuotaBucket.of(usedStorage, limits.maxStorageBytes()));
    }

    private ImportGuideResponse buildGuide(QuotaSnapshot quota) {
        List<ColumnSpec> required = List.of(
                new ColumnSpec("sku", true, "string", null,
                        "Código único del producto en tu tienda. Si ya existe, se omite sin detener la importación.",
                        "ECM-BLZ-001"),
                new ColumnSpec("name", true, "string", null,
                        "Nombre visible del producto en la tienda.",
                        "Blazer Marfil Estructurado"),
                new ColumnSpec("basePrice", true, "number (>= 0)", null,
                        "Precio base unitario en la moneda de la tienda (sin símbolos ni separadores de miles).",
                        "240000"));

        List<ColumnSpec> optional = List.of(
                new ColumnSpec("description", false, "string", null,
                        "Descripción detallada del producto.",
                        "Sastrería en lino italiano con forro interior."),
                new ColumnSpec("compareAtPrice", false, "number (>= basePrice)", "basePrice",
                        "Precio anterior tachado para mostrar descuento. Debe ser mayor o igual a basePrice.",
                        "290000"),
                new ColumnSpec("categories", false, "string (; separado)", null,
                        "Categorías separadas por punto y coma. Se auto-crean si no existen.",
                        "Sastrería; Destacados"),
                new ColumnSpec("variantSku", false, "string", "sku",
                        "SKU único de cada variante (repite filas con el mismo 'sku' de producto para múltiples variantes).",
                        "ECM-BLZ-001-M"),
                new ColumnSpec("variantName", false, "string", "variantSku",
                        "Nombre visible de la variante. Obligatorio cuando se define variantSku.",
                        "Talla M · Marfil"),
                new ColumnSpec("attributes", false, "clave=valor (; separado)", "variantSku",
                        "Atributos libres compatibles con cualquier industria (ropa, ferretería, PVC, etc.).",
                        "talla=M; color=Marfil  |  espesor=15mm; medida=2.40x1.22m"),
                new ColumnSpec("priceAdjustment", false, "number", "variantSku",
                        "Diferencia de precio sobre basePrice para la variante (default 0).",
                        "15000"),
                new ColumnSpec("stock", false, "integer (>= 0)", "variantSku (si tiene variantes) o sku (producto simple)",
                        "Inventario inicial de la variante o del producto base.",
                        "20"),
                new ColumnSpec("featured", false, "boolean", null,
                        "true para destacar el producto en portada (default false).",
                        "true"),
                new ColumnSpec("featuredOrder", false, "integer", "featured=true",
                        "Orden de aparición en la sección de productos destacados.",
                        "1"),
                new ColumnSpec("priceTiers", false, "codigo|etiqueta|minCant|descuento% (; separado)", "basePrice",
                        "Escalas de precio mayorista opcionales (requiere tierCode, label, minQuantity >= 1 y unitPrice o discountPercent).",
                        "WHOLESALE_6|Mayor 6+|6|25%"),
                new ColumnSpec("images", false, "string (; separado)", "carpeta images/ dentro del ZIP",
                        "Nombres de archivos dentro de images/ del ZIP (máximo 8 por producto; las adicionales se ignoran con advertencia).",
                        "blazer-1.jpg; blazer-2.jpg"));

        List<TemplateExample> templates = List.of(
                new TemplateExample(
                        "apparel",
                        "Plantilla Ropa y Moda",
                        "Ejemplo con prendas, tallas, colores, precios mayoristas y múltiples imágenes por prenda.",
                        properties.getApparelTemplateUrl(),
                        "talla=M; color=Marfil"),
                new TemplateExample(
                        "hardware_pvc",
                        "Plantilla Ferretería, Herramientas y Placas PVC / UPVC",
                        "Ejemplo con placas PVC, tubería UPVC y herramientas eléctricas con medidas, espesores y voltajes.",
                        properties.getHardwareTemplateUrl(),
                        "espesor=15mm; medida=2.40x1.22m; color=Blanco"));

        return new ImportGuideResponse(
                quota,
                properties.getMaxZipSizeBytes(),
                properties.getMaxProductsPerBatch(),
                properties.getMaxImagesPerProduct(),
                properties.getMaxImageInputBytes(),
                properties.getMinImageEdgePixels(),
                List.of("image/jpeg", "image/png", "image/webp"),
                "catalogo.zip -> catalogo.xlsx (o catalogo.csv) + carpeta images/ con los archivos referenciados en la columna 'images'",
                List.of(
                        "Solo se crean productos nuevos: si un SKU ya existe en la tienda, se omite con advertencia y continúa el lote.",
                        "Las categorías no existentes se crean automáticamente a partir de su nombre.",
                        "Cada producto admite máximo " + properties.getMaxImagesPerProduct()
                                + " imágenes; si trae más, se toman las primeras " + properties.getMaxImagesPerProduct()
                                + " y se reporta advertencia.",
                        "Envía los productos en bloques de máximo " + properties.getMaxProductsPerBatch()
                                + " productos a POST /api/catalog/import/batch para respetar estrictamente los cupos de tu plan.",
                        "Antes de subir imágenes a R2, llama a POST /api/catalog/import/validate para validar plan, SKUs y formato sin gastar cuota."),
                required,
                optional,
                templates);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
