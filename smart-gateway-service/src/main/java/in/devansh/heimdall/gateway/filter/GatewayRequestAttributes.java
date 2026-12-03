package in.devansh.heimdall.gateway.filter;

/** Request attributes shared between the gateway's filters and GatewayService. */
public final class GatewayRequestAttributes {

    public static final String CORRELATION_ID = "heimdall.gateway.correlationId";
    public static final String OUTCOME = "heimdall.gateway.outcome";
    public static final String ROUTE_ID = "heimdall.gateway.routeId";
    public static final String ORGANIZATION_ID = "heimdall.gateway.organizationId";
    public static final String API_KEY_PREFIX = "heimdall.gateway.apiKeyPrefix";
    /** Nanoseconds from sending to the target until its full response was read (Long). */
    public static final String UPSTREAM_NANOS = "heimdall.gateway.upstreamNanos";

    private GatewayRequestAttributes() {
    }
}
