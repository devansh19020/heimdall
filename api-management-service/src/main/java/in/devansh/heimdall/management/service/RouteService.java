package in.devansh.heimdall.management.service;

import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.pattern.PathPatternParser;
import org.springframework.web.util.pattern.PatternParseException;

import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import in.devansh.heimdall.management.dto.requestDto.HeaderRuleRequest;
import in.devansh.heimdall.management.dto.requestDto.RouteRequest;
import in.devansh.heimdall.management.dto.requestDto.RouteStatusRequest;
import in.devansh.heimdall.management.dto.responseDto.AuditRecordResponse;
import in.devansh.heimdall.management.dto.responseDto.HeaderRuleResponse;
import in.devansh.heimdall.management.dto.responseDto.RouteResponse;
import in.devansh.heimdall.management.dto.responseDto.RouteVersionResponse;
import in.devansh.heimdall.management.entity.ApiRoute;
import in.devansh.heimdall.management.entity.ControlPlaneAuditRecord;
import in.devansh.heimdall.management.entity.Organization;
import in.devansh.heimdall.management.entity.OrganizationStatus;
import in.devansh.heimdall.management.entity.RouteAuthMode;
import in.devansh.heimdall.management.entity.RouteConfigurationVersion;
import in.devansh.heimdall.management.entity.RouteHeaderRule;
import in.devansh.heimdall.management.event.GatewayConfigurationEventService;
import in.devansh.heimdall.management.exception.ApiException;
import in.devansh.heimdall.management.repository.ApiRouteRepository;
import in.devansh.heimdall.management.repository.ControlPlaneAuditRecordRepository;
import in.devansh.heimdall.management.repository.RouteConfigurationVersionRepository;
import in.devansh.heimdall.management.validation.HeaderRuleValidator;
import in.devansh.heimdall.management.validation.TargetUrlValidator;
import in.devansh.heimdall.management.audit.Audited;

@Service
public class RouteService {

    private static final PathPatternParser PATH_PATTERN_PARSER = new PathPatternParser();

    private final ApiRouteRepository apiRouteRepository;
    private final RouteConfigurationVersionRepository versionRepository;
    private final ControlPlaneAuditRecordRepository auditRecordRepository;
    private final TenantContext tenantContext;
    private final ObjectMapper objectMapper;
    private final GatewayConfigurationEventService configurationEventService;
    private final TargetUrlValidator targetUrlValidator;
    private final HeaderRuleValidator headerRuleValidator;

    public RouteService(ApiRouteRepository apiRouteRepository,
                        RouteConfigurationVersionRepository versionRepository,
                        ControlPlaneAuditRecordRepository auditRecordRepository, TenantContext tenantContext,
                        ObjectMapper objectMapper,
                        GatewayConfigurationEventService configurationEventService,
                        TargetUrlValidator targetUrlValidator, HeaderRuleValidator headerRuleValidator) {
        this.apiRouteRepository = apiRouteRepository;
        this.versionRepository = versionRepository;
        this.auditRecordRepository = auditRecordRepository;
        this.tenantContext = tenantContext;
        this.objectMapper = objectMapper;
        this.configurationEventService = configurationEventService;
        this.targetUrlValidator = targetUrlValidator;
        this.headerRuleValidator = headerRuleValidator;
    }

    @Transactional
    @Audited(action = "CREATE_ROUTE", resourceType = "API_ROUTE", resourceId = "#request.routeId",
            details = "'Route configuration version 1 created'")
    public RouteResponse create(RouteRequest request) {
        Organization organization = tenantContext.getOrganization();
        validate(request, organization, null);

        if(apiRouteRepository.existsByOrganizationIdAndRouteId(organization.getId(), request.getRouteId())) {
            throw new ApiException(HttpStatus.CONFLICT, "Route ID already exists for this organization");
        }

        ApiRoute route = new ApiRoute();
        route.setOrganization(organization);
        route.setConfigurationVersion(1L);
        route.setCreatedAt(LocalDateTime.now());
        apply(route, request);
        apiRouteRepository.save(route);

        saveVersion(route, "CREATED");

        configurationEventService.publish("CREATED", organization.getId(),
                route.getRouteId(), route.getConfigurationVersion());

        return RouteResponse.from(route);
    }

    @Transactional(readOnly = true)
    public List<RouteResponse> findAllForTenant() {
        Organization organization = tenantContext.getOrganization();
        return toResponses(apiRouteRepository.findAllByOrganizationId(organization.getId()));
    }

    @Transactional(readOnly = true)
    public RouteResponse findById(Long id) {
        Organization organization = tenantContext.getOrganization();
        return RouteResponse.from(getOwnedRoute(id, organization.getId()));
    }

    @Transactional
    @Audited(action = "UPDATE_ROUTE", resourceType = "API_ROUTE", resourceId = "#request.routeId",
            details = "'Route configuration version ' + #result.configurationVersion + ' created'")
    public RouteResponse update(Long id, RouteRequest request) {
        Organization organization = tenantContext.getOrganization();
        ApiRoute route = getOwnedRoute(id, organization.getId());

        if(!route.getRouteId().equals(request.getRouteId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "routeId cannot be changed");
        }

        keepHiddenHeaderValues(request, route);
        validate(request, organization, route.getId());

        route.setConfigurationVersion(route.getConfigurationVersion() + 1);

        apply(route, request);

        saveVersion(route, "UPDATED");

        configurationEventService.publish("UPDATED", organization.getId(),
                route.getRouteId(), route.getConfigurationVersion());

        return RouteResponse.from(route);
    }

    @Transactional
    @Audited(action = "CHANGE_ROUTE_STATUS", resourceType = "API_ROUTE", resourceId = "#result?.routeId ?: #id",
            details = "'Route ' + (#result.active ? 'activated' : 'deactivated') + ', configuration version '"
                    + " + #result.configurationVersion")
    public RouteResponse changeStatus(Long id, RouteStatusRequest request) {
        Organization organization = tenantContext.getOrganization();
        ApiRoute route = getOwnedRoute(id, organization.getId());
        route.setActive(request.getActive());
        route.setConfigurationVersion(route.getConfigurationVersion() + 1);
        route.setUpdatedAt(LocalDateTime.now());

        String changeType = request.getActive() ? "ACTIVATED" : "DEACTIVATED";

        saveVersion(route, changeType);

        configurationEventService.publish(changeType, organization.getId(),
                route.getRouteId(), route.getConfigurationVersion());

        return RouteResponse.from(route);
    }

    /** Returns the route's final configuration, which is also kept as its last version. */
    @Transactional
    @Audited(action = "DELETE_ROUTE", resourceType = "API_ROUTE", resourceId = "#result?.routeId ?: #id",
            details = "'Final configuration saved as version ' + #result.configurationVersion")
    public RouteResponse delete(Long id) {
        Organization organization = tenantContext.getOrganization();
        ApiRoute route = getOwnedRoute(id, organization.getId());
        route.setConfigurationVersion(route.getConfigurationVersion() + 1);
        route.setUpdatedAt(LocalDateTime.now());

        saveVersion(route, "DELETED");

        configurationEventService.publish("DELETED", organization.getId(),
                route.getRouteId(), route.getConfigurationVersion());

        RouteResponse finalConfiguration = RouteResponse.from(route);
        apiRouteRepository.delete(route);
        return finalConfiguration;
    }

    @Transactional(readOnly = true)
    public List<RouteVersionResponse> getVersions(String routeId) {
        Organization organization = tenantContext.getOrganization();

        List<RouteVersionResponse> response = new ArrayList<RouteVersionResponse>();
        List<RouteConfigurationVersion> versions = versionRepository
                .findAllByOrganizationIdAndRouteIdOrderByVersionNumberDesc(organization.getId(), routeId);

        for(RouteConfigurationVersion version : versions) {
            response.add(RouteVersionResponse.from(version));
        }
        return response;
    }

    @Transactional(readOnly = true)
    public List<RouteResponse> findAllActiveForGateway() {
        List<RouteResponse> response = new ArrayList<RouteResponse>();
        for(ApiRoute route : apiRouteRepository.findAllByActiveTrueAndOrganizationStatus(OrganizationStatus.ACTIVE)) {
            response.add(RouteResponse.forGateway(route));
        }
        return response;
    }

    private ApiRoute getOwnedRoute(Long id, Long organizationId) {
        return apiRouteRepository.findByIdAndOrganizationId(id, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Route not found"));
    }

    private void apply(ApiRoute route, RouteRequest request) {
        route.setRouteId(request.getRouteId());
        route.setName(request.getName());
        route.setPathPattern(request.getPathPattern());
        route.setTargetBaseUrl(request.getTargetBaseUrl());
        route.setTargetPathPrefix(request.getTargetPathPrefix());
        route.setRequestsPerMinute(request.getRequestsPerMinute());
        route.setResponseTimeoutMs(request.getResponseTimeoutMs());
        route.setIdempotencyEnabled(request.isIdempotencyEnabled());
        route.setActive(request.isActive());
        route.setUpdatedAt(LocalDateTime.now());
        route.setAllowedMethods(normalizeMethods(request.getAllowedMethods()));
        route.setAuthMode(request.getAuthMode());
        route.getRequiredScopes().clear();
        route.getRequiredScopes().addAll(request.getRequiredScopes());

        route.getHeaderRules().clear();
        for(HeaderRuleRequest ruleRequest : request.getHeaderRules()) {
            RouteHeaderRule rule = new RouteHeaderRule();
            rule.setRoute(route);
            rule.setDirection(ruleRequest.getDirection().toUpperCase(Locale.ENGLISH));
            rule.setAction(ruleRequest.getAction().toUpperCase(Locale.ENGLISH));
            rule.setHeaderName(ruleRequest.getHeaderName());
            rule.setHeaderValue(ruleRequest.getHeaderValue());
            rule.setCreatedAt(LocalDateTime.now());
            rule.setUpdatedAt(LocalDateTime.now());
            route.getHeaderRules().add(rule);
        }
    }

    private void validate(RouteRequest request, Organization organization, Long currentRouteId) {
        String tenantPrefix = "/" + organization.getSlug() + "/";

        if(!request.getPathPattern().startsWith(tenantPrefix)) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "pathPattern must start with the tenant prefix " + tenantPrefix);
        }

        validatePathPattern(request.getPathPattern());
        checkPathPatternUnique(request.getPathPattern(), organization.getId(), currentRouteId);

        if(!request.getTargetPathPrefix().startsWith("/")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "targetPathPrefix must start with /");
        }

        targetUrlValidator.validate(request.getTargetBaseUrl());

        normalizeMethods(request.getAllowedMethods());

        headerRuleValidator.validate(request.getHeaderRules());

        if(request.getAuthMode() == RouteAuthMode.NONE && !request.getRequiredScopes().isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "requiredScopes need authMode API_KEY");
        }
    }

    /**
     * The gateway compiles every tenant's pattern together, so a pattern it cannot parse
     * must be rejected here rather than breaking route reloads for all tenants.
     */
    private void validatePathPattern(String pathPattern) {
        for(String segment : pathPattern.split("/")) {
            if(".".equals(segment) || "..".equals(segment)) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "pathPattern must not contain '.' or '..' segments");
            }
        }

        try {
            PATH_PATTERN_PARSER.parse(pathPattern);
        }
        catch(PatternParseException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "pathPattern is not a valid path pattern: " + exception.getMessage());
        }
    }

    /**
     * Two routes whose patterns match the same paths would make routing depend on sort order,
     * so they are refused (see normalizePathPattern for what counts as the same).
     */
    private void checkPathPatternUnique(String pathPattern, Long organizationId, Long currentRouteId) {
        String normalized = normalizePathPattern(pathPattern);
        for(ApiRoute other : apiRouteRepository.findAllByOrganizationId(organizationId)) {
            if(!other.getId().equals(currentRouteId) && normalizePathPattern(other.getPathPattern()).equals(normalized)) {
                throw new ApiException(HttpStatus.CONFLICT,
                        "Route '" + other.getRouteId() + "' already uses an equivalent pathPattern");
            }
        }
    }

    /**
     * A form in which equivalent patterns are equal: variable names are dropped, and a trailing
     * capture-all {*name} becomes **, since both match whatever is left of the path.
     */
    static String normalizePathPattern(String pathPattern) {
        return pathPattern.replaceAll("\\{\\*[^}]*\\}", "**").replaceAll("\\{[^}:*]+(?=[:}])", "{");
    }

    /**
     * Responses never show REQUEST/ADD header values, so an edit sends those rules back without
     * one. Such a rule keeps the current value of the rule with the same header name.
     */
    private void keepHiddenHeaderValues(RouteRequest request, ApiRoute route) {
        for(HeaderRuleRequest rule : request.getHeaderRules()) {
            if(!HeaderRuleResponse.isHidden(rule.getDirection(), rule.getAction())
                    || (rule.getHeaderValue() != null && !rule.getHeaderValue().isEmpty())) {
                continue;
            }
            for(RouteHeaderRule existing : route.getHeaderRules()) {
                if(HeaderRuleResponse.isHidden(existing.getDirection(), existing.getAction())
                        && existing.getHeaderName().equalsIgnoreCase(rule.getHeaderName())) {
                    rule.setHeaderValue(existing.getHeaderValue());
                    break;
                }
            }
        }
    }

    private Set<String> normalizeMethods(Set<String> methods) {
        Set<String> normalized = new HashSet<String>();
        for(String method : methods) {
            String value = method.toUpperCase(Locale.ENGLISH);
            try {
                HttpMethod.valueOf(value);
            }
            catch(IllegalArgumentException exception) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Unsupported HTTP method: " + method);
            }
            normalized.add(value);
        }
        return normalized;
    }

    private void saveVersion(ApiRoute route, String changeType) {
        RouteConfigurationVersion version = new RouteConfigurationVersion();
        version.setOrganization(route.getOrganization());
        version.setRouteId(route.getRouteId());
        version.setVersionNumber(route.getConfigurationVersion());
        version.setChangeType(changeType);
        version.setConfigurationSnapshot(objectMapper.writeValueAsString(RouteResponse.from(route)));
        version.setCreatedAt(LocalDateTime.now());
        versionRepository.save(version);
    }

    private List<RouteResponse> toResponses(List<ApiRoute> routes) {
        List<RouteResponse> response = new ArrayList<RouteResponse>();
        for(ApiRoute route : routes) {
            response.add(RouteResponse.from(route));
        }
        return response;
    }

    @Transactional(readOnly = true)
    public List<AuditRecordResponse> getAuditRecords() {
        Organization organization = tenantContext.getOrganization();

        List<AuditRecordResponse> response = new ArrayList<AuditRecordResponse>();

        List<ControlPlaneAuditRecord> records = auditRecordRepository
                .findAllByOrganizationIdOrderByCreatedAtDesc(organization.getId());

        for(ControlPlaneAuditRecord record : records) {
            response.add(AuditRecordResponse.from(record));
        }
        return response;
    }
}