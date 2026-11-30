package in.devansh.heimdall.management.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import in.devansh.heimdall.management.dto.responseDto.AuditRecordResponse;
import in.devansh.heimdall.management.service.AuditService;

@RestController
@RequestMapping("/api/platform/audit-records")
public class PlatformAuditController {

    private final AuditService auditService;

    public PlatformAuditController(AuditService auditService) {
        this.auditService = auditService;
    }

    /**
     * The 500 most recent entries. organizationId narrows them to one organization;
     * scope=platform to the entries tied to no organization (platform actions, failed sign-ins).
     */
    @GetMapping
    public ResponseEntity<List<AuditRecordResponse>> findRecent(
            @RequestParam(required = false) Long organizationId,
            @RequestParam(required = false) String scope) {
        return ResponseEntity.ok(auditService.findRecent(organizationId, "platform".equals(scope)));
    }
}
