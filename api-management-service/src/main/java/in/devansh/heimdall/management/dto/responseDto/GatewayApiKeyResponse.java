package in.devansh.heimdall.management.dto.responseDto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Set;
import java.util.TreeSet;

import in.devansh.heimdall.management.entity.ApiKey;

/** What the gateway needs to verify a key: its prefix, hash, organization, scopes and expiry. */
@Getter
@AllArgsConstructor
public class GatewayApiKeyResponse {

    private Long id;
    private Long organizationId;
    private String keyPrefix;
    private String keyHash;
    private Set<String> scopes;

    /** An absolute instant, so the gateway's time zone doesn't matter. */
    private Instant expiresAt;

    public static GatewayApiKeyResponse from(ApiKey apiKey) {
        Instant expiresAt = apiKey.getExpiresAt() == null ? null
                : apiKey.getExpiresAt().atZone(ZoneId.systemDefault()).toInstant();

        return new GatewayApiKeyResponse(apiKey.getId(), apiKey.getOrganization().getId(),
                apiKey.getKeyPrefix(), apiKey.getKeyHash(), new TreeSet<String>(apiKey.getScopes()), expiresAt);
    }
}
