package com.rafaga.backend.common.domain.event;

import java.util.UUID;

/** Published when a stock reservation expires and its reserved units are released. */
public record StockReservationExpiredEvent(UUID reservationId, String tenantId, String referenceId) { }
