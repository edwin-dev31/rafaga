package com.rafaga.backend.common.application;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.regex.Pattern;

/**
 * Immutable IPv4/IPv6 CIDR range matcher using strict literal parsing without DNS lookups.
 */
public final class CidrRange {
    private static final Pattern IPV4_LITERAL = Pattern.compile(
            "^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$");
    private static final Pattern IPV6_LITERAL = Pattern.compile(
            "^[0-9a-fA-F:.]*:[0-9a-fA-F:.]*:[0-9a-fA-F:.]*$");

    private final byte[] networkBytes;
    private final int prefixLength;

    private CidrRange(byte[] networkBytes, int prefixLength) {
        this.networkBytes = networkBytes;
        this.prefixLength = prefixLength;
    }

    public static CidrRange parse(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Trusted proxy CIDR must not be blank");
        }
        String[] parts = value.trim().split("/", -1);
        if (parts.length != 2) {
            throw new IllegalStateException("Trusted proxy CIDR must use address/prefix notation");
        }
        InetAddress network = parseIpLiteral(parts[0]);
        if (network == null) {
            throw new IllegalStateException("Trusted proxy CIDR address is invalid");
        }
        int prefixLength = parsePrefixLength(parts[1], network.getAddress().length * Byte.SIZE);
        return new CidrRange(network.getAddress(), prefixLength);
    }

    public static boolean isValid(String value) {
        try {
            parse(value);
            return true;
        } catch (IllegalStateException exception) {
            return false;
        }
    }

    public static InetAddress parseIpLiteral(String raw) {
        if (raw == null) {
            return null;
        }
        String candidate = stripBrackets(raw.trim());
        if (candidate == null || (!IPV4_LITERAL.matcher(candidate).matches()
                && !IPV6_LITERAL.matcher(candidate).matches())) {
            return null;
        }
        try {
            return InetAddress.getByName(candidate);
        } catch (UnknownHostException exception) {
            return null;
        }
    }

    public boolean contains(InetAddress candidate) {
        byte[] actual = candidate.getAddress();
        if (networkBytes.length != actual.length) {
            return false;
        }
        int completeBytes = prefixLength / Byte.SIZE;
        int remainingBits = prefixLength % Byte.SIZE;
        for (int index = 0; index < completeBytes; index++) {
            if (networkBytes[index] != actual[index]) {
                return false;
            }
        }
        if (remainingBits == 0) {
            return true;
        }
        int mask = 0xFF << (Byte.SIZE - remainingBits);
        return (networkBytes[completeBytes] & mask) == (actual[completeBytes] & mask);
    }

    public int prefixLength() {
        return prefixLength;
    }

    private static int parsePrefixLength(String rawPrefix, int addressBits) {
        try {
            int parsed = Integer.parseInt(rawPrefix.trim());
            if (parsed < 0 || parsed > addressBits) {
                throw new IllegalStateException("Trusted proxy CIDR has an invalid prefix length");
            }
            return parsed;
        } catch (NumberFormatException exception) {
            throw new IllegalStateException("Trusted proxy CIDR has an invalid prefix length", exception);
        }
    }

    private static String stripBrackets(String candidate) {
        if (candidate.isEmpty()) {
            return null;
        }
        if (!candidate.startsWith("[")) {
            return candidate;
        }
        int closingBracket = candidate.indexOf(']');
        return closingBracket > 1 ? candidate.substring(1, closingBracket) : null;
    }
}
