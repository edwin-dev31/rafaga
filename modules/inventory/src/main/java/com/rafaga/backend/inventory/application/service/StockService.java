package com.rafaga.backend.inventory.application.service;

import com.rafaga.backend.catalog.application.service.ProductService;
import com.rafaga.backend.catalog.application.service.ProductView;
import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.common.domain.event.StockReservationExpiredEvent;
import com.rafaga.backend.inventory.application.exception.StockNotFoundException;
import com.rafaga.backend.inventory.application.port.StockStore;
import com.rafaga.backend.inventory.domain.event.StockAdjustedEvent;
import com.rafaga.backend.inventory.domain.event.StockLowEvent;
import com.rafaga.backend.inventory.domain.event.StockReleasedEvent;
import com.rafaga.backend.inventory.domain.event.StockReservedEvent;
import com.rafaga.backend.inventory.domain.model.InventoryMovement;
import com.rafaga.backend.inventory.domain.model.MovementType;
import com.rafaga.backend.inventory.domain.model.StockLevel;
import com.rafaga.backend.inventory.domain.model.StockReservation;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StockService {
    static final String AVAILABILITY_KEY_P0 =
            "T(com.rafaga.backend.common.application.tenant.TenantContext).getCurrentTenantId() + ':' + #p0";
    static final String AVAILABILITY_KEY_RESULT =
            "T(com.rafaga.backend.common.application.tenant.TenantContext).getCurrentTenantId() + ':' + #result.productId()";

    private final StockStore store;
    private final ProductService products;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    @Autowired
    public StockService(StockStore store, ProductService products, ApplicationEventPublisher events) {
        this(store, products, events, Clock.systemUTC());
    }

    StockService(StockStore store, ProductService products, ApplicationEventPublisher events, Clock clock) {
        this.store = store;
        this.products = products;
        this.events = events;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public StockLevelView getStockLevel(UUID productId, UUID variantId) {
        String tenantId = TenantContext.getCurrentTenantId();
        return StockLevelView.from(store.findLevel(tenantId, productId, variantId)
                .orElseThrow(() -> new StockNotFoundException("Stock level not found")));
    }

    @Transactional
    public StockLevelView updateThresholds(UUID productId, UUID variantId, int reorderLevel, int reorderQuantity) {
        String tenantId = TenantContext.getCurrentTenantId();
        StockLevel level = store.lockLevel(tenantId, productId, variantId)
                .orElseThrow(() -> new StockNotFoundException("Stock level not found"));
        level.updateThresholds(reorderLevel, reorderQuantity, clock.instant());
        return StockLevelView.from(store.saveLevel(level));
    }

    @Transactional(readOnly = true)
    public List<ProductStockSummaryView> getStockSummary(List<UUID> productIds) {
        if (productIds == null || productIds.isEmpty()) {
            return List.of();
        }
        String tenantId = TenantContext.getCurrentTenantId();
        List<StockLevel> levels = store.findLevelsForProducts(tenantId, productIds);
        Map<UUID, List<StockLevel>> grouped = new LinkedHashMap<>();
        for (UUID productId : productIds) {
            grouped.computeIfAbsent(productId, ignored -> new ArrayList<>());
        }
        for (StockLevel level : levels) {
            grouped.computeIfAbsent(level.getProductId(), ignored -> new ArrayList<>()).add(level);
        }
        return grouped.entrySet().stream()
                .map(entry -> toSummary(entry.getKey(), entry.getValue()))
                .toList();
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = "product-availability", key = AVAILABILITY_KEY_P0, sync = true)
    public ProductStockSummaryView getProductStockSummary(UUID productId) {
        return getStockSummary(List.of(productId)).getFirst();
    }

    private ProductStockSummaryView toSummary(UUID productId, List<StockLevel> levels) {
        int baseAvailable = 0;
        int variantsAvailable = 0;
        List<ProductStockSummaryView.VariantStockView> variantViews = new ArrayList<>();
        for (StockLevel level : levels) {
            if (level.getVariantId() == null) {
                baseAvailable = level.getAvailableQuantity();
            } else {
                int avail = level.getAvailableQuantity();
                variantsAvailable += avail;
                variantViews.add(new ProductStockSummaryView.VariantStockView(
                        level.getVariantId(),
                        level.getTotalQuantity(),
                        level.getReservedQuantity(),
                        avail,
                        avail > 0));
            }
        }
        boolean hasVariants = !variantViews.isEmpty();
        int totalSellable = hasVariants ? variantsAvailable : baseAvailable;
        return new ProductStockSummaryView(
                productId,
                baseAvailable,
                variantsAvailable,
                totalSellable,
                hasVariants,
                totalSellable > 0,
                new ArrayList<>(variantViews));
    }

    @Transactional
    @CacheEvict(cacheNames = "product-availability", key = AVAILABILITY_KEY_P0)
    public void initializeProduct(UUID productId) {
        String tenantId = TenantContext.getCurrentTenantId();
        ProductView product = products.getProductByIdUncached(productId);
        initializeLevel(tenantId, productId, null);
        for (ProductView.VariantView variant : product.variants()) {
            initializeLevel(tenantId, productId, variant.id());
        }
    }

    @Transactional
    @CacheEvict(cacheNames = "product-availability", key = AVAILABILITY_KEY_P0)
    public StockLevelView adjustStock(UUID productId, UUID variantId, int delta, String notes) {
        validateProductVariant(productId, variantId);
        String tenantId = TenantContext.getCurrentTenantId();
        StockLevel level = store.lockLevel(tenantId, productId, variantId)
                .orElseGet(() -> new StockLevel(tenantId, productId, variantId, clock.instant()));
        int previous = level.getTotalQuantity();
        level.adjust(delta, clock.instant());
        store.saveLevel(level);
        movement(level, MovementType.ADJUSTMENT, Math.abs(delta), previous, null, notes);
        events.publishEvent(new StockAdjustedEvent(productId, variantId, tenantId,
                previous, level.getTotalQuantity(), MovementType.ADJUSTMENT));
        publishLow(level);
        return StockLevelView.from(level);
    }

    @Transactional
    @CacheEvict(cacheNames = "product-availability", key = AVAILABILITY_KEY_P0)
    public ReservationView reserveStock(UUID productId, UUID variantId, int quantity,
            String referenceId, Instant expiresAt) {
        validateProductVariant(productId, variantId);
        if (quantity <= 0) throw new IllegalArgumentException("Reservation quantity must be positive");
        if (referenceId == null || referenceId.isBlank() || referenceId.length() > 100) {
            throw new IllegalArgumentException("Invalid reservation reference");
        }
        String tenantId = TenantContext.getCurrentTenantId();
        StockLevel level = lockedLevel(tenantId, productId, variantId);
        for (StockReservation existing : store.findByReference(tenantId, referenceId)) {
            if (existing.getProductId().equals(productId)
                    && Objects.equals(existing.getVariantId(), variantId)) {
                if (existing.getQuantity() != quantity) {
                    throw new IllegalArgumentException("Reference already reserved with another quantity");
                }
                return ReservationView.from(existing);
            }
        }
        int previous = level.getTotalQuantity();
        level.reserve(quantity, clock.instant());
        store.saveLevel(level);
        StockReservation reservation = store.saveReservation(new StockReservation(
                tenantId, productId, variantId, quantity, referenceId, clock.instant(), expiresAt));
        movement(level, MovementType.RESERVATION, quantity, previous, referenceId, null);
        events.publishEvent(new StockReservedEvent(reservation.getId(), productId, variantId,
                tenantId, quantity));
        publishLow(level);
        return ReservationView.from(reservation);
    }

    @Transactional
    @CacheEvict(cacheNames = "product-availability", key = AVAILABILITY_KEY_RESULT, condition = "#result != null")
    public ReservationView releaseReservation(UUID reservationId) {
        return release(reservationId, false);
    }

    @Transactional
    @CacheEvict(cacheNames = "product-availability", key = AVAILABILITY_KEY_RESULT, condition = "#result != null")
    public ReservationView expireReservation(UUID reservationId) {
        String tenantId = TenantContext.getCurrentTenantId();
        StockReservation reservation = store.lockReservation(tenantId, reservationId)
                .orElseThrow(() -> new StockNotFoundException("Reservation not found"));
        // A second scheduler can observe a stale candidate list after a lock
        // expiry, concurrent order confirmation, or process recovery. The row
        // lock and terminal/non-expiring state make the retry a no-op rather
        // than releasing stock twice or expiring a confirmed order's reservation.
        if (reservation.getStatus() != com.rafaga.backend.inventory.domain.model.ReservationStatus.ACTIVE
                || reservation.getExpiresAt() == null
                || reservation.getExpiresAt().isAfter(clock.instant())) {
            return ReservationView.from(reservation);
        }
        return release(reservationId, true);
    }

    @Transactional
    public ReservationView clearReservationExpiration(UUID reservationId) {
        String tenantId = TenantContext.getCurrentTenantId();
        StockReservation reservation = activeReservation(tenantId, reservationId);
        reservation.clearExpiration();
        store.saveReservation(reservation);
        return ReservationView.from(reservation);
    }

    @Transactional
    @CacheEvict(cacheNames = "product-availability", key = AVAILABILITY_KEY_RESULT, condition = "#result != null")
    public ReservationView confirmReservation(UUID reservationId) {
        String tenantId = TenantContext.getCurrentTenantId();
        StockReservation reservation = activeReservation(tenantId, reservationId);
        StockLevel level = lockedLevel(tenantId, reservation.getProductId(), reservation.getVariantId());
        int previous = level.getTotalQuantity();
        level.confirm(reservation.getQuantity(), clock.instant());
        reservation.confirm();
        store.saveLevel(level);
        store.saveReservation(reservation);
        movement(level, MovementType.SALE, reservation.getQuantity(), previous,
                reservation.getReferenceId(), null);
        events.publishEvent(new StockAdjustedEvent(reservation.getProductId(),
                reservation.getVariantId(), tenantId, previous, level.getTotalQuantity(), MovementType.SALE));
        publishLow(level);
        return ReservationView.from(reservation);
    }

    @Transactional(readOnly = true)
    public List<MovementView> getMovements(UUID productId, UUID variantId) {
        String tenantId = TenantContext.getCurrentTenantId();
        return store.findMovements(tenantId, productId, variantId).stream()
                .map(MovementView::from).toList();
    }

    @Transactional(readOnly = true)
    public List<ReservationView> getActiveReservations(String referenceId) {
        String tenantId = TenantContext.getCurrentTenantId();
        return store.findActiveByReference(tenantId, referenceId).stream()
                .map(ReservationView::from).toList();
    }

    @Transactional(readOnly = true)
    public List<ReservationView> getExpiredReservations(Instant now) {
        String tenantId = TenantContext.getCurrentTenantId();
        return store.findExpired(tenantId, now).stream().map(ReservationView::from).toList();
    }

    private ReservationView release(UUID reservationId, boolean expired) {
        String tenantId = TenantContext.getCurrentTenantId();
        StockReservation reservation = activeReservation(tenantId, reservationId);
        if (expired && (reservation.getExpiresAt() == null
                || reservation.getExpiresAt().isAfter(clock.instant()))) {
            throw new IllegalStateException("Reservation has not expired");
        }
        StockLevel level = lockedLevel(tenantId, reservation.getProductId(), reservation.getVariantId());
        int previous = level.getTotalQuantity();
        level.release(reservation.getQuantity(), clock.instant());
        if (expired) reservation.expire(); else reservation.release();
        store.saveLevel(level);
        store.saveReservation(reservation);
        movement(level, MovementType.RELEASE, reservation.getQuantity(), previous,
                reservation.getReferenceId(), null);
        events.publishEvent(new StockReleasedEvent(reservationId, reservation.getProductId(),
                reservation.getVariantId(), tenantId, reservation.getQuantity()));
        if (expired) {
            events.publishEvent(new StockReservationExpiredEvent(
                    reservationId, tenantId, reservation.getReferenceId()));
        }
        return ReservationView.from(reservation);
    }

    private StockReservation activeReservation(String tenantId, UUID reservationId) {
        StockReservation reservation = store.lockReservation(tenantId, reservationId)
                .orElseThrow(() -> new StockNotFoundException("Reservation not found"));
        if (reservation.getStatus() != com.rafaga.backend.inventory.domain.model.ReservationStatus.ACTIVE) {
            throw new IllegalStateException("Reservation is not active");
        }
        return reservation;
    }

    private StockLevel lockedLevel(String tenantId, UUID productId, UUID variantId) {
        return store.lockLevel(tenantId, productId, variantId)
                .orElseThrow(() -> new StockNotFoundException("Stock level not found"));
    }

    private void initializeLevel(String tenantId, UUID productId, UUID variantId) {
        if (store.findLevel(tenantId, productId, variantId).isEmpty()) {
            store.saveLevel(new StockLevel(tenantId, productId, variantId, clock.instant()));
        }
    }

    private void validateProductVariant(UUID productId, UUID variantId) {
        ProductView product = products.getProductById(productId);
        if (variantId != null && product.variants().stream().noneMatch(v -> variantId.equals(v.id()))) {
            throw new StockNotFoundException("Product variant not found");
        }
    }

    private void movement(StockLevel level, MovementType type, int quantity,
            int previous, String referenceId, String notes) {
        store.saveMovement(new InventoryMovement(level.getTenantId(), level.getProductId(),
                level.getVariantId(), type, quantity, previous, level.getTotalQuantity(),
                referenceId, notes, clock.instant()));
    }

    private void publishLow(StockLevel level) {
        if (level.getAvailableQuantity() <= level.getReorderLevel()) {
            events.publishEvent(new StockLowEvent(level.getProductId(), level.getVariantId(),
                    level.getTenantId(), level.getAvailableQuantity(), level.getReorderLevel()));
        }
    }
}
