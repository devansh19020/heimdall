package in.devansh.heimdall.gateway.idempotency;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A target response kept for replay. The body is null when it was too large to store. */
@Getter
@Setter
@NoArgsConstructor
public class StoredResponse {

    private int status;
    private Map<String, List<String>> headers = new LinkedHashMap<String, List<String>>();
    private byte[] body;
    private boolean bodyStored;
}
