package com.rafaga.backend.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.infrastructure.alerts.OperationalAlertDispatcher;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestCorrelationFilterAlertTest {

    @Test
    void notifiesDispatcherOn5xxWithNormalizedPathAndSkipsHealthAnd4xx() throws Exception {
        OperationalAlertDispatcher dispatcher = mock(OperationalAlertDispatcher.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<OperationalAlertDispatcher> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(dispatcher);
        RequestCorrelationFilter filter = new RequestCorrelationFilter(provider);

        MockHttpServletRequest req503 = new MockHttpServletRequest(
                "POST", "/api/orders/550e8400-e29b-41d4-a716-446655440000/items/42");
        MockHttpServletResponse res503 = new MockHttpServletResponse();
        FilterChain chain503 = (req, res) -> ((MockHttpServletResponse) res).setStatus(503);
        filter.doFilter(req503, res503, chain503);

        verify(dispatcher).notifyIncident(
                eq("HTTP_5XX:POST:/api/orders/{id}/items/{id}"),
                eq(OperationalAlertDispatcher.Severity.CRITICAL),
                eq("HTTP 503 on POST /api/orders/{id}/items/{id}"),
                any(),
                any());

        MockHttpServletRequest reqHealth = new MockHttpServletRequest("GET", "/actuator/health/readiness");
        MockHttpServletResponse resHealth = new MockHttpServletResponse();
        filter.doFilter(reqHealth, resHealth, (req, res) -> ((MockHttpServletResponse) res).setStatus(503));

        MockHttpServletRequest req404 = new MockHttpServletRequest("GET", "/api/products/123");
        MockHttpServletResponse res404 = new MockHttpServletResponse();
        filter.doFilter(req404, res404, (req, res) -> ((MockHttpServletResponse) res).setStatus(404));

        verify(dispatcher, never()).notifyIncident(eq("HTTP_5XX:GET:/actuator/health/readiness"), any(), any(), any(), any());
        verify(dispatcher, never()).notifyIncident(eq("HTTP_5XX:GET:/api/products/{id}"), any(), any(), any(), any());
    }

    @Test
    void notifiesDispatcherOnUncaughtExceptionAndRethrows() {
        OperationalAlertDispatcher dispatcher = mock(OperationalAlertDispatcher.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<OperationalAlertDispatcher> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(dispatcher);
        RequestCorrelationFilter filter = new RequestCorrelationFilter(provider);

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/products");
        MockHttpServletResponse res = new MockHttpServletResponse();

        assertThatThrownBy(() -> filter.doFilter(req, res, (r, s) -> {
            throw new IllegalStateException("unexpected");
        })).isInstanceOf(IllegalStateException.class);

        verify(dispatcher).notifyIncident(
                eq("HTTP_5XX:GET:/api/products"),
                eq(OperationalAlertDispatcher.Severity.CRITICAL),
                eq("HTTP 500 on GET /api/products"),
                any(),
                any());
        assertThat(res.getHeader(RequestCorrelationFilter.HEADER)).isNotBlank();
    }
}
