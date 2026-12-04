package com.rafaga.backend.orders.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rafaga.backend.orders.application.port.OrderSearchFilter;
import com.rafaga.backend.orders.application.service.OrderService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class OrderSearchQueryTest {

    @Test
    void passesQueryParamToOrderSearchFilter() throws Exception {
        OrderService service = mock(OrderService.class);
        when(service.getOrders(any(OrderSearchFilter.class), any()))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new OrderController(service))
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .build();

        mvc.perform(get("/api/orders").param("q", "SKU-99"))
                .andExpect(status().isOk());

        ArgumentCaptor<OrderSearchFilter> captor = ArgumentCaptor.forClass(OrderSearchFilter.class);
        verify(service).getOrders(captor.capture(), any());
        assertThat(captor.getValue().query()).isEqualTo("SKU-99");
        assertThat(captor.getValue().isEmpty()).isFalse();
        assertThat(OrderSearchFilter.empty().isEmpty()).isTrue();
    }
}
