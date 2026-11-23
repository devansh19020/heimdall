package in.devansh.heimdall.analytics.controller;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

import in.devansh.heimdall.analytics.dto.responsedto.AccessEventResponse;
import in.devansh.heimdall.analytics.dto.responsedto.OutcomeCountResponse;
import in.devansh.heimdall.analytics.dto.responsedto.RouteUsageResponse;
import in.devansh.heimdall.analytics.dto.responsedto.SummaryResponse;
import in.devansh.heimdall.analytics.dto.responsedto.TimeseriesResponse;
import in.devansh.heimdall.analytics.service.AnalyticsQueryService;
import in.devansh.heimdall.analytics.service.AnalyticsScope;
import in.devansh.heimdall.analytics.service.TimeInterval;

/**
 * Usage analytics. from/to are ISO-8601 instants (default: the last 24 hours). Tenants always
 * see their own organization; the platform admin may pass organizationId, or omit it for all.
 */
@RestController
@RequestMapping("/api/analytics")
public class AnalyticsController {

    private final AnalyticsQueryService queryService;
    private final AnalyticsScope scope;

    public AnalyticsController(AnalyticsQueryService queryService, AnalyticsScope scope) {
        this.queryService = queryService;
        this.scope = scope;
    }

    @GetMapping("/summary")
    public ResponseEntity<SummaryResponse> summary(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) Long organizationId,
            @RequestParam(required = false) String routeId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ResponseEntity.ok(queryService.summary(scope.organization(jwt, organizationId), routeId, from, to));
    }

    @GetMapping("/timeseries")
    public ResponseEntity<TimeseriesResponse> timeseries(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) Long organizationId,
            @RequestParam(required = false) String routeId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "HOUR") TimeInterval interval) {
        return ResponseEntity.ok(queryService.timeseries(scope.organization(jwt, organizationId), routeId,
                from, to, interval));
    }

    @GetMapping("/routes")
    public ResponseEntity<List<RouteUsageResponse>> topRoutes(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) Long organizationId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "10") int limit) {
        return ResponseEntity.ok(queryService.topRoutes(scope.organization(jwt, organizationId), from, to, limit));
    }

    @GetMapping("/outcomes")
    public ResponseEntity<List<OutcomeCountResponse>> outcomes(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) Long organizationId,
            @RequestParam(required = false) String routeId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return ResponseEntity.ok(queryService.outcomes(scope.organization(jwt, organizationId), routeId, from, to));
    }

    @GetMapping("/events")
    public ResponseEntity<List<AccessEventResponse>> events(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) Long organizationId,
            @RequestParam(required = false) String routeId,
            @RequestParam(required = false) String correlationId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "50") int limit) {
        return ResponseEntity.ok(queryService.events(scope.organization(jwt, organizationId), routeId,
                correlationId, from, to, limit));
    }
}
