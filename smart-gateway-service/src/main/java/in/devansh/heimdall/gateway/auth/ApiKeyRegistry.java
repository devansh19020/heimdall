package in.devansh.heimdall.gateway.auth;

import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import in.devansh.heimdall.gateway.dto.GatewayApiKey;

/** The active API keys, by public prefix. Swapped as a whole on every configuration reload. */
@Component
public class ApiKeyRegistry {

    private final AtomicReference<Map<String, GatewayApiKey>> keys =
            new AtomicReference<Map<String, GatewayApiKey>>(Collections.<String, GatewayApiKey>emptyMap());

    public void replaceAll(List<GatewayApiKey> apiKeys) {
        Map<String, GatewayApiKey> byPrefix = new HashMap<String, GatewayApiKey>();
        for(GatewayApiKey apiKey : apiKeys) {
            if(apiKey.getKeyPrefix() != null && apiKey.getKeyHash() != null) {
                byPrefix.put(apiKey.getKeyPrefix(), apiKey);
            }
        }
        keys.set(Collections.unmodifiableMap(byPrefix));
    }

    public GatewayApiKey find(String prefix) {
        return keys.get().get(prefix);
    }

    public int size() {
        return keys.get().size();
    }
}
