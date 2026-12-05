package com.rafaga.backend.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class RateLimitClientIdentityTest {

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void authenticatedSubjectReturnsNullWhenUnauthenticatedOrAnonymous() {
        assertThat(RateLimitClientIdentity.authenticatedSubject()).isNull();

        UsernamePasswordAuthenticationToken unauth = new UsernamePasswordAuthenticationToken("alice", "pw");
        SecurityContextHolder.getContext().setAuthentication(unauth);
        assertThat(RateLimitClientIdentity.authenticatedSubject()).isNull();

        AnonymousAuthenticationToken anon = new AnonymousAuthenticationToken(
                "key", "anon", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS")));
        SecurityContextHolder.getContext().setAuthentication(anon);
        assertThat(RateLimitClientIdentity.authenticatedSubject()).isNull();

        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                "alice", "pw", List.of(new SimpleGrantedAuthority("ROLE_USER")));
        SecurityContextHolder.getContext().setAuthentication(auth);
        assertThat(RateLimitClientIdentity.authenticatedSubject()).isEqualTo("alice");
    }
}
