package in.devansh.heimdall.management.security;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Rejects tokens whose user was disabled, deleted or changed after the token was issued.
 * Runs after the signature, issuer, audience and expiry checks have been evaluated.
 */
public class ActiveUserTokenValidator implements OAuth2TokenValidator<Jwt> {

    public static final String ROLE_CLAIM = "role";
    public static final String ORGANIZATION_CLAIM = "organizationId";
    public static final String TOKEN_VERSION_CLAIM = "tv";

    private static final OAuth2Error REVOKED = new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN,
            "The token has been revoked", null);

    private final TokenSubjectService tokenSubjectService;

    public ActiveUserTokenValidator(TokenSubjectService tokenSubjectService) {
        this.tokenSubjectService = tokenSubjectService;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        boolean current = tokenSubjectService.isCurrent(jwt.getSubject(),
                jwt.getClaimAsString(ROLE_CLAIM),
                asLong(jwt.getClaim(ORGANIZATION_CLAIM)),
                asLong(jwt.getClaim(TOKEN_VERSION_CLAIM)));

        return current ? OAuth2TokenValidatorResult.success() : OAuth2TokenValidatorResult.failure(REVOKED);
    }

    private Long asLong(Object value) {
        if(value instanceof Number) {
            return ((Number) value).longValue();
        }
        return null;
    }
}
