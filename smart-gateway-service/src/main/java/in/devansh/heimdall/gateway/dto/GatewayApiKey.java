package in.devansh.heimdall.gateway.dto;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

/** An active tenant API key as API Management publishes it: the hash only, never the key. */
@Getter
@Setter
@NoArgsConstructor
public class GatewayApiKey {

    private Long id;
    private Long organizationId;
    private String keyPrefix;
    private String keyHash;
    private Set<String> scopes = new HashSet<String>();
    private Instant expiresAt;
}
