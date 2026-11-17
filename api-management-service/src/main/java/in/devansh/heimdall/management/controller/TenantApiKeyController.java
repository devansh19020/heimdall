package in.devansh.heimdall.management.controller;

import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import in.devansh.heimdall.management.dto.requestDto.ApiKeyRequest;
import in.devansh.heimdall.management.dto.responseDto.ApiKeyCreatedResponse;
import in.devansh.heimdall.management.dto.responseDto.ApiKeyResponse;
import in.devansh.heimdall.management.service.ApiKeyService;

@RestController
@RequestMapping("/api/tenant/api-keys")
public class TenantApiKeyController {

    private final ApiKeyService apiKeyService;

    public TenantApiKeyController(ApiKeyService apiKeyService) {
        this.apiKeyService = apiKeyService;
    }

    @PostMapping
    public ResponseEntity<ApiKeyCreatedResponse> create(@Valid @RequestBody ApiKeyRequest request) {
        // The response carries the key itself: keep it out of every cache.
        return ResponseEntity.status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .body(apiKeyService.create(request));
    }

    @GetMapping
    public ResponseEntity<List<ApiKeyResponse>> findAll() {
        return ResponseEntity.ok(apiKeyService.findAllForTenant());
    }

    /** Revokes the key. The record is kept so audit entries still refer to it. */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> revoke(@PathVariable Long id) {
        apiKeyService.revoke(id);
        return ResponseEntity.noContent().build();
    }
}
