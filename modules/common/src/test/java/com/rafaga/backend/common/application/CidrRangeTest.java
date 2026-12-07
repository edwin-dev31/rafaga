package com.rafaga.backend.common.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import org.junit.jupiter.api.Test;

class CidrRangeTest {

    @Test
    void matchesIpv4AndIpv6RangesIncludingNonByteAlignedPrefixes() {
        CidrRange ipv4ClassA = CidrRange.parse("10.0.0.0/8");
        assertThat(ipv4ClassA.prefixLength()).isEqualTo(8);
        assertThat(ipv4ClassA.contains(CidrRange.parseIpLiteral("10.42.1.5"))).isTrue();
        assertThat(ipv4ClassA.contains(CidrRange.parseIpLiteral("11.0.0.1"))).isFalse();

        CidrRange ipv4Cloudflare = CidrRange.parse("173.245.48.0/20");
        assertThat(ipv4Cloudflare.contains(CidrRange.parseIpLiteral("173.245.63.255"))).isTrue();
        assertThat(ipv4Cloudflare.contains(CidrRange.parseIpLiteral("173.245.64.1"))).isFalse();

        CidrRange ipv6Cloudflare = CidrRange.parse("2a06:98c0::/29");
        assertThat(ipv6Cloudflare.contains(CidrRange.parseIpLiteral("2a06:98c7::1"))).isTrue();
        assertThat(ipv6Cloudflare.contains(CidrRange.parseIpLiteral("2a06:98c8::1"))).isFalse();
        assertThat(ipv6Cloudflare.contains(CidrRange.parseIpLiteral("10.0.0.1"))).isFalse();
    }

    @Test
    void parsesValidIpLiteralsAndRejectsHostnamesOrMalformedValues() {
        InetAddress bracketedV6 = CidrRange.parseIpLiteral("[2001:db8::cafe]");
        assertThat(bracketedV6).isNotNull();
        assertThat(bracketedV6.getHostAddress()).isEqualTo("2001:db8:0:0:0:0:0:cafe");

        assertThat(CidrRange.parseIpLiteral(null)).isNull();
        assertThat(CidrRange.parseIpLiteral("   ")).isNull();
        assertThat(CidrRange.parseIpLiteral("[]")).isNull();
        assertThat(CidrRange.parseIpLiteral("[2001:db8::1")).isNull();
        assertThat(CidrRange.parseIpLiteral("example.com")).isNull();
        assertThat(CidrRange.parseIpLiteral("999.1.1.1")).isNull();
        assertThat(CidrRange.parseIpLiteral("2001::db8::1")).isNull();
    }

    @Test
    void validatesCidrSyntaxAndPrefixBounds() {
        assertThat(CidrRange.isValid("172.16.0.0/12")).isTrue();
        assertThat(CidrRange.isValid("2400:cb00::/32")).isTrue();
        assertThat(CidrRange.isValid(null)).isFalse();
        assertThat(CidrRange.isValid("   ")).isFalse();
        assertThat(CidrRange.isValid("10.0.0.1")).isFalse();
        assertThat(CidrRange.isValid("not-an-ip/24")).isFalse();
        assertThat(CidrRange.isValid("10.0.0.0/abc")).isFalse();
        assertThat(CidrRange.isValid("10.0.0.0/-1")).isFalse();
        assertThat(CidrRange.isValid("10.0.0.0/33")).isFalse();
        assertThat(CidrRange.isValid("2400:cb00::/129")).isFalse();

        assertThatThrownBy(() -> CidrRange.parse("10.0.0.0/33"))
                .isInstanceOf(IllegalStateException.class);
    }
}
