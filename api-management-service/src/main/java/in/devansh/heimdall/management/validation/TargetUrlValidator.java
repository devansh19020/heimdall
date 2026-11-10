package in.devansh.heimdall.management.validation;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import in.devansh.heimdall.management.exception.ApiException;

/**
 * Guards route targets against SSRF: a tenant must not be able to point the gateway at
 * loopback, private, link-local (including cloud metadata at 169.254.169.254) or other
 * reserved addresses, such as the platform's own MySQL, Redis, Kafka or management API.
 *
 * Specific host:port pairs can be allowed for local development through
 * gateway.targets.allowed-hosts. The gateway must repeat this check when it connects,
 * because DNS answers can change after a route is saved.
 */
@Component
public class TargetUrlValidator {

    /** Resolves a host name to its addresses. Replaceable in tests. */
    public interface HostResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private final Set<String> allowedHostPorts;
    private final HostResolver hostResolver;

    @Autowired
    public TargetUrlValidator(@Value("${gateway.targets.allowed-hosts:}") String allowedHosts) {
        this(allowedHosts, InetAddress::getAllByName);
    }

    TargetUrlValidator(String allowedHosts, HostResolver hostResolver) {
        this.allowedHostPorts = parseAllowedHosts(allowedHosts);
        this.hostResolver = hostResolver;
    }

    public void validate(String targetBaseUrl) {
        URI uri;
        try {
            uri = new URI(targetBaseUrl);
        }
        catch(URISyntaxException exception) {
            throw invalid("targetBaseUrl must be a valid HTTP or HTTPS URL");
        }

        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ENGLISH);

        if(!"http".equals(scheme) && !"https".equals(scheme)) {
            throw invalid("targetBaseUrl must be a valid HTTP or HTTPS URL");
        }
        if(uri.getHost() == null) {
            throw invalid("targetBaseUrl must include a host");
        }
        if(uri.getRawUserInfo() != null) {
            throw invalid("targetBaseUrl must not contain credentials");
        }
        if(uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw invalid("targetBaseUrl must not contain a query or fragment");
        }

        String host = stripBrackets(uri.getHost().toLowerCase(Locale.ENGLISH));
        int port = uri.getPort() != -1 ? uri.getPort() : ("https".equals(scheme) ? 443 : 80);

        if(allowedHostPorts.contains(host + ":" + port)) {
            return;
        }

        InetAddress[] addresses;
        try {
            addresses = hostResolver.resolve(host);
        }
        catch(UnknownHostException exception) {
            throw invalid("targetBaseUrl host could not be resolved");
        }

        if(addresses == null || addresses.length == 0) {
            throw invalid("targetBaseUrl host could not be resolved");
        }

        for(InetAddress address : addresses) {
            if(isBlocked(address)) {
                throw invalid("targetBaseUrl must not point to a private, loopback or reserved address");
            }
        }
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
                byte[] ipv4 = new byte[] {bytes[12], bytes[13], bytes[14], bytes[15]};
                return isBlockedIpv4(ipv4);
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
                throw new IllegalStateException("gateway.targets.allowed-hosts entries must be host:port, got: " + entry);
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

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
