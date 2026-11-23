package in.devansh.heimdall.management.config;

import lombok.Getter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * JWT settings. Validated at startup so the service refuses to run with a missing,
 * short or placeholder signing secret.
 */
@Getter
@ConfigurationProperties(prefix = "security.jwt")
public class JwtProperties {

    /** HS256 needs a key of at least 256 bits. */
    static final int MIN_SECRET_BYTES = 32;

    private final String secret;
    private final String issuer;
    private final String audience;

    /** Extra audience on admin tokens, so the analytics service accepts them. */
    private final String analyticsAudience;

    private final long expirationSeconds;

    public JwtProperties(String secret, String issuer, String audience, String analyticsAudience,
                         long expirationSeconds) {
        if(secret == null || secret.trim().isEmpty()) {
            throw new IllegalStateException("security.jwt.secret is not set. " +
                    "Set GATEKEEPER_JWT_SECRET (see .env.example).");
        }
        if(secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("security.jwt.secret must be at least " +
                    MIN_SECRET_BYTES + " bytes. Generate one with: openssl rand -base64 48");
        }
        if(secret.toLowerCase(Locale.ENGLISH).contains("change-me")) {
            throw new IllegalStateException("security.jwt.secret still holds the placeholder " +
                    "from .env.example. Generate one with: openssl rand -base64 48");
        }
        if(issuer == null || issuer.trim().isEmpty() || audience == null || audience.trim().isEmpty() ||
                analyticsAudience == null || analyticsAudience.trim().isEmpty()) {
            throw new IllegalStateException("security.jwt.issuer, audience and analytics-audience must be set");
        }
        if(expirationSeconds <= 0) {
            throw new IllegalStateException("security.jwt.expiration-seconds must be positive");
        }

        this.secret = secret;
        this.issuer = issuer;
        this.audience = audience;
        this.analyticsAudience = analyticsAudience;
        this.expirationSeconds = expirationSeconds;
    }
}
