package in.devansh.heimdall.gateway.idempotency;

import lombok.Getter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** Settings for idempotent POST handling (gateway.idempotency.*). */
@Getter
@ConfigurationProperties(prefix = "gateway.idempotency")
public class IdempotencyProperties {

    /** How long a completed response is kept for replay. */
    private final Duration ttl;

    /**
     * How long a key stays claimed while its request is in flight. Must outlast the longest
     * request, so it is checked against gateway.proxy.max-response-timeout at startup.
     */
    private final Duration lockTtl;

    /** Largest response body stored for replay. */
    private final long maxResponseBytes;

    public IdempotencyProperties(Duration ttl, Duration lockTtl, long maxResponseBytes) {
        if(ttl == null || ttl.isNegative() || ttl.isZero() ||
                lockTtl == null || lockTtl.isNegative() || lockTtl.isZero()) {
            throw new IllegalStateException("gateway.idempotency durations must be positive");
        }
        if(maxResponseBytes <= 0 || maxResponseBytes > Integer.MAX_VALUE) {
            throw new IllegalStateException("gateway.idempotency.max-response-bytes must be between 1 byte and 2 GB");
        }
        this.ttl = ttl;
        this.lockTtl = lockTtl;
        this.maxResponseBytes = maxResponseBytes;
    }
}
