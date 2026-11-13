package in.devansh.heimdall.gateway.proxy;

import lombok.Getter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** Limits and timeouts for forwarding requests to targets (gateway.proxy.*). */
@Getter
@ConfigurationProperties(prefix = "gateway.proxy")
public class ProxyProperties {

    /** Time allowed to open a TCP/TLS connection to a target. */
    private final Duration connectTimeout;

    /** Upper bound on a route's responseTimeoutMs, whatever the tenant configured. */
    private final Duration maxResponseTimeout;

    /** Largest request body the gateway accepts (413 above this). */
    private final long maxRequestBytes;

    /** Largest target response body the gateway relays (502 above this). */
    private final long maxResponseBytes;

    /** How long a target host's address check is cached. */
    private final Duration addressCheckCacheTtl;

    /** host:port pairs that may resolve to private or loopback addresses (development only). */
    private final String allowedHosts;

    public ProxyProperties(Duration connectTimeout, Duration maxResponseTimeout, long maxRequestBytes,
                           long maxResponseBytes, Duration addressCheckCacheTtl, String allowedHosts) {
        if(connectTimeout == null || connectTimeout.isNegative() || connectTimeout.isZero() ||
                maxResponseTimeout == null || maxResponseTimeout.isNegative() || maxResponseTimeout.isZero() ||
                addressCheckCacheTtl == null || addressCheckCacheTtl.isNegative()) {
            throw new IllegalStateException("gateway.proxy timeouts must be positive durations");
        }
        if(maxRequestBytes <= 0 || maxResponseBytes <= 0 ||
                maxRequestBytes > Integer.MAX_VALUE || maxResponseBytes > Integer.MAX_VALUE) {
            throw new IllegalStateException("gateway.proxy body limits must be between 1 byte and 2 GB");
        }

        this.connectTimeout = connectTimeout;
        this.maxResponseTimeout = maxResponseTimeout;
        this.maxRequestBytes = maxRequestBytes;
        this.maxResponseBytes = maxResponseBytes;
        this.addressCheckCacheTtl = addressCheckCacheTtl;
        this.allowedHosts = allowedHosts == null ? "" : allowedHosts;
    }
}
