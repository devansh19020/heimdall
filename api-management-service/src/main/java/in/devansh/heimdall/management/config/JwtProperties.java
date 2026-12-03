package in.devansh.heimdall.management.config;

import lombok.Getter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Locale;

/**
 * JWT settings, validated at startup. Tokens are signed with RS256 using privateKey; the key
 * itself is parsed and size-checked by JwtKeys.
 */
@Getter
@ConfigurationProperties(prefix = "security.jwt")
public class JwtProperties {

    /** PKCS#8 RSA private key: base64 DER on one line, or PEM. */
    private final String privateKey;

    /**
     * Public keys of previous signing keys (base64 X.509 SubjectPublicKeyInfo or PEM, comma
     * separated). Tokens they signed stay valid until they expire, so a key can be rotated
     * without signing everyone out. Remove them once those tokens have expired.
     */
    private final String previousPublicKeys;

    private final String issuer;
    private final String audience;

    /** Extra audience on admin tokens, so the analytics service accepts them. */
    private final String analyticsAudience;

    private final long expirationSeconds;

    public JwtProperties(String privateKey, String previousPublicKeys, String issuer, String audience,
                         String analyticsAudience, long expirationSeconds) {
        if(privateKey == null || privateKey.trim().isEmpty()) {
            throw new IllegalStateException("security.jwt.private-key is not set. " +
                    "Set GATEKEEPER_JWT_PRIVATE_KEY (generate one with scripts/generate-jwt-key.sh).");
        }
        if(privateKey.toLowerCase(Locale.ENGLISH).contains("change-me")) {
            throw new IllegalStateException("security.jwt.private-key still holds the placeholder " +
                    "from .env.example. Generate one with scripts/generate-jwt-key.sh");
        }
        if(issuer == null || issuer.trim().isEmpty() || audience == null || audience.trim().isEmpty() ||
                analyticsAudience == null || analyticsAudience.trim().isEmpty()) {
            throw new IllegalStateException("security.jwt.issuer, audience and analytics-audience must be set");
        }
        if(expirationSeconds <= 0) {
            throw new IllegalStateException("security.jwt.expiration-seconds must be positive");
        }

        this.privateKey = privateKey;
        this.previousPublicKeys = previousPublicKeys;
        this.issuer = issuer;
        this.audience = audience;
        this.analyticsAudience = analyticsAudience;
        this.expirationSeconds = expirationSeconds;
    }
}
