package utils;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Networking helpers: local address discovery and input validation. */
public final class NetworkUtils {

    /** One IPv4 address of this computer. */
    public record LocalAddress(String ip, String interfaceName, boolean privateLan) {
        @Override
        public String toString() {
            return ip + "   (" + interfaceName + ")";
        }
    }

    private NetworkUtils() {
    }

    /**
     * Lists the IPv4 addresses of all active, non-loopback interfaces. Private LAN
     * addresses (192.168.x.x, 10.x.x.x, 172.16-31.x.x) come first. The loopback
     * address is appended last for same-computer testing.
     */
    public static List<LocalAddress> getLocalIPv4Addresses() {
        List<LocalAddress> result = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                try {
                    if (!ni.isUp() || ni.isLoopback()) {
                        continue;
                    }
                } catch (SocketException e) {
                    continue;
                }
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLinkLocalAddress()) {
                        result.add(new LocalAddress(a.getHostAddress(), ni.getDisplayName(), a.isSiteLocalAddress()));
                    }
                }
            }
        } catch (SocketException e) {
            // fall through: only loopback will be listed
        }
        result.sort(Comparator.comparing((LocalAddress a) -> !a.privateLan()));
        result.add(new LocalAddress("127.0.0.1", "this computer only", false));
        return result;
    }

    /** Returns an error message, or {@code null} if the host is a plausible IPv4 address or host name. */
    public static String validateHost(String host) {
        if (host == null || host.isBlank()) {
            return "Enter the server's IP address.";
        }
        String h = host.trim();
        if (h.matches("[0-9.]+")) {
            String bad = "'" + h + "' is not a valid IPv4 address (expected four numbers such as 192.168.1.10).";
            String[] parts = h.split("\\.", -1);
            if (parts.length != 4) {
                return bad;
            }
            for (String p : parts) {
                if (p.isEmpty() || p.length() > 3 || Integer.parseInt(p) > 255) {
                    return bad;
                }
            }
            return null;
        }
        if (!h.matches("[A-Za-z0-9]([A-Za-z0-9.-]{0,251}[A-Za-z0-9])?")) {
            return "'" + h + "' is not a valid IP address or host name.";
        }
        return null;
    }

    /** Parses a TCP port (1-65535). */
    public static int parsePort(String text) {
        try {
            int port = Integer.parseInt(text == null ? "" : text.trim());
            if (port >= 1 && port <= 65535) {
                return port;
            }
        } catch (NumberFormatException ignored) {
            // handled below
        }
        throw new IllegalArgumentException("Port must be a number between 1 and 65535.");
    }
}
