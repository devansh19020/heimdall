package in.devansh.heimdall.analytics.config;

import lombok.Getter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;

/**
 * Settings for verifying API Management's tokens. Analytics holds no key: it reads
 * management's public keys from jwkSetUri (fetched on first use, cached, and refetched when a
 * token names a key it hasn't seen, which is how key rotation reaches it).
 */
@Getter
@ConfigurationProperties(prefix = "security.jwt")
public class JwtProperties {

    private final String jwkSetUri;
    private final String issuer;
    private final String audience;

    public JwtProperties(String jwkSetUri, String issuer, String audience) {
        if(jwkSetUri == null || jwkSetUri.trim().isEmpty()) {
            throw new IllegalStateException("security.jwt.jwk-set-uri is not set. Set GATEKEEPER_JWKS_URI " +
                    "to management's /.well-known/jwks.json.");
        }
        String scheme = URI.create(jwkSetUri.trim()).getScheme();
        if(!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new IllegalStateException("security.jwt.jwk-set-uri must be an http(s) URL");
        }
        if(issuer == null || issuer.trim().isEmpty() || audience == null || audience.trim().isEmpty()) {
            throw new IllegalStateException("security.jwt.issuer and security.jwt.audience must be set");
        }
        this.jwkSetUri = jwkSetUri.trim();
        this.issuer = issuer;
        this.audience = audience;
    }
}
