package in.devansh.heimdall.gateway.proxy;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import in.devansh.heimdall.gateway.exception.GatewayException;

/**
 * Re-checks, before each connection, that a target does not resolve to a loopback, private,
 * link-local (cloud metadata) or reserved address. API Management validates targets when a
 * route is saved, but DNS answers can change afterwards.
 *
 * The decision per host is cached briefly. The HTTP client resolves the name again when it
 * connects, so a DNS answer that changes within that window is not caught here.
 *
 * Keep the address rules in step with TargetUrlValidator in api-management-service.
 */
@Component
public class TargetAddressPolicy {

    /** Resolves a host name to its addresses. Replaceable in tests. */
    public interface HostResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private static final class Decision {
        private final boolean allowed;
        private final Instant expiresAt;

        private Decision(boolean allowed, Instant expiresAt) {
            this.allowed = allowed;
            this.expiresAt = expiresAt;
        }
    }

    private final Set<String> allowedHostPorts;
    private final HostResolver hostResolver;
    private final Clock clock;
    private final ProxyProperties properties;
    private final Map<String, Decision> cache = new ConcurrentHashMap<String, Decision>();

    @Autowired
    public TargetAddressPolicy(ProxyProperties properties) {
        this(properties, InetAddress::getAllByName, Clock.systemUTC());
    }

    TargetAddressPolicy(ProxyProperties properties, HostResolver hostResolver, Clock clock) {
        this.properties = properties;
        this.allowedHostPorts = parseAllowedHosts(properties.getAllowedHosts());
        this.hostResolver = hostResolver;
        this.clock = clock;
    }

    public void check(URI target) {
        String host = target.getHost() == null ? "" : stripBrackets(target.getHost().toLowerCase(Locale.ENGLISH));
        int port = target.getPort() != -1 ? target.getPort() :
                ("https".equalsIgnoreCase(target.getScheme()) ? 443 : 80);

        if(host.isEmpty()) {
            throw blocked();
        }
        if(allowedHostPorts.contains(host + ":" + port)) {
            return;
        }

        Instant now = clock.instant();
        Decision decision = cache.get(host);

        if(decision == null || !now.isBefore(decision.expiresAt)) {
            decision = new Decision(isAllowed(host), now.plus(properties.getAddressCheckCacheTtl()));
            cache.put(host, decision);
        }

        if(!decision.allowed) {
            throw blocked();
        }
    }

    private boolean isAllowed(String host) {
        InetAddress[] addresses;
        try {
            addresses = hostResolver.resolve(host);
        }
        catch(UnknownHostException exception) {
            return false;
        }

        if(addresses == null || addresses.length == 0) {
            return false;
        }
        for(InetAddress address : addresses) {
            if(isBlocked(address)) {
                return false;
            }
        }
        return true;
    }

    static boolean isBlocked(InetAddress address) {
        if(address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress() ||
                address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return true;
        }

        byte[] bytes = address.getAddress();

        if(address instanceof Inet4Address) {
            return isBlockedIpv4(bytes);
        }

        if(address instanceof Inet6Address) {
            // fc00::/7 unique local addresses
            if((bytes[0] & 0xfe) == 0xfc) {
                return true;
            }
            // 64:ff9b::/96 NAT64 and ::/96 IPv4-compatible addresses embed an IPv4 address
            if(isPrefix(bytes, new byte[] {0, 0x64, (byte) 0xff, (byte) 0x9b, 0, 0, 0, 0, 0, 0, 0, 0}) ||
                    isPrefix(bytes, new byte[12])) {
                return isBlockedIpv4(new byte[] {bytes[12], bytes[13], bytes[14], bytes[15]});
            }
        }
        return false;
    }

    private static boolean isBlockedIpv4(byte[] bytes) {
        int first = bytes[0] & 0xff;
        int second = bytes[1] & 0xff;
        int third = bytes[2] & 0xff;

        return first == 0 ||                                   // 0.0.0.0/8 "this network"
                first == 10 ||                                 // 10.0.0.0/8
                first == 127 ||                                // loopback
                (first == 100 && (second & 0xc0) == 64) ||     // 100.64.0.0/10 carrier-grade NAT
                (first == 169 && second == 254) ||             // link-local, cloud metadata
                (first == 172 && (second & 0xf0) == 16) ||     // 172.16.0.0/12
                (first == 192 && second == 168) ||             // 192.168.0.0/16
                (first == 192 && second == 0 && third == 0) || // 192.0.0.0/24 IETF protocol assignments
                (first == 198 && (second == 18 || second == 19)) || // 198.18.0.0/15 benchmarking
                first >= 224;                                  // multicast, reserved and broadcast
    }

    private static boolean isPrefix(byte[] bytes, byte[] prefix) {
        for(int i = 0; i < prefix.length; i++) {
            if(bytes[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static Set<String> parseAllowedHosts(String allowedHosts) {
        if(allowedHosts == null || allowedHosts.trim().isEmpty()) {
            return Collections.emptySet();
        }

        Set<String> result = new HashSet<String>();

        for(String entry : allowedHosts.split(",")) {
            String value = entry.trim().toLowerCase(Locale.ENGLISH);
            int separator = value.lastIndexOf(':');

            if(value.isEmpty()) {
                continue;
            }
            if(separator <= 0 || separator == value.length() - 1) {
                throw new IllegalStateException("gateway.proxy.allowed-hosts entries must be host:port, got: " + entry);
            }

            result.add(stripBrackets(value.substring(0, separator)) + value.substring(separator));
        }
        return Collections.unmodifiableSet(result);
    }

    private static String stripBrackets(String host) {
        if(host.startsWith("[") && host.endsWith("]")) {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }

    private static GatewayException blocked() {
        return new GatewayException(HttpStatus.BAD_GATEWAY,
                "The route's target address is not allowed", "TARGET_BLOCKED");
    }
}
