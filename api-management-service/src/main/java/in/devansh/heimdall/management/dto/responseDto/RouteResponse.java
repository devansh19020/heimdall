package in.devansh.heimdall.management.dto.responseDto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import in.devansh.heimdall.management.entity.ApiRoute;
import in.devansh.heimdall.management.entity.RouteHeaderRule;

@Getter
@AllArgsConstructor
public class RouteResponse {

    private Long id;
    private Long organizationId;
    private String routeId;
    private String name;
    private String pathPattern;
    private String targetBaseUrl;
    private String targetPathPrefix;
    private Integer requestsPerMinute;
    private Integer responseTimeoutMs;
    private boolean idempotencyEnabled;
    private boolean active;
    private Long configurationVersion;
    private Set<String> allowedMethods;
    private List<HeaderRuleResponse> headerRules;
    private String authMode;
    private Set<String> requiredScopes;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    /** For tenants and version snapshots: secret-bearing header values are masked. */
    public static RouteResponse from(ApiRoute route) {
        return from(route, true);
    }

    /** For the gateway, which needs the real header values. */
    public static RouteResponse forGateway(ApiRoute route) {
        return from(route, false);
    }

    private static RouteResponse from(ApiRoute route, boolean maskSecrets) {
        List<HeaderRuleResponse> rules = new ArrayList<HeaderRuleResponse>();
        for(RouteHeaderRule rule : route.getHeaderRules()) {
            rules.add(maskSecrets ? HeaderRuleResponse.from(rule) : HeaderRuleResponse.unmasked(rule));
        }

        return new RouteResponse(route.getId(), route.getOrganization().getId(), route.getRouteId(),
                route.getName(), route.getPathPattern(), route.getTargetBaseUrl(), route.getTargetPathPrefix(),
                route.getRequestsPerMinute(), route.getResponseTimeoutMs(), route.isIdempotencyEnabled(),
                route.isActive(), route.getConfigurationVersion(), route.getAllowedMethods(), rules,
                route.getAuthMode().name(), new TreeSet<String>(route.getRequiredScopes()),
                route.getCreatedAt(), route.getUpdatedAt());
    }
}