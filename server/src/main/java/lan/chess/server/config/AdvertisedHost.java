package lan.chess.server.config;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

/**
 * Si {@code advertised host} está vacío y el enlace es comodín, se anuncia una dirección de sitio.
 */
public final class AdvertisedHost {
    private AdvertisedHost() {
    }

    public static String resolve(String advertised, String bindHost) throws SocketException {
        return select(advertised, bindHost, siteLocalCandidates());
    }

    public static String select(String advertised, String bindHost, List<InetAddress> siteLocal) {
        if (advertised != null && !advertised.isBlank()) {
            return advertised.trim();
        }
        if (bindHost != null && !bindHost.isBlank() && !isWildcard(bindHost.trim())) {
            return bindHost.trim();
        }
        InetAddress ipv4 = null;
        InetAddress other = null;
        for (InetAddress address : siteLocal) {
            if (address instanceof Inet4Address && ipv4 == null) {
                ipv4 = address;
            } else if (other == null && !(address instanceof Inet4Address)) {
                other = address;
            }
        }
        if (ipv4 != null) {
            return ipv4.getHostAddress();
        }
        if (other != null) {
            return other.getHostAddress();
        }
        return "127.0.0.1";
    }

    public static List<InetAddress> siteLocalCandidates() throws SocketException {
        List<InetAddress> found = new ArrayList<>();
        Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
        if (interfaces == null) {
            return found;
        }
        while (interfaces.hasMoreElements()) {
            NetworkInterface networkInterface = interfaces.nextElement();
            if (!networkInterface.isUp() || networkInterface.isLoopback()) {
                continue;
            }
            Enumeration<InetAddress> addresses = networkInterface.getInetAddresses();
            while (addresses.hasMoreElements()) {
                InetAddress address = addresses.nextElement();
                if (address.isLoopbackAddress() || address.isAnyLocalAddress() || address.isLinkLocalAddress()) {
                    continue;
                }
                if (address.isSiteLocalAddress()) {
                    found.add(address);
                }
            }
        }
        return found;
    }

    private static boolean isWildcard(String host) {
        return "0.0.0.0".equals(host) || "::".equals(host) || "::0".equals(host);
    }
}
