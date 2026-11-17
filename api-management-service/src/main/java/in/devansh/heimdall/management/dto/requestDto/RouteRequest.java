package in.devansh.heimdall.management.dto.requestDto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import in.devansh.heimdall.management.entity.RouteAuthMode;

@Getter
@Setter
public class RouteRequest {

    @NotBlank
    @Size(max = 100)
    private String routeId;

    @NotBlank
    @Size(max = 200)
    private String name;

    @NotBlank
    @Size(max = 500)
    private String pathPattern;

    @NotBlank
    @Size(max = 1000)
    private String targetBaseUrl;

    @NotBlank
    @Size(max = 500)
    private String targetPathPrefix;

    @Min(1)
    private Integer requestsPerMinute;

    /** The gateway caps timeouts at gateway.proxy.max-response-timeout (60s by default). */
    @NotNull
    @Min(1)
    @Max(60000)
    private Integer responseTimeoutMs;

    private boolean idempotencyEnabled;
    private boolean active;

    @NotEmpty
    private Set<@NotBlank String> allowedMethods
            = new HashSet<String>();

    @NotNull
    private List<@Valid HeaderRuleRequest> headerRules
            = new ArrayList<HeaderRuleRequest>();

    @NotNull
    private RouteAuthMode authMode = RouteAuthMode.NONE;

    /** Scopes an API key must all carry. Only allowed with authMode API_KEY. */
    @NotNull
    @Size(max = 20)
    private Set<@NotNull @Pattern(regexp = ApiKeyRequest.SCOPE_PATTERN,
            message = "must be 1-64 lowercase letters, digits or : . _ -") String> requiredScopes
            = new HashSet<String>();
}