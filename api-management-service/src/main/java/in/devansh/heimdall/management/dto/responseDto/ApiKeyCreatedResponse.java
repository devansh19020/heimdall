package in.devansh.heimdall.management.dto.responseDto;

import lombok.AllArgsConstructor;
import lombok.Getter;

/** Returned only by key creation: the only time the key itself is ever shown. */
@Getter
@AllArgsConstructor
public class ApiKeyCreatedResponse {

    private String key;
    private ApiKeyResponse apiKey;
}
