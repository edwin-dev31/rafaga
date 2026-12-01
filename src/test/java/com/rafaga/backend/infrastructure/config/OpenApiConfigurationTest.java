package com.rafaga.backend.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springdoc.core.customizers.OpenApiCustomizer;

class OpenApiConfigurationTest {

    @Test
    void rafagaOpenApiConfiguresInfoAndBearerJwtScheme() {
        OpenApiConfiguration config = new OpenApiConfiguration();
        OpenAPI api = config.rafagaOpenApi();

        assertThat(api.getInfo().getTitle()).isEqualTo("Rafaga API");
        assertThat(api.getInfo().getVersion()).isEqualTo("v1");
        SecurityScheme scheme = api.getComponents().getSecuritySchemes().get("bearer-jwt");
        assertThat(scheme).isNotNull();
        assertThat(scheme.getType()).isEqualTo(SecurityScheme.Type.HTTP);
        assertThat(scheme.getScheme()).isEqualTo("bearer");
        assertThat(scheme.getBearerFormat()).isEqualTo("JWT");
        assertThat(api.getSecurity()).hasSize(1);
    }

    @Test
    void publicEndpointSecurityCustomizerClearsStorefrontAndLoginSecurity() {
        OpenApiConfiguration config = new OpenApiConfiguration();
        OpenApiCustomizer customizer = config.publicEndpointSecurityCustomizer();

        // Handles null paths gracefully
        OpenAPI emptyApi = new OpenAPI();
        customizer.customise(emptyApi);
        assertThat(emptyApi.getPaths()).isNull();

        // Clears security on /api/storefront/** and POST /api/public/auth/login, leaves admin intact
        Operation storefrontGet = new Operation().security(List.of(new SecurityRequirement().addList("bearer-jwt")));
        Operation loginPost = new Operation().security(List.of(new SecurityRequirement().addList("bearer-jwt")));
        Operation adminGet = new Operation().security(List.of(new SecurityRequirement().addList("bearer-jwt")));

        Paths paths = new Paths();
        paths.addPathItem("/api/storefront/products", new PathItem().get(storefrontGet));
        paths.addPathItem("/api/public/auth/login", new PathItem().post(loginPost));
        paths.addPathItem("/api/admin/products", new PathItem().get(adminGet));

        OpenAPI api = new OpenAPI().paths(paths);
        customizer.customise(api);

        assertThat(storefrontGet.getSecurity()).isEmpty();
        assertThat(loginPost.getSecurity()).isEmpty();
        assertThat(adminGet.getSecurity()).hasSize(1);

        // Handles login path without POST operation
        Paths loginNoPost = new Paths();
        loginNoPost.addPathItem("/api/public/auth/login", new PathItem().get(new Operation()));
        customizer.customise(new OpenAPI().paths(loginNoPost));
    }
}
