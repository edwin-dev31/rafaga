package com.rafaga.backend.billing.infrastructure.web.request;

import java.util.List;

public record BillingPageResponse<T>(
        List<T> content,
        int page,
        int size,
        long totalElements,
        int totalPages) {

    public static <T> BillingPageResponse<T> of(List<T> allItems, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 100));
        int total = allItems.size();
        int fromIndex = Math.min(safePage * safeSize, total);
        int toIndex = Math.min(fromIndex + safeSize, total);
        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / safeSize);
        return new BillingPageResponse<>(
                allItems.subList(fromIndex, toIndex),
                safePage,
                safeSize,
                total,
                totalPages);
    }
}
