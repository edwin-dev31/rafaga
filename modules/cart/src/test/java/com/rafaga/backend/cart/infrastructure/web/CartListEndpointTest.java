package com.rafaga.backend.cart.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rafaga.backend.cart.application.port.CartCustomerAccess;
import com.rafaga.backend.cart.application.port.CartStore;
import com.rafaga.backend.cart.application.service.CartService;
import com.rafaga.backend.cart.application.service.CartSummaryView;
import com.rafaga.backend.cart.application.service.storefront.GuestSessionService;
import com.rafaga.backend.cart.domain.model.Cart;
import com.rafaga.backend.cart.domain.model.CartStatus;
import com.rafaga.backend.cart.domain.model.OwnerType;
import com.rafaga.backend.catalog.application.service.ProductService;
import com.rafaga.backend.common.application.tenant.TenantContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class CartListEndpointTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    @SuppressWarnings("unchecked")
    void listsCartsForCurrentTenantWithSummaryFields() throws Exception {
        TenantContext.setCurrentTenantId("tenant-1");
        CartStore store = mock(CartStore.class);
        Instant now = Instant.parse("2026-12-04T12:00:00Z");
        UUID customerId = UUID.randomUUID();
        Cart cart = new Cart("tenant-1", customerId, now);
        cart.upsertItem(UUID.randomUUID(), null, 2, new BigDecimal("15000"), now);

        when(store.findAll(eq("tenant-1"), eq(CartStatus.ACTIVE), eq(OwnerType.CUSTOMER), eq(customerId), any()))
                .thenReturn(new PageImpl<>(List.of(cart), PageRequest.of(0, 20), 1));

        ObjectProvider emptyOrderLookup = mock(ObjectProvider.class);
        ObjectProvider emptyGuestResolver = mock(ObjectProvider.class);
        CartService service = new CartService(
                store, mock(CartCustomerAccess.class), mock(ProductService.class),
                mock(ApplicationEventPublisher.class), mock(GuestSessionService.class),
                emptyOrderLookup, emptyGuestResolver);

        Page<CartSummaryView> page = service.listCarts(CartStatus.ACTIVE, OwnerType.CUSTOMER, customerId, PageRequest.of(0, 20));
        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getContent().get(0).itemCount()).isEqualTo(2);
        assertThat(page.getContent().get(0).total()).isEqualByComparingTo("30000");

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new CartController(service))
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .build();

        mvc.perform(get("/api/carts/list")
                        .param("status", "ACTIVE")
                        .param("ownerType", "CUSTOMER")
                        .param("customerId", customerId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].itemCount").value(2))
                .andExpect(jsonPath("$.content[0].status").value("ACTIVE"));
    }
}
