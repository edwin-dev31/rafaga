package com.rafaga.backend.cart.infrastructure.web.storefront;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rafaga.backend.cart.application.service.CartService;
import com.rafaga.backend.cart.application.service.CartView;
import com.rafaga.backend.cart.application.service.storefront.GuestSessionService;
import com.rafaga.backend.cart.domain.model.CartStatus;
import com.rafaga.backend.cart.domain.model.OwnerType;
import com.rafaga.backend.cart.infrastructure.web.CartExceptionHandler;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class StorefrontCartControllerTest {
    private CartService cartService;
    private GuestSessionService guestSessionService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        cartService = mock(CartService.class);
        guestSessionService = mock(GuestSessionService.class);
        StorefrontCartController controller = new StorefrontCartController(cartService, guestSessionService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new CartExceptionHandler())
                .build();
    }

    @Test
    void returns400InsteadOf500WhenSendingEmptyJsonToUpsertItem() throws Exception {
        mockMvc.perform(put("/api/storefront/carts/current/items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.productId").exists())
                .andExpect(jsonPath("$.fields.quantity").exists());

        verifyNoInteractions(cartService);
    }

    @Test
    void returns400WhenQuantityExceeds99() throws Exception {
        String payload = "{\"productId\":\"" + UUID.randomUUID() + "\",\"quantity\":100}";

        mockMvc.perform(put("/api/storefront/carts/current/items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.quantity").exists());

        verifyNoInteractions(cartService);
    }

    @Test
    void returns400WhenRequestBodyIsMalformedJson() throws Exception {
        mockMvc.perform(put("/api/storefront/carts/current/items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));

        verifyNoInteractions(cartService);
    }

    @Test
    void acceptsValidRequestAtUpperLimitOf99() throws Exception {
        UUID productId = UUID.randomUUID();
        when(guestSessionService.createSession()).thenReturn("sess-123");
        when(cartService.guestUpsertItem(anyString(), any(), any(), anyInt()))
                .thenReturn(new CartView(
                        UUID.randomUUID(),
                        "tenant-a",
                        OwnerType.GUEST,
                        null,
                        CartStatus.ACTIVE,
                        BigDecimal.ZERO,
                        List.of(),
                        Instant.now(),
                        Instant.now(),
                        null,
                        null,
                        null));

        String payload = "{\"productId\":\"" + productId + "\",\"quantity\":99}";
        mockMvc.perform(put("/api/storefront/carts/current/items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk());
    }
}
