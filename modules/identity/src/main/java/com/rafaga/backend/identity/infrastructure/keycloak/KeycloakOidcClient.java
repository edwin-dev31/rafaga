package com.rafaga.backend.identity.infrastructure.keycloak;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.rafaga.backend.identity.application.exception.IdentityProviderUnavailableException;
import com.rafaga.backend.identity.application.exception.InvalidCredentialsException;
import com.rafaga.backend.identity.application.port.AuthenticationTokens;
import com.rafaga.backend.identity.application.port.IdentityProfile;
import com.rafaga.backend.identity.application.port.TokenValidationResult;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

final class KeycloakOidcClient {
    private static final Logger log = LoggerFactory.getLogger(KeycloakOidcClient.class);

    private final KeycloakEndpointResolver endpoints;
    private final ObjectProvider<JwtDecoder> jwtDecoderProvider;
    private final RestClient restClient;

    KeycloakOidcClient(
            KeycloakEndpointResolver endpoints,
            ObjectProvider<JwtDecoder> jwtDecoderProvider,
            RestClient restClient) {
        this.endpoints = endpoints;
        this.jwtDecoderProvider = jwtDecoderProvider;
        this.restClient = restClient;
    }

    AuthenticationTokens login(String username, String password) {
        try {
            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("grant_type", "password");
            form.add("client_id", endpoints.clientId());
            form.add("client_secret", endpoints.clientSecret());
            form.add("username", username);
            form.add("password", password);
            form.add("scope", "openid");
            return requestTokens(form);
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.BadRequest exception) {
            throw new InvalidCredentialsException();
        } catch (ResourceAccessException | HttpServerErrorException exception) {
            throw new IdentityProviderUnavailableException("Authentication service is temporarily unavailable", exception);
        } catch (HttpClientErrorException exception) {
            throw new IllegalStateException("Keycloak returned an error: " + exception.getStatusCode(), exception);
        } catch (RuntimeException exception) {
            if (exception.getMessage() != null && exception.getMessage().contains("must be configured")) {
                throw exception;
            }
            throw new IdentityProviderUnavailableException("Authentication service is temporarily unavailable", exception);
        }
    }

    AuthenticationTokens refresh(String refreshToken) {
        try {
            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("grant_type", "refresh_token");
            form.add("client_id", endpoints.clientId());
            form.add("client_secret", endpoints.clientSecret());
            form.add("refresh_token", refreshToken);
            return requestTokens(form);
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.BadRequest exception) {
            throw new InvalidCredentialsException();
        } catch (ResourceAccessException | HttpServerErrorException exception) {
            throw new IdentityProviderUnavailableException("Authentication service is temporarily unavailable", exception);
        } catch (HttpClientErrorException exception) {
            throw new IllegalStateException("Keycloak returned an error: " + exception.getStatusCode(), exception);
        }
    }

    void logout(String refreshToken) {
        try {
            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("client_id", endpoints.clientId());
            form.add("client_secret", endpoints.clientSecret());
            form.add("refresh_token", refreshToken);
            restClient.post()
                    .uri(endpoints.logoutUri())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.BadRequest exception) {
            throw new InvalidCredentialsException();
        } catch (ResourceAccessException | HttpServerErrorException exception) {
            throw new IdentityProviderUnavailableException("Authentication service is temporarily unavailable", exception);
        } catch (HttpClientErrorException exception) {
            throw new IllegalStateException("Keycloak returned an error: " + exception.getStatusCode(), exception);
        }
    }

    TokenValidationResult validateToken(String token) {
        JwtDecoder decoder = jwtDecoderProvider.getIfAvailable();
        if (decoder == null) {
            return TokenValidationResult.invalid();
        }
        try {
            Jwt jwt = decoder.decode(token);
            return new TokenValidationResult(true, jwt.getSubject(), jwt.getExpiresAt());
        } catch (JwtException exception) {
            return TokenValidationResult.invalid();
        }
    }

    IdentityProfile getUserInfo(String accessToken) {
        JwtDecoder decoder = jwtDecoderProvider.getIfAvailable();
        if (decoder == null) {
            throw new IllegalStateException("JwtDecoder is not configured; cannot decode access token");
        }
        Jwt jwt = decoder.decode(accessToken);
        return new IdentityProfile(
                jwt.getSubject(),
                jwt.getClaimAsString("preferred_username"),
                jwt.getClaimAsString("email"),
                jwt.getClaimAsString("tenant_id"));
    }

    String requestAdminAccessToken(String eventName) {
        return requestAdminAccessToken(eventName, null);
    }

    String requestAdminAccessToken(String eventName, String safeTenantId) {
        try {
            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("grant_type", "client_credentials");
            form.add("client_id", endpoints.adminClientId());
            form.add("client_secret", endpoints.adminClientSecret());
            return requestTokens(form).accessToken();
        } catch (ResourceAccessException | HttpServerErrorException exception) {
            if (safeTenantId != null) {
                log.warn("event={} outcome=IDP_UNAVAILABLE tenantId={} reason=admin_token_fetch_failed",
                        eventName, safeTenantId);
            } else {
                log.warn("event={} outcome=IDP_UNAVAILABLE reason=admin_token_fetch_failed", eventName);
            }
            throw new IdentityProviderUnavailableException("Identity provider is temporarily unavailable", exception);
        }
    }

    private AuthenticationTokens requestTokens(MultiValueMap<String, String> form) {
        TokenResponse response = restClient.post()
                .uri(endpoints.tokenUri())
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(TokenResponse.class);
        return Objects.requireNonNull(response, "Keycloak returned an empty token response").toTokens();
    }

    private record TokenResponse(
            @JsonProperty("access_token") String accessToken,
            @JsonProperty("refresh_token") String refreshToken,
            @JsonProperty("token_type") String tokenType,
            @JsonProperty("expires_in") long expiresIn) {
        private AuthenticationTokens toTokens() {
            return new AuthenticationTokens(accessToken, refreshToken, tokenType, expiresIn);
        }
    }
}
