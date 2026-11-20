package in.devansh.heimdall.gateway.idempotency;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import in.devansh.heimdall.gateway.dto.GatewayRoute;
import in.devansh.heimdall.gateway.exception.GatewayPolicyException;
import in.devansh.heimdall.gateway.proxy.ProxyProperties;

/**
 * Idempotent POST for routes with idempotencyEnabled, backed by Redis.
 *
 * The first request with a given Idempotency-Key claims it (IN_PROGRESS, expiring after
 * lock-ttl) and is forwarded; the target's response is then stored (COMPLETED, for ttl) and
 * replayed to every retry with the same key and the same request. Keys are scoped to the route
 * and the client (API key, else IP), so one client can never replay another's response.
 *
 * <ul>
 *   <li>Same key, different method, path, query or body: 422.</li>
 *   <li>Same key while the first request is still in flight: 409.</li>
 *   <li>The target answered 429 or 503 (it did not process the request): the key is released
 *       so the client can retry with it. Any other target response is stored, 5xx included.</li>
 *   <li>The gateway failed before forwarding: the key is released.</li>
 *   <li>Forwarding failed (timeout, connection lost): nobody knows whether the target acted,
 *       so the key stays claimed until lock-ttl passes, and retries get 409 until then.</li>
 *   <li>Redis is unavailable: 503, like the rate limiter. Never forward without the guarantee.</li>
 * </ul>
 */
@Service
public class IdempotencyService {

    public static final String HEADER = "Idempotency-Key";
    public static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private static final Logger log = LoggerFactory.getLogger(IdempotencyService.class);

    /** Visible ASCII, up to 255 characters: room for a UUID or a client's own scheme. */
    private static final Pattern KEY_FORMAT = Pattern.compile("^[\\x21-\\x7E]{1,255}$");

    private static final String BEGIN_SCRIPT =
            "if redis.call('EXISTS', KEYS[1]) == 0 then " +
            "  redis.call('HSET', KEYS[1], 'state', 'IN_PROGRESS', 'token', ARGV[1], 'fingerprint', ARGV[2]); " +
            "  redis.call('PEXPIRE', KEYS[1], ARGV[3]); " +
            "  return 'ACQUIRED'; " +
            "end; " +
            "local v = redis.call('HMGET', KEYS[1], 'state', 'fingerprint', 'response'); " +
            "return (v[1] or '') .. '\\n' .. (v[2] or '') .. '\\n' .. (v[3] or '');";

    private static final String COMPLETE_SCRIPT =
            "if redis.call('HGET', KEYS[1], 'token') == ARGV[1] then " +
            "  redis.call('HSET', KEYS[1], 'state', 'COMPLETED', 'response', ARGV[2]); " +
            "  redis.call('HDEL', KEYS[1], 'token'); " +
            "  redis.call('PEXPIRE', KEYS[1], ARGV[3]); " +
            "  return 1; " +
            "end; " +
            "return 0;";

    private static final String RELEASE_SCRIPT =
            "if redis.call('HGET', KEYS[1], 'token') == ARGV[1] then " +
            "  redis.call('DEL', KEYS[1]); " +
            "  return 1; " +
            "end; " +
            "return 0;";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final IdempotencyProperties properties;
    private final DefaultRedisScript<String> beginScript = new DefaultRedisScript<String>(BEGIN_SCRIPT, String.class);
    private final DefaultRedisScript<Long> completeScript = new DefaultRedisScript<Long>(COMPLETE_SCRIPT, Long.class);
    private final DefaultRedisScript<Long> releaseScript = new DefaultRedisScript<Long>(RELEASE_SCRIPT, Long.class);

    public IdempotencyService(StringRedisTemplate redisTemplate, ObjectMapper objectMapper,
                              IdempotencyProperties properties, ProxyProperties proxyProperties) {
        if(properties.getLockTtl().compareTo(proxyProperties.getMaxResponseTimeout()) <= 0) {
            throw new IllegalStateException("gateway.idempotency.lock-ttl must be longer than "
                    + "gateway.proxy.max-response-timeout, or a slow request could lose its claim mid-flight");
        }
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    /**
     * @return null when the request isn't subject to idempotency (route flag off, or not a POST);
     *         otherwise a claimed key or a response to replay
     * @throws GatewayPolicyException 400 for a missing or malformed key, 409 while the first
     *         request is in flight, 422 for a reused key, 503 when Redis is unavailable
     */
    public IdempotencyDecision begin(GatewayRoute route, String client, HttpServletRequest request,
                                     String path, byte[] body) {
        if(!route.isIdempotencyEnabled() || !"POST".equals(request.getMethod())) {
            return null;
        }

        String idempotencyKey = idempotencyKey(request);
        String redisKey = "gateway:idem:" + route.getOrganizationId() + ":" + route.getRouteId() + ":" + client
                + ":" + sha256Hex(idempotencyKey.getBytes(StandardCharsets.UTF_8));
        String fingerprint = fingerprint(request.getMethod(), path, request.getQueryString(), body);
        String token = UUID.randomUUID().toString();

        String result;
        try {
            result = redisTemplate.execute(beginScript, Collections.singletonList(redisKey), token, fingerprint,
                    String.valueOf(properties.getLockTtl().toMillis()));
        }
        catch(RuntimeException exception) {
            log.warn("Idempotency store unavailable: {}", exception.getMessage());
            throw unavailable();
        }

        if("ACQUIRED".equals(result)) {
            return IdempotencyDecision.proceed(new IdempotencyLock(redisKey, token));
        }
        if(result == null) {
            throw unavailable();
        }

        String[] parts = result.split("\n", 3);
        if(parts.length < 3 || !fingerprint.equals(parts[1])) {
            throw new GatewayPolicyException(HttpStatus.UNPROCESSABLE_CONTENT,
                    "This Idempotency-Key was already used with a different request", "IDEMPOTENCY_KEY_REUSED");
        }
        if(!"COMPLETED".equals(parts[0])) {
            throw new GatewayPolicyException(HttpStatus.CONFLICT,
                    "A request with this Idempotency-Key is still being processed, or its outcome is unknown; "
                            + "retry later", "IDEMPOTENCY_IN_PROGRESS");
        }

        StoredResponse stored = objectMapper.readValue(parts[2], StoredResponse.class);
        if(!stored.isBodyStored()) {
            throw new GatewayPolicyException(HttpStatus.CONFLICT,
                    "This request was already processed, but its response was too large to store for replay",
                    "IDEMPOTENCY_RESPONSE_UNAVAILABLE");
        }
        return IdempotencyDecision.replay(stored);
    }

    /** Stores the target's response for replay, or releases the key if the target didn't act on it. */
    public void complete(IdempotencyLock lock, int status, HttpHeaders headers, byte[] body) {
        if(status == 429 || status == 503) {
            release(lock);
            return;
        }

        StoredResponse stored = new StoredResponse();
        stored.setStatus(status);
        headers.forEach((name, values) -> stored.getHeaders().put(name, new ArrayList<String>(values)));
        if(body.length <= properties.getMaxResponseBytes()) {
            stored.setBody(body);
            stored.setBodyStored(true);
        }

        try {
            Long updated = redisTemplate.execute(completeScript, Collections.singletonList(lock.getRedisKey()),
                    lock.getToken(), objectMapper.writeValueAsString(stored),
                    String.valueOf(properties.getTtl().toMillis()));
            if(updated == null || updated == 0) {
                log.warn("Idempotency claim expired before the response could be stored");
            }
        }
        catch(RuntimeException exception) {
            // The request already happened; the claim expires on its own after lock-ttl.
            log.warn("Could not store idempotent response: {}", exception.getMessage());
        }
    }

    /** Gives the key back, so the client can retry with it. */
    public void release(IdempotencyLock lock) {
        try {
            redisTemplate.execute(releaseScript, Collections.singletonList(lock.getRedisKey()), lock.getToken());
        }
        catch(RuntimeException exception) {
            log.warn("Could not release idempotency claim: {}", exception.getMessage());
        }
    }

    private static String idempotencyKey(HttpServletRequest request) {
        List<String> values = Collections.list(request.getHeaders(HEADER));
        if(values.isEmpty()) {
            throw new GatewayPolicyException(HttpStatus.BAD_REQUEST,
                    "This route requires an Idempotency-Key header on POST requests", "IDEMPOTENCY_KEY_MISSING");
        }
        if(values.size() > 1 || !KEY_FORMAT.matcher(values.get(0)).matches()) {
            throw new GatewayPolicyException(HttpStatus.BAD_REQUEST,
                    "Idempotency-Key must be a single value of 1-255 visible ASCII characters",
                    "IDEMPOTENCY_KEY_INVALID");
        }
        return values.get(0);
    }

    static String fingerprint(String method, String path, String query, byte[] body) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update((method + "\n" + path + "?" + (query == null ? "" : query) + "\n")
                    .getBytes(StandardCharsets.UTF_8));
            digest.update(body);
            return HexFormat.of().formatHex(digest.digest());
        }
        catch(NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    private static String sha256Hex(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        }
        catch(NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    private static GatewayPolicyException unavailable() {
        return new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE,
                "Idempotency checks are temporarily unavailable", "POLICY_UNAVAILABLE");
    }
}
