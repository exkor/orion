package com.exkor.orion.api;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetAddress;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ApiSecurityTest {
    @Test
    void tailscaleRangeOnly() throws Exception {
        assertTrue(BindAddress.isTailscale(InetAddress.getByName("100.64.0.1")));
        assertTrue(BindAddress.isTailscale(InetAddress.getByName("100.101.5.9")));
        assertTrue(BindAddress.isTailscale(InetAddress.getByName("100.127.255.254")));
        assertFalse(BindAddress.isTailscale(InetAddress.getByName("100.128.0.1")));
        assertFalse(BindAddress.isTailscale(InetAddress.getByName("100.63.0.1")));
        assertFalse(BindAddress.isTailscale(InetAddress.getByName("192.168.1.10")));
        assertFalse(BindAddress.isTailscale(InetAddress.getByName("::1")));
    }

    @Test
    void tokenIsCreatedOnceAndChecked(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("orion").resolve("token.txt");
        ApiToken first = ApiToken.loadOrCreate(file);
        ApiToken again = ApiToken.loadOrCreate(file);
        assertEquals(first.value(), again.value());
        assertTrue(first.value().length() >= 40);
        assertTrue(first.matches("Bearer " + first.value()));
        assertFalse(first.matches(first.value()));
        assertFalse(first.matches("Bearer " + first.value() + "x"));
        assertFalse(first.matches("Bearer "));
        assertFalse(first.matches(null));
    }
}
