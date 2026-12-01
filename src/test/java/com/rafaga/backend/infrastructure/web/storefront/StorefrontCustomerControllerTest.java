package com.rafaga.backend.infrastructure.web.storefront;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.cart.application.service.CartService;
import com.rafaga.backend.cart.application.service.CartView;
import com.rafaga.backend.cart.application.service.storefront.GuestSessionService;
import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.identity.application.service.CustomerAccess;
import com.rafaga.backend.identity.application.service.IdentityAccessService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class StorefrontCustomerControllerTest {
    private CartService cartService;
    private GuestSessionService guestSessionService;
    private IdentityAccessService identityAccessService;
    private StorefrontCustomerController controller;

    @BeforeEach
    void setUp() {
        cartService = mock(CartService.class);
        guestSessionService = mock(GuestSessionService.class);
        identityAccessService = mock(IdentityAccessService.class);
        controller = new StorefrontCustomerController(cartService, guestSessionService, identityAccessService);
        TenantContext.setCurrentTenantId("acme");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    private void authenticateJwt(String subject, String tenantClaim) {
        Jwt.Builder builder = Jwt.withTokenValue("tok")
                .header("alg", "RS256")
                .subject(subject)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300));
        if (tenantClaim != null) {
            builder.claim("tenant_id", tenantClaim);
        }
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(builder.build(), List.of()));
    }

    @Test
    void getCurrentCartReturnsCustomerCartAndMergesGuestSessionWhenActive() {
        UUID customerId = UUID.randomUUID();
        authenticateJwt("kc-sub-1", "acme");
        when(identityAccessService.findCustomerAccess("acme", "kc-sub-1"))
                .thenReturn(Optional.of(new CustomerAccess(customerId)));

        CartView customerCart = mock(CartView.class);
        when(cartService.getOrCreateCart(customerId)).thenReturn(customerCart);

        MockHttpServletResponse resp1 = new MockHttpServletResponse();
        ResponseEntity<CartView> result1 = controller.getCurrentCart(null, resp1);
        assertThat(result1.getBody()).isSameAs(customerCart);
        assertThat(resp1.getHeader("Set-Cookie")).isNull();

        when(guestSessionService.touchSession("guest-expired")).thenReturn(false);
        MockHttpServletResponse resp2 = new MockHttpServletResponse();
        assertThat(controller.getCurrentCart("guest-expired", resp2).getBody()).isSameAs(customerCart);

        CartView mergedCart = mock(CartView.class);
        when(guestSessionService.touchSession("guest-active")).thenReturn(true);
        when(cartService.mergeGuestIntoCustomer("guest-active", customerId)).thenReturn(mergedCart);
        MockHttpServletResponse resp3 = new MockHttpServletResponse();
        ResponseEntity<CartView> result3 = controller.getCurrentCart("guest-active", resp3);
        assertThat(result3.getBody()).isSameAs(mergedCart);
        assertThat(resp3.getHeader("Set-Cookie")).contains("rafaga_guest_session=;").contains("Max-Age=0");
        verify(cartService).mergeGuestIntoCustomer("guest-active", customerId);
    }

    @Test
    void validateCustomerSucceedsForValidCustomerAndRejectsInvalidAuthOrTenant() {
        UUID customerId = UUID.randomUUID();
        authenticateJwt("kc-sub-1", "acme");
        when(identityAccessService.findCustomerAccess("acme", "kc-sub-1"))
                .thenReturn(Optional.of(new CustomerAccess(customerId)));
        assertThat(controller.validateCustomer().getStatusCode().value()).isEqualTo(200);

        // Missing authentication
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> controller.validateCustomer()).isInstanceOf(AccessDeniedException.class);

        // Non-JWT principal
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("user", "pass", List.of()));
        assertThatThrownBy(() -> controller.validateCustomer()).isInstanceOf(AccessDeniedException.class);

        // Missing tenant claim
        authenticateJwt("kc-sub-1", null);
        assertThatThrownBy(() -> controller.validateCustomer()).isInstanceOf(AccessDeniedException.class);

        // Mismatched tenant claim
        authenticateJwt("kc-sub-1", "other-tenant");
        assertThatThrownBy(() -> controller.validateCustomer()).isInstanceOf(AccessDeniedException.class);

        // Unregistered customer
        authenticateJwt("kc-unknown", "acme");
        when(identityAccessService.findCustomerAccess("acme", "kc-unknown")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> controller.validateCustomer()).isInstanceOf(AccessDeniedException.class);
    }
}
