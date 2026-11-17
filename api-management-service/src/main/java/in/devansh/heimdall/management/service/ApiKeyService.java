package in.devansh.heimdall.management.service;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import in.devansh.heimdall.management.dto.requestDto.ApiKeyRequest;
import in.devansh.heimdall.management.dto.responseDto.ApiKeyCreatedResponse;
import in.devansh.heimdall.management.dto.responseDto.ApiKeyResponse;
import in.devansh.heimdall.management.dto.responseDto.GatewayApiKeyResponse;
import in.devansh.heimdall.management.entity.ApiKey;
import in.devansh.heimdall.management.entity.Organization;
import in.devansh.heimdall.management.entity.OrganizationStatus;
import in.devansh.heimdall.management.event.GatewayConfigurationEventService;
import in.devansh.heimdall.management.exception.ApiException;
import in.devansh.heimdall.management.repository.ApiKeyRepository;

/**
 * Tenant API keys for calling routes through the gateway.
 *
 * A key looks like {@code hk_<prefix>_<secret>}. The prefix is public and unique: it finds the
 * key and identifies the client in logs. Only a SHA-256 hash of the whole key is stored, and the
 * key is returned once, at creation. Keys are revoked rather than deleted, so audit records keep
 * pointing at something. To rotate, create a new key, move clients to it, then revoke the old one.
 */
@Service
public class ApiKeyService {

    public static final String KEY_PREFIX = "hk_";

    static final int MAX_ACTIVE_KEYS_PER_ORGANIZATION = 50;

    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final int PREFIX_LENGTH = 12;
    private static final int SECRET_LENGTH = 40; // about 238 bits

    private final ApiKeyRepository apiKeyRepository;
    private final TenantContext tenantContext;
    private final AuditService auditService;
    private final GatewayConfigurationEventService configurationEventService;
    private final SecureRandom random = new SecureRandom();

    public ApiKeyService(ApiKeyRepository apiKeyRepository, TenantContext tenantContext,
                         AuditService auditService,
                         GatewayConfigurationEventService configurationEventService) {
        this.apiKeyRepository = apiKeyRepository;
        this.tenantContext = tenantContext;
        this.auditService = auditService;
        this.configurationEventService = configurationEventService;
    }

    @Transactional
    public ApiKeyCreatedResponse create(ApiKeyRequest request) {
        long startedAt = System.nanoTime();

        Organization organization = tenantContext.getOrganization();

        if(apiKeyRepository.countByOrganizationIdAndRevokedAtIsNull(organization.getId())
                >= MAX_ACTIVE_KEYS_PER_ORGANIZATION) {
            throw new ApiException(HttpStatus.CONFLICT, "An organization can have at most "
                    + MAX_ACTIVE_KEYS_PER_ORGANIZATION + " active API keys; revoke unused ones first");
        }

        String prefix = uniquePrefix();
        String key = KEY_PREFIX + prefix + "_" + randomString(SECRET_LENGTH);
        LocalDateTime now = LocalDateTime.now();

        ApiKey apiKey = new ApiKey();
        apiKey.setOrganization(organization);
        apiKey.setName(request.getName().trim());
        apiKey.setKeyPrefix(prefix);
        apiKey.setKeyHash(sha256Hex(key));
        apiKey.getScopes().addAll(request.getScopes());
        apiKey.setExpiresAt(request.getExpiresInDays() == null ? null : now.plusDays(request.getExpiresInDays()));
        apiKey.setCreatedAt(now);
        apiKey.setUpdatedAt(now);
        apiKeyRepository.save(apiKey);

        auditService.record(organization, "CREATE_API_KEY", "API_KEY", prefix, startedAt,
                "API key '" + apiKey.getName() + "' created");

        configurationEventService.publish("API_KEY_CREATED", organization.getId(), null, null);

        return new ApiKeyCreatedResponse(key, ApiKeyResponse.from(apiKey));
    }

    @Transactional(readOnly = true)
    public List<ApiKeyResponse> findAllForTenant() {
        Organization organization = tenantContext.getOrganization();

        List<ApiKeyResponse> response = new ArrayList<ApiKeyResponse>();
        for(ApiKey apiKey : apiKeyRepository.findAllByOrganizationIdOrderByCreatedAtDesc(organization.getId())) {
            response.add(ApiKeyResponse.from(apiKey));
        }
        return response;
    }

    /** Revoking is permanent. Revoking a key that is already revoked changes nothing. */
    @Transactional
    public void revoke(Long id) {
        long startedAt = System.nanoTime();

        Organization organization = tenantContext.getOrganization();
        ApiKey apiKey = apiKeyRepository.findByIdAndOrganizationId(id, organization.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "API key not found"));

        if(apiKey.isRevoked()) {
            return;
        }

        apiKey.setRevokedAt(LocalDateTime.now());
        apiKey.setUpdatedAt(apiKey.getRevokedAt());

        auditService.record(organization, "REVOKE_API_KEY", "API_KEY", apiKey.getKeyPrefix(), startedAt,
                "API key '" + apiKey.getName() + "' revoked");

        configurationEventService.publish("API_KEY_REVOKED", organization.getId(), null, null);
    }

    /** Unrevoked, unexpired keys of active organizations. */
    @Transactional(readOnly = true)
    public List<GatewayApiKeyResponse> findAllActiveForGateway() {
        LocalDateTime now = LocalDateTime.now();

        List<GatewayApiKeyResponse> response = new ArrayList<GatewayApiKeyResponse>();
        for(ApiKey apiKey : apiKeyRepository.findAllByRevokedAtIsNullAndOrganizationStatus(OrganizationStatus.ACTIVE)) {
            if(!apiKey.isExpired(now)) {
                response.add(GatewayApiKeyResponse.from(apiKey));
            }
        }
        return response;
    }

    static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        }
        catch(NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    private String uniquePrefix() {
        // 62^12 prefixes make a collision vanishingly rare; the unique constraint backs this up.
        for(int attempt = 0; attempt < 5; attempt++) {
            String prefix = randomString(PREFIX_LENGTH);
            if(!apiKeyRepository.existsByKeyPrefix(prefix)) {
                return prefix;
            }
        }
        throw new IllegalStateException("Could not generate a unique API key prefix");
    }

    private String randomString(int length) {
        StringBuilder builder = new StringBuilder(length);
        for(int i = 0; i < length; i++) {
            builder.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return builder.toString();
    }
}
