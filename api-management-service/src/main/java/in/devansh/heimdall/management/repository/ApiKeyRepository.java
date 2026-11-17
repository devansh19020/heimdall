package in.devansh.heimdall.management.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

import in.devansh.heimdall.management.entity.ApiKey;
import in.devansh.heimdall.management.entity.OrganizationStatus;

public interface ApiKeyRepository extends JpaRepository<ApiKey, Long> {

    List<ApiKey> findAllByOrganizationIdOrderByCreatedAtDesc(Long organizationId);

    Optional<ApiKey> findByIdAndOrganizationId(Long id, Long organizationId);

    boolean existsByKeyPrefix(String keyPrefix);

    long countByOrganizationIdAndRevokedAtIsNull(Long organizationId);

    List<ApiKey> findAllByRevokedAtIsNullAndOrganizationStatus(OrganizationStatus status);
}
