package com.tricore.auth;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** In-package so it can reach the package-private {@link IpGuard#matches(String, String)}. */
class IpGuardTest {

    @Test
    void exactIpv4Match() {
        assertTrue(IpGuard.matches("192.168.1.5", "192.168.1.5"));
        assertFalse(IpGuard.matches("192.168.1.6", "192.168.1.5"));
    }

    @Test
    void ipv4Cidr() {
        assertTrue(IpGuard.matches("192.168.1.42", "192.168.1.0/24"));
        assertFalse(IpGuard.matches("192.168.2.42", "192.168.1.0/24"));
        assertTrue(IpGuard.matches("10.1.2.3", "10.0.0.0/8"));
        assertFalse(IpGuard.matches("11.1.2.3", "10.0.0.0/8"));
    }

    @Test
    void cidrEdges() {
        assertTrue(IpGuard.matches("8.8.8.8", "0.0.0.0/0"));    // /0 matches everything (IPv4)
        assertTrue(IpGuard.matches("1.2.3.4", "1.2.3.4/32"));    // /32 exact
        assertFalse(IpGuard.matches("1.2.3.5", "1.2.3.4/32"));
    }

    @Test
    void ipv6NormalisesCompressedVsExpanded() {
        // The connecting IP is Java's expanded form; the config entry is compressed — must still match.
        assertTrue(IpGuard.matches("2606:4700:0:0:0:0:0:1", "2606:4700::1"));
        assertTrue(IpGuard.matches("0:0:0:0:0:0:0:1", "::1"));
        assertTrue(IpGuard.matches("2001:db8:0:0:0:0:0:5", "2001:db8::/32"));
        assertFalse(IpGuard.matches("2001:dead:0:0:0:0:0:5", "2001:db8::/32"));
    }

    @Test
    void differentFamiliesDoNotMatch() {
        assertFalse(IpGuard.matches("192.168.1.1", "::1"));
        assertFalse(IpGuard.matches("::1", "192.168.1.0/24"));
    }
}
