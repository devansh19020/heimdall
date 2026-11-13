package in.devansh.heimdall.gateway.proxy;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.net.http.HttpHeaders;

/** What the target answered, with the body fully read (bounded by gateway.proxy.max-response-bytes). */
@Getter
@AllArgsConstructor
public class TargetResponse {

    private final int status;
    private final HttpHeaders headers;
    private final byte[] body;
}
