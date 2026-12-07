package com.rafaga.backend.tenant.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.tenant.application.RequiresFeature;
import com.rafaga.backend.tenant.application.exception.FeatureDisabledException;
import com.rafaga.backend.tenant.application.service.FeatureFlagService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

class FeatureFlagInterceptorTest {

    @Test
    void allowsNonHandlerMethodAndEnabledFeaturesAndBlocksDisabledFeatures() throws Exception {
        FeatureFlagService featureFlags = mock(FeatureFlagService.class);
        FeatureFlagInterceptor interceptor = new FeatureFlagInterceptor(featureFlags);
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThat(interceptor.preHandle(request, response, new Object())).isTrue();

        MethodAnnotatedController methodController = new MethodAnnotatedController();
        HandlerMethod enabledMethod = new HandlerMethod(methodController,
                MethodAnnotatedController.class.getDeclaredMethod("protectedAction"));
        when(featureFlags.isFeatureEnabled("analytics")).thenReturn(true);
        assertThat(interceptor.preHandle(request, response, enabledMethod)).isTrue();

        when(featureFlags.isFeatureEnabled("analytics")).thenReturn(false);
        assertThatThrownBy(() -> interceptor.preHandle(request, response, enabledMethod))
                .isInstanceOf(FeatureDisabledException.class);

        ClassAnnotatedController classController = new ClassAnnotatedController();
        HandlerMethod classLevelMethod = new HandlerMethod(classController,
                ClassAnnotatedController.class.getDeclaredMethod("action"));
        when(featureFlags.isFeatureEnabled("orders")).thenReturn(true);
        assertThat(interceptor.preHandle(request, response, classLevelMethod)).isTrue();
    }

    private static final class MethodAnnotatedController {
        @RequiresFeature("analytics")
        void protectedAction() {
        }
    }

    @RequiresFeature("orders")
    private static final class ClassAnnotatedController {
        void action() {
        }
    }
}
