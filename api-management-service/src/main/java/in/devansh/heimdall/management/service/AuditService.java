package in.devansh.heimdall.management.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import in.devansh.heimdall.management.audit.AuditEntry;
import in.devansh.heimdall.management.dto.responseDto.AuditRecordResponse;
import in.devansh.heimdall.management.entity.ControlPlaneAuditRecord;
import in.devansh.heimdall.management.repository.ControlPlaneAuditRecordRepository;
import in.devansh.heimdall.management.repository.OrganizationRepository;

/** Stores audit entries. Called by AuditAspect; services annotate methods with @Audited instead. */
@Service
public class AuditService {

    private final ControlPlaneAuditRecordRepository auditRecordRepository;
    private final OrganizationRepository organizationRepository;

    public AuditService(ControlPlaneAuditRecordRepository auditRecordRepository,
                        OrganizationRepository organizationRepository) {
        this.auditRecordRepository = auditRecordRepository;
        this.organizationRepository = organizationRepository;
    }

    /** Joins the caller's transaction, so the entry commits or rolls back with the change. */
    @Transactional
    public void record(AuditEntry entry) {
        auditRecordRepository.save(toRecord(entry, entry.getOrganizationId()));
    }

    /** For failures, after the failed transaction is over. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordInNewTransaction(AuditEntry entry) {
        // A failure may name an organization that doesn't exist (a bad id in the URL).
        Long organizationId = entry.getOrganizationId();
        if(organizationId != null && !organizationRepository.existsById(organizationId)) {
            organizationId = null;
        }
        auditRecordRepository.save(toRecord(entry, organizationId));
    }

    @Transactional(readOnly = true)
    public List<AuditRecordResponse> findRecent(Long organizationId, boolean platformOnly) {
        List<ControlPlaneAuditRecord> records;
        if(platformOnly) {
            records = auditRecordRepository.findTop500ByOrganizationIsNullOrderByCreatedAtDesc();
        }
        else if(organizationId != null) {
            records = auditRecordRepository.findTop500ByOrganizationIdOrderByCreatedAtDesc(organizationId);
        }
        else {
            records = auditRecordRepository.findTop500ByOrderByCreatedAtDesc();
        }

        List<AuditRecordResponse> response = new ArrayList<AuditRecordResponse>();
        for(ControlPlaneAuditRecord record : records) {
            response.add(AuditRecordResponse.from(record));
        }
        return response;
    }

    private ControlPlaneAuditRecord toRecord(AuditEntry entry, Long organizationId) {
        ControlPlaneAuditRecord record = new ControlPlaneAuditRecord();
        record.setOrganization(organizationId == null ? null : organizationRepository.getReferenceById(organizationId));
        record.setActor(truncate(entry.getActor(), 100));
        record.setAction(truncate(entry.getAction(), 100));
        record.setResourceType(truncate(entry.getResourceType(), 100));
        record.setResourceId(truncate(entry.getResourceId(), 100));
        record.setCorrelationId(truncate(entry.getCorrelationId(), 100));
        record.setDurationMs(entry.getDurationMs());
        record.setResult(entry.getResult());
        record.setDetails(truncate(entry.getDetails(), 2000));
        record.setCreatedAt(LocalDateTime.now());
        return record;
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
