package com.rafaga.backend.cart.infrastructure.web.storefront;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.cart.application.service.CartService;
import com.rafaga.backend.cart.application.service.CartView;
import com.rafaga.backend.cart.application.service.storefront.GuestSessionService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

class StorefrontCartCookieSecurityTest {

    @Test
    void enforcesSecureCookieByDefaultAndAllowsExplicitLocalOverride() {
        CartService cartService = mock(CartService.class);
        GuestSessionService guestSessionService = mock(GuestSessionService.class);
        CartView cartView = mock(CartView.class);

        when(guestSessionService.createSession()).thenReturn("guest-tok-123");
        when(cartService.getOrCreateGuestCart("guest-tok-123")).thenReturn(cartView);

        StorefrontCartController prodController = new StorefrontCartController(cartService, guestSessionService);
        MockHttpServletResponse prodRes = new MockHttpServletResponse();
        prodController.getOrCreate(null, prodRes);
        String prodCookie = prodRes.getHeader("Set-Cookie");
        assertThat(prodCookie).contains("HttpOnly").contains("Secure").contains("SameSite=Lax");

        StorefrontCartController devController = new StorefrontCartController(cartService, guestSessionService, false);
        MockHttpServletResponse devRes = new MockHttpServletResponse();
        devController.getOrCreate(null, devRes);
        String devCookie = devRes.getHeader("Set-Cookie");
        assertThat(devCookie).contains("HttpOnly").contains("SameSite=Lax").doesNotContain("Secure");
    }
}
