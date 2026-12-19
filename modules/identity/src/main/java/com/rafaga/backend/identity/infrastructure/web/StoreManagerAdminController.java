package com.rafaga.backend.identity.infrastructure.web;

import com.rafaga.backend.common.application.PageResponse;
import com.rafaga.backend.identity.application.service.StoreManagerSummary;
import com.rafaga.backend.identity.application.service.UserService;
import com.rafaga.backend.identity.domain.model.UserStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** SUPER_ADMIN endpoint for listing STORE_MANAGER accounts across all stores. */
@RestController
@RequestMapping("/api/admin/store-managers")
public class StoreManagerAdminController {
    private final UserService userService;

    public StoreManagerAdminController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping
    public PageResponse<StoreManagerResponse> list(
            @RequestParam(name = "q", required = false) String query,
            @RequestParam(name = "status", required = false) UserStatus status,
            @PageableDefault(size = 20) Pageable pageable) {
        return PageResponse.from(
                userService.listStoreManagers(query, status, pageable).map(StoreManagerResponse::from));
    }

    public record StoreManagerResponse(
            String id,
            String username,
            String email,
            UserStatus status,
            String tenantId,
            String tenantName) {
        static StoreManagerResponse from(StoreManagerSummary summary) {
            return new StoreManagerResponse(
                    summary.id(),
                    summary.username(),
                    summary.email(),
                    summary.status(),
                    summary.tenantId(),
                    summary.tenantName());
        }
    }
}
