package in.devansh.heimdall.gateway.idempotency;

import lombok.Getter;

/** Either the request claimed its key and should be forwarded, or a stored response is replayed. */
@Getter
public class IdempotencyDecision {

    private final IdempotencyLock lock;
    private final StoredResponse replay;

    private IdempotencyDecision(IdempotencyLock lock, StoredResponse replay) {
        this.lock = lock;
        this.replay = replay;
    }

    public static IdempotencyDecision proceed(IdempotencyLock lock) {
        return new IdempotencyDecision(lock, null);
    }

    public static IdempotencyDecision replay(StoredResponse response) {
        return new IdempotencyDecision(null, response);
    }

    public boolean isReplay() {
        return replay != null;
    }
}
