package in.devansh.heimdall.analytics.service;

import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import in.devansh.heimdall.analytics.config.SecurityConfig;
import in.devansh.heimdall.analytics.exception.ApiException;

/**
 * Decides which organization's events a caller may read. Tenants always get their own
 * organization from the token; only the platform admin may choose one, or see all.
 */
@Component
public class AnalyticsScope {

    /**
     * @param requested the organizationId query parameter, may be null
     * @return the organization to filter by, or null for every organization (platform admin only)
     */
    public Long organization(Jwt jwt, Long requested) {
        String role = jwt.getClaimAsString(SecurityConfig.ROLE_CLAIM);

        if("PLATFORM_ADMIN".equals(role)) {
            return requested;
        }

        if("TENANT_ADMIN".equals(role)) {
            Object claim = jwt.getClaim(SecurityConfig.ORGANIZATION_CLAIM);
            if(!(claim instanceof Number)) {
                throw new ApiException(HttpStatus.FORBIDDEN, "The token carries no organization");
            }
            long own = ((Number) claim).longValue();
            if(requested != null && requested != own) {
                throw new ApiException(HttpStatus.FORBIDDEN, "Tenants can only read their own organization's analytics");
            }
            return own;
        }

        throw new ApiException(HttpStatus.FORBIDDEN, "Access is denied");
    }
}
