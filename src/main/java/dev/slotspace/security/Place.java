package dev.slotspace.security;

import jakarta.servlet.http.HttpServletRequest;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.HexFormat;

/** Where a request comes from, for counting. */
public final class Place {

    private Place() {
    }

    public static String of(HttpServletRequest request) {
        return of(request.getRemoteAddr());
    }

    /** The address asked for, decoded as the server routes it, so no spelling of it slips past a limit. */
    public static String path(HttpServletRequest request) {
        return request.getServletPath() + (request.getPathInfo() == null ? "" : request.getPathInfo());
    }

    /** One home or office holds a whole IPv6 /64, so its addresses count as one place. */
    static String of(String address) {
        if (address == null || address.indexOf(':') < 0) {
            return String.valueOf(address);
        }
        try {
            return InetAddress.getByName(address) instanceof Inet6Address six
                    ? HexFormat.of().formatHex(six.getAddress(), 0, 8) + "/64" : address;
        } catch (UnknownHostException e) {
            return address;
        }
    }
}
