package in.devansh.heimdall.management.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import in.devansh.heimdall.management.dto.responseDto.GatewayApiKeyResponse;
import in.devansh.heimdall.management.service.ApiKeyService;

@RestController
@RequestMapping("/api/gateway/api-keys")
public class GatewayApiKeyController {

    private final ApiKeyService apiKeyService;

    public GatewayApiKeyController(ApiKeyService apiKeyService) {
        this.apiKeyService = apiKeyService;
    }

    @GetMapping
    public ResponseEntity<List<GatewayApiKeyResponse>> getActiveApiKeys() {
        return ResponseEntity.ok(apiKeyService.findAllActiveForGateway());
    }
}
