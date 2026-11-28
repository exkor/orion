package com.exkor.orion.api;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.util.Collections;

/** Where the Control API listens: never on a public address unless configured explicitly. */
public final class BindAddress {
    private BindAddress() {}

    /** "auto" = this machine's Tailscale IPv4 address, or null if Tailscale is not up yet. */
    public static InetAddress resolve(String configured) throws UnknownHostException {
        if (configured == null || configured.isBlank() || configured.equalsIgnoreCase("auto")) {
            return tailscale();
        }
        return InetAddress.getByName(configured);
    }

    public static InetAddress loopback() {
        return InetAddress.getLoopbackAddress();
    }

    static InetAddress tailscale() {
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp()) {
                    continue;
                }
                for (InetAddress address : Collections.list(nif.getInetAddresses())) {
                    if (isTailscale(address)) {
                        return address;
                    }
                }
            }
        } catch (SocketException ignored) {
        }
        return null;
    }

    /** Tailscale gives IPv4 addresses in the CGNAT range 100.64.0.0/10. */
    static boolean isTailscale(InetAddress address) {
        if (!(address instanceof Inet4Address)) {
            return false;
        }
        byte[] b = address.getAddress();
        return (b[0] & 0xFF) == 100 && (b[1] & 0xC0) == 64;
    }
}
