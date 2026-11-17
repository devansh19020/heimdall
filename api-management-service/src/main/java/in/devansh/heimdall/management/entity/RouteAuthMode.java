package in.devansh.heimdall.management.entity;

/** How the gateway authorizes requests to a route. */
public enum RouteAuthMode {

    /** Anyone may call the route. */
    NONE,

    /** Callers must send an active API key of the route's organization in X-API-Key. */
    API_KEY
}
