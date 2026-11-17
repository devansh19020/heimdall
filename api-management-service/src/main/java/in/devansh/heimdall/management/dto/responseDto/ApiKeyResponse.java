package in.devansh.heimdall.management.dto.responseDto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.Set;
import java.util.TreeSet;

import in.devansh.heimdall.management.entity.ApiKey;

/** An API key as tenants see it: never the key or its hash. */
@Getter
@AllArgsConstructor
public class ApiKeyResponse {

    private Long id;
    private String name;
    private String keyPrefix;
    private Set<String> scopes;
    private String status;
    private LocalDateTime expiresAt;
    private LocalDateTime revokedAt;
    private LocalDateTime createdAt;

    public static ApiKeyResponse from(ApiKey apiKey) {
        String status = "ACTIVE";
        if(apiKey.isRevoked()) {
            status = "REVOKED";
        }
        else if(apiKey.isExpired(LocalDateTime.now())) {
            status = "EXPIRED";
        }

        return new ApiKeyResponse(apiKey.getId(), apiKey.getName(), apiKey.getKeyPrefix(),
                new TreeSet<String>(apiKey.getScopes()), status, apiKey.getExpiresAt(),
                apiKey.getRevokedAt(), apiKey.getCreatedAt());
    }
}
