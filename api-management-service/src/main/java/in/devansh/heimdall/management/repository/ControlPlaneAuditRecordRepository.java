package in.devansh.heimdall.management.repository;

import in.devansh.heimdall.management.entity.ControlPlaneAuditRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ControlPlaneAuditRecordRepository extends JpaRepository<ControlPlaneAuditRecord, Long> {

    List<ControlPlaneAuditRecord> findAllByOrganizationIdOrderByCreatedAtDesc(Long organizationId);

    List<ControlPlaneAuditRecord> findTop500ByOrderByCreatedAtDesc();

    List<ControlPlaneAuditRecord> findTop500ByOrganizationIdOrderByCreatedAtDesc(Long organizationId);

    /** Entries tied to no organization: platform users' actions and failed sign-ins. */
    List<ControlPlaneAuditRecord> findTop500ByOrganizationIsNullOrderByCreatedAtDesc();
}