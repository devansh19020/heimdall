package in.devansh.heimdall.management.service;

import in.devansh.heimdall.management.config.JwtKeys;
import in.devansh.heimdall.management.config.JwtProperties;
import in.devansh.heimdall.management.audit.Audited;
import in.devansh.heimdall.management.dto.requestDto.LoginRequest;
import in.devansh.heimdall.management.dto.responseDto.LoginResponse;
import in.devansh.heimdall.management.entity.ManagementUser;
import in.devansh.heimdall.management.entity.OrganizationStatus;
import in.devansh.heimdall.management.exception.ApiException;
import in.devansh.heimdall.management.repository.ManagementUserRepository;
import in.devansh.heimdall.management.security.ActiveUserTokenValidator;
import in.devansh.heimdall.management.security.LoginThrottleService;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuthenticationService {

    private final ManagementUserRepository managementUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtEncoder jwtEncoder;
    private final JwtProperties jwtProperties;
    private final JwtKeys jwtKeys;
    private final MeterRegistry meterRegistry;
    private final LoginThrottleService loginThrottleService;

    /**
     * Compared against when the username does not exist, so unknown and known usernames
     * take the same bcrypt time and cannot be told apart by response timing.
     */
    private final String dummyPasswordHash;

    public AuthenticationService(ManagementUserRepository managementUserRepository,
                                 PasswordEncoder passwordEncoder, JwtEncoder jwtEncoder,
                                 JwtProperties jwtProperties, JwtKeys jwtKeys, LoginThrottleService loginThrottleService,
                                 MeterRegistry meterRegistry) {
        this.managementUserRepository = managementUserRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtEncoder = jwtEncoder;
        this.jwtProperties = jwtProperties;
        this.jwtKeys = jwtKeys;
        this.meterRegistry = meterRegistry;
        this.loginThrottleService = loginThrottleService;
        this.dummyPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    // Not read-only: the audit entry for a successful login is written in this transaction.
    @Transactional
    @Audited(action = "LOGIN", resourceType = "MANAGEMENT_USER", resourceId = "#request.username",
            actor = "#request.username", organization = "#result?.organizationId",
            details = "'Signed in as ' + #result.role")
    public LoginResponse login(LoginRequest request, String clientIp) {

        try {
            loginThrottleService.assertAllowed(request.getUsername(), clientIp);
        }
        catch(ApiException exception) {
            countLogin("throttled");
            throw exception;
        }

        Optional<ManagementUser> found = managementUserRepository.findByUsername(request.getUsername());

        // Always run bcrypt, and check "enabled" only afterwards, so timing does not
        // reveal whether the username exists or is disabled.
        String hash = found.isPresent() ? found.get().getPasswordHash() : dummyPasswordHash;
        boolean passwordMatches = passwordMatches(request.getPassword(), hash);

        if(!found.isPresent() || !passwordMatches || !found.get().isEnabled()) {
            loginThrottleService.recordFailure(request.getUsername(), clientIp);
            countLogin("invalid_credentials");
            throw invalidCredentials();
        }

        ManagementUser user = found.get();

        if(user.getOrganization() != null && user.getOrganization().getStatus() != OrganizationStatus.ACTIVE) {
            countLogin("organization_inactive");
            throw new ApiException(HttpStatus.FORBIDDEN, "The organization is not active");
        }

        loginThrottleService.recordSuccess(request.getUsername());
        countLogin("success");

        Instant issuedAt = Instant.now();
        String role = user.getRole().getName();
        Long organizationId = user.getOrganization() == null ? null : user.getOrganization().getId();
        long expirationSeconds = jwtProperties.getExpirationSeconds();

        // Admins also read usage analytics; the gateway's service account only talks to management.
        List<String> audience = new ArrayList<String>();
        audience.add(jwtProperties.getAudience());
        if(!"GATEWAY_SERVICE".equals(role)) {
            audience.add(jwtProperties.getAnalyticsAudience());
        }

        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(jwtProperties.getIssuer())
                .audience(audience)
                .issuedAt(issuedAt)
                .expiresAt(issuedAt.plusSeconds(expirationSeconds))
                .subject(user.getUsername())
                .id(UUID.randomUUID().toString())
                .claim(ActiveUserTokenValidator.ROLE_CLAIM, role)
                .claim(ActiveUserTokenValidator.TOKEN_VERSION_CLAIM, user.getTokenVersion());

        if(organizationId != null) {
            claims.claim(ActiveUserTokenValidator.ORGANIZATION_CLAIM, organizationId);
        }

        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(jwtKeys.getKeyId()).build();
        String token = jwtEncoder.encode(
                JwtEncoderParameters.from(header, claims.build())).getTokenValue();

        return new LoginResponse(token, "Bearer", expirationSeconds, role, organizationId);
    }

    /** heimdall_management_logins_total{outcome}: a rise in invalid_credentials or throttled is an attack signal. */
    private void countLogin(String outcome) {
        meterRegistry.counter("heimdall.management.logins", "outcome", outcome).increment();
    }

    private boolean passwordMatches(String rawPassword, String hash) {
        try {
            return passwordEncoder.matches(rawPassword, hash);
        }
        catch(IllegalArgumentException exception) {
            // bcrypt rejects passwords over 72 bytes. Treat them as a failed login, not a 500.
            return false;
        }
    }

    private RuntimeException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "Invalid username or password");
    }
}
