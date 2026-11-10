package in.devansh.heimdall.management.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import in.devansh.heimdall.management.exception.ApiException;

/**
 * Limits failed logins per username and per client IP within a time window.
 *
 * If Redis is unavailable, logins are allowed and a warning is logged. Failing closed
 * here would also lock out the gateway's own service account.
 */
@Service
public class LoginThrottleService {

    private static final Logger log = LoggerFactory.getLogger(LoginThrottleService.class);

    private static final String USER_KEY_PREFIX = "mgmt:login:fail:user:";
    private static final String IP_KEY_PREFIX = "mgmt:login:fail:ip:";

    private final StringRedisTemplate redisTemplate;
    private final DefaultRedisScript<Long> recordFailureScript;
    private final long maxFailuresPerUsername;
    private final long maxFailuresPerIp;
    private final long windowSeconds;

    public LoginThrottleService(StringRedisTemplate redisTemplate,
                                @Value("${security.login.max-failures-per-username}") long maxFailuresPerUsername,
                                @Value("${security.login.max-failures-per-ip}") long maxFailuresPerIp,
                                @Value("${security.login.window-seconds}") long windowSeconds) {
        this.redisTemplate = redisTemplate;
        this.maxFailuresPerUsername = maxFailuresPerUsername;
        this.maxFailuresPerIp = maxFailuresPerIp;
        this.windowSeconds = windowSeconds;

        this.recordFailureScript = new DefaultRedisScript<Long>();
        this.recordFailureScript.setResultType(Long.class);
        this.recordFailureScript.setScriptText(
                "for i, key in ipairs(KEYS) do " +
                        "local current = redis.call('INCR', key); " +
                        "if current == 1 then redis.call('EXPIRE', key, ARGV[1]); end; " +
                        "end; " +
                        "return 1;");
    }

    public void assertAllowed(String username, String clientIp) {
        try {
            List<String> counts = redisTemplate.opsForValue().multiGet(
                    Arrays.asList(userKey(username), ipKey(clientIp)));

            if(counts != null && (count(counts.get(0)) >= maxFailuresPerUsername ||
                    count(counts.get(1)) >= maxFailuresPerIp)) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                        "Too many failed login attempts. Try again later.");
            }
        }
        catch(ApiException exception) {
            throw exception;
        }
        catch(RuntimeException exception) {
            log.warn("Login throttling unavailable, allowing attempt: {}", exception.getMessage());
        }
    }

    public void recordFailure(String username, String clientIp) {
        try {
            redisTemplate.execute(recordFailureScript,
                    Arrays.asList(userKey(username), ipKey(clientIp)), String.valueOf(windowSeconds));
        }
        catch(RuntimeException exception) {
            log.warn("Could not record failed login: {}", exception.getMessage());
        }
    }

    public void recordSuccess(String username) {
        try {
            redisTemplate.delete(userKey(username));
        }
        catch(RuntimeException exception) {
            log.warn("Could not reset failed login counter: {}", exception.getMessage());
        }
    }

    private String userKey(String username) {
        return USER_KEY_PREFIX + username.trim().toLowerCase(Locale.ENGLISH);
    }

    private String ipKey(String clientIp) {
        return IP_KEY_PREFIX + (clientIp == null ? "unknown" : clientIp.replace(':', '_'));
    }

    private long count(String value) {
        if(value == null) {
            return 0;
        }
        try {
            return Long.parseLong(value);
        }
        catch(NumberFormatException exception) {
            return 0;
        }
    }
}
