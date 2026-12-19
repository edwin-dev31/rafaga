package com.rafaga.backend.common.application;

import java.util.List;
import org.springframework.data.domain.Page;

/**
 * Stable paginated API response contract independent of Spring Data's PageImpl serialization.
 */
public record PageResponse<T>(
        List<T> content,
        long totalElements,
        int totalPages,
        int number,
        int size,
        boolean first,
        boolean last) {

    public static <T> PageResponse<T> from(Page<T> page) {
        return new PageResponse<>(
                page.getContent(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.getNumber(),
                page.getSize(),
                page.isFirst(),
                page.isLast());
    }

    public static <T> PageResponse<T> slice(List<T> all, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);
        List<T> safeAll = all == null ? List.of() : all;
        int total = safeAll.size();
        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / safeSize);
        long offset = (long) safePage * safeSize;
        int from = offset >= total ? total : (int) offset;
        int to = Math.min(from + safeSize, total);
        boolean first = safePage == 0;
        boolean last = totalPages == 0 || safePage >= totalPages - 1;
        return new PageResponse<>(
                List.copyOf(safeAll.subList(from, to)),
                total,
                totalPages,
                safePage,
                safeSize,
                first,
                last);
    }
}
