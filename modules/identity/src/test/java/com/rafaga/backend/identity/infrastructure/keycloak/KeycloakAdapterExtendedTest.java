package com.rafaga.backend.identity.infrastructure.keycloak;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withNoContent;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.rafaga.backend.identity.application.exception.IdentityProviderUnavailableException;
import com.rafaga.backend.identity.application.exception.IdentityResourceNotFoundException;
import com.rafaga.backend.identity.application.exception.UserAlreadyExistsException;
import com.rafaga.backend.identity.application.port.IdentityUserSummary;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class KeycloakAdapterExtendedTest {
    private static final String TOKEN_URL = "http://kc.local/realms/rafaga/protocol/openid-connect/token";
    private static final String USERS_URL = "http://kc.local/admin/realms/rafaga/users";
    private static final String TOKEN_JSON = "{\"access_token\":\"adm-tok\",\"token_type\":\"Bearer\",\"expires_in\":300}";

    private MockRestServiceServer server;
    private KeycloakAdapter adapter;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        KeycloakProperties props = new KeycloakProperties();
        props.setIssuerUri("http://kc.local/realms/rafaga");
        props.setClientId("rafaga-backend");
        props.setClientSecret("secret");
        props.setAdminClientId("rafaga-admin");
        props.setAdminClientSecret("adm-secret");

        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        adapter = new KeycloakAdapter(props, mock(ObjectProvider.class), builder.build());
    }

    @Test
    void findUserByEmailReturnsMatchingUserOrEmpty() {
        assertThat(adapter.findUserByEmail(" ")).isEmpty();

        server.expect(requestTo(TOKEN_URL)).andRespond(withSuccess(TOKEN_JSON, MediaType.APPLICATION_JSON));
        server.expect(requestTo(USERS_URL + "?email=ana%40rafaga.app&exact=true"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(
                        "[{\"id\":\"kc-1\",\"username\":\"ana\",\"firstName\":\"Ana\",\"lastName\":\"Perez\",\"email\":\"ana@rafaga.app\",\"enabled\":true}]",
                        MediaType.APPLICATION_JSON));

        Optional<IdentityUserSummary> found = adapter.findUserByEmail("ana@rafaga.app");
        assertThat(found).isPresent();
        assertThat(found.get().keycloakId()).isEqualTo("kc-1");
        assertThat(found.get().enabled()).isTrue();
        server.verify();
    }

    @Test
    void revokeUserSessionsPostsLogoutAndHandlesErrors() {
        server.expect(requestTo(TOKEN_URL)).andRespond(withSuccess(TOKEN_JSON, MediaType.APPLICATION_JSON));
        server.expect(requestTo(USERS_URL + "/kc-1/logout"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withNoContent());

        adapter.revokeUserSessions("kc-1");
        server.verify();

        server.reset();
        server.expect(requestTo(TOKEN_URL)).andRespond(withSuccess(TOKEN_JSON, MediaType.APPLICATION_JSON));
        server.expect(requestTo(USERS_URL + "/missing/logout")).andRespond(withResourceNotFound());
        assertThatThrownBy(() -> adapter.revokeUserSessions("missing"))
                .isInstanceOf(IdentityResourceNotFoundException.class);
    }

    @Test
    void updateUserProfilePutsPayloadAndMapsConflictAndUnavailable() {
        server.expect(requestTo(TOKEN_URL)).andRespond(withSuccess(TOKEN_JSON, MediaType.APPLICATION_JSON));
        server.expect(requestTo(USERS_URL + "/kc-1"))
                .andExpect(method(HttpMethod.PUT))
                .andRespond(withNoContent());
        adapter.updateUserProfile("kc-1", "Ana", "Perez", "ana@rafaga.app");
        server.verify();

        server.reset();
        server.expect(requestTo(TOKEN_URL)).andRespond(withSuccess(TOKEN_JSON, MediaType.APPLICATION_JSON));
        server.expect(requestTo(USERS_URL + "/kc-1")).andRespond(withStatus(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> adapter.updateUserProfile("kc-1", "Ana", "Perez", "dup@rafaga.app"))
                .isInstanceOf(UserAlreadyExistsException.class);

        server.reset();
        server.expect(requestTo(TOKEN_URL)).andRespond(withServerError());
        assertThatThrownBy(() -> adapter.updateUserProfile("kc-1", "Ana", "Perez", "ana@rafaga.app"))
                .isInstanceOf(IdentityProviderUnavailableException.class);
    }
}
