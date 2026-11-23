package in.devansh.heimdall.analytics.config;

import lombok.Getter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Settings for validating API Management's tokens. Analytics only verifies tokens, it never
 * issues them, but it shares management's HS256 secret, so the same startup checks apply.
 */
@Getter
@ConfigurationProperties(prefix = "security.jwt")
public class JwtProperties {

    static final int MIN_SECRET_BYTES = 32;

    private final String secret;
    private final String issuer;
    private final String audience;

    public JwtProperties(String secret, String issuer, String audience) {
        if(secret == null || secret.trim().isEmpty()) {
            throw new IllegalStateException("security.jwt.secret is not set. " +
                    "Set GATEKEEPER_JWT_SECRET (see .env.example).");
        }
        if(secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("security.jwt.secret must be at least " + MIN_SECRET_BYTES + " bytes");
        }
        if(secret.toLowerCase(Locale.ENGLISH).contains("change-me")) {
            throw new IllegalStateException("security.jwt.secret still holds the placeholder from .env.example");
        }
        if(issuer == null || issuer.trim().isEmpty() || audience == null || audience.trim().isEmpty()) {
            throw new IllegalStateException("security.jwt.issuer and security.jwt.audience must be set");
        }
        this.secret = secret;
        this.issuer = issuer;
        this.audience = audience;
    }
}
