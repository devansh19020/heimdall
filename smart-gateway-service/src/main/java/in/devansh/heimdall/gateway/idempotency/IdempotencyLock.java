package in.devansh.heimdall.gateway.idempotency;

import lombok.AllArgsConstructor;
import lombok.Getter;

/** Proof that this request claimed an idempotency key: only its holder may complete or release it. */
@Getter
@AllArgsConstructor
public class IdempotencyLock {

    private final String redisKey;
    private final String token;
}
