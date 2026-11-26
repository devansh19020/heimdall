package in.devansh.heimdall.management.service;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import in.devansh.heimdall.management.audit.Audited;
import in.devansh.heimdall.management.dto.requestDto.OrganizationRequest;
import in.devansh.heimdall.management.dto.requestDto.OrganizationStatusRequest;
import in.devansh.heimdall.management.dto.requestDto.TenantAdminRequest;
import in.devansh.heimdall.management.dto.responseDto.OrganizationResponse;
import in.devansh.heimdall.management.dto.responseDto.TenantAdminResponse;
import in.devansh.heimdall.management.entity.ManagementUser;
import in.devansh.heimdall.management.entity.Organization;
import in.devansh.heimdall.management.entity.OrganizationStatus;
import in.devansh.heimdall.management.entity.Role;
import in.devansh.heimdall.management.exception.ApiException;
import in.devansh.heimdall.management.repository.ManagementUserRepository;
import in.devansh.heimdall.management.repository.OrganizationRepository;
import in.devansh.heimdall.management.repository.RoleRepository;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.List;

import in.devansh.heimdall.management.dto.requestDto.TenantOrganizationRequest;
import in.devansh.heimdall.management.event.GatewayConfigurationEventService;

@Service
public class OrganizationService {

    /** First path segments the gateway serves itself, so no tenant may own them. */
    private static final Set<String> RESERVED_SLUGS =
            new HashSet<String>(Arrays.asList("health", "error", "actuator"));

    private final OrganizationRepository organizationRepository;
    private final ManagementUserRepository managementUserRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final TenantContext tenantContext;
    private final GatewayConfigurationEventService configurationEventService;

    public OrganizationService(OrganizationRepository organizationRepository,
                               ManagementUserRepository managementUserRepository, RoleRepository roleRepository,
                               PasswordEncoder passwordEncoder, TenantContext tenantContext,
                               GatewayConfigurationEventService configurationEventService) {
        this.organizationRepository = organizationRepository;
        this.managementUserRepository = managementUserRepository;
        this.roleRepository = roleRepository;
        this.passwordEncoder = passwordEncoder;
        this.tenantContext = tenantContext;
        this.configurationEventService = configurationEventService;
    }

    @Transactional
    @Audited(action = "CREATE_ORGANIZATION", resourceType = "ORGANIZATION",
            resourceId = "#result?.id ?: #request.slug", organization = "#result?.id",
            details = "'Organization created in PENDING status'")
    public OrganizationResponse create(OrganizationRequest request) {
        if(RESERVED_SLUGS.contains(request.getSlug())) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "slug '" + request.getSlug() + "' is reserved by the gateway");
        }

        checkUnique(request.getName(), request.getSlug(), null);

        Organization organization = new Organization();
        organization.setName(request.getName());
        organization.setSlug(request.getSlug());
        organization.setStatus(OrganizationStatus.PENDING);
        organization.setCreatedAt(LocalDateTime.now());
        organization.setUpdatedAt(LocalDateTime.now());

        organizationRepository.save(organization);

        return OrganizationResponse.from(organization);
    }

    @Transactional(readOnly = true)
    public List<OrganizationResponse> findAll() {
        List<OrganizationResponse> response = new ArrayList<OrganizationResponse>();

        for(Organization organization :
                organizationRepository.findAllByStatusNot(OrganizationStatus.DELETED)) {
            response.add(OrganizationResponse.from(organization));
        }
        return response;
    }

    @Transactional(readOnly = true)
    public OrganizationResponse findById(Long id) {
        return OrganizationResponse.from(getOrganization(id));
    }

    @Transactional
    @Audited(action = "UPDATE_ORGANIZATION", resourceType = "ORGANIZATION", resourceId = "#id",
            organization = "#id", details = "'Organization name updated'")
    public OrganizationResponse update(Long id, OrganizationRequest request) {
        Organization organization = getOrganization(id);

        // Every route's pathPattern starts with /<slug>/, so a slug change would leave the
        // routes under the old prefix, free for another organization to claim.
        if(!organization.getSlug().equals(request.getSlug())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "slug cannot be changed after creation");
        }

        checkUnique(request.getName(), request.getSlug(), id);
        organization.setName(request.getName());
        organization.setUpdatedAt(LocalDateTime.now());

        configurationEventService.publish("ORGANIZATION_UPDATED",
                organization.getId(), null, null);

        return OrganizationResponse.from(organization);
    }

    @Transactional
    @Audited(action = "CHANGE_ORGANIZATION_STATUS", resourceType = "ORGANIZATION", resourceId = "#id",
            organization = "#id", details = "'Status changed to ' + #request.status")
    public OrganizationResponse changeStatus(Long id, OrganizationStatusRequest request) {
        Organization organization = getOrganization(id);

        if(request.getStatus() == OrganizationStatus.DELETED) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Use DELETE to soft-delete an organization");
        }

        organization.setStatus(request.getStatus());
        organization.setUpdatedAt(LocalDateTime.now());

        configurationEventService.publish("ORGANIZATION_" + request.getStatus(),
                organization.getId(), null, null);

        return OrganizationResponse.from(organization);
    }

    @Transactional
    @Audited(action = "DELETE_ORGANIZATION", resourceType = "ORGANIZATION", resourceId = "#id",
            organization = "#id", details = "'Organization soft-deleted'")
    public void delete(Long id) {
        Organization organization = getOrganization(id);
        organization.setStatus(OrganizationStatus.DELETED);
        organization.setDeletedAt(LocalDateTime.now());
        organization.setUpdatedAt(LocalDateTime.now());

        configurationEventService.publish("ORGANIZATION_DELETED",
                organization.getId(), null, null);
    }

    @Transactional
    @Audited(action = "CREATE_TENANT_ADMIN", resourceType = "MANAGEMENT_USER",
            resourceId = "#result?.id ?: #request.username", organization = "#organizationId",
            details = "'Tenant administrator created'")
    public TenantAdminResponse createTenantAdmin(Long organizationId, TenantAdminRequest request) {
        Organization organization = getOrganization(organizationId);

        if(managementUserRepository.findByOrganizationId(organizationId).isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT, "This organization already has a tenant administrator");
        }

        if(managementUserRepository.existsByUsername(request.getUsername())) {
            throw new ApiException(HttpStatus.CONFLICT, "Username already exists");
        }

        Role role = roleRepository.findByName("TENANT_ADMIN")
                .orElseThrow(() -> new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "TENANT_ADMIN role is missing"));

        ManagementUser user = new ManagementUser();
        user.setOrganization(organization);
        user.setRole(role);
        user.setUsername(request.getUsername());
        user.setPasswordHash(passwordEncoder.encode(request.getPassword()));
        user.setEnabled(request.isEnabled());
        user.setCreatedAt(LocalDateTime.now());
        user.setUpdatedAt(LocalDateTime.now());
        managementUserRepository.save(user);

        return TenantAdminResponse.from(user);
    }

    @Transactional(readOnly = true)
    public TenantAdminResponse getTenantAdmin(Long organizationId) {
        return TenantAdminResponse.from(getTenantAdminEntity(organizationId));
    }

    @Transactional
    @Audited(action = "UPDATE_TENANT_ADMIN", resourceType = "MANAGEMENT_USER",
            resourceId = "#result?.id ?: #request.username", organization = "#organizationId",
            details = "'Tenant administrator updated'")
    public TenantAdminResponse updateTenantAdmin(Long organizationId, TenantAdminRequest request) {
        ManagementUser user = getTenantAdminEntity(organizationId);

        if(!user.getUsername().equals(request.getUsername())
                && managementUserRepository.existsByUsername(request.getUsername())) {
            throw new ApiException(HttpStatus.CONFLICT, "Username already exists");
        }

        user.setUsername(request.getUsername());
        user.setPasswordHash(passwordEncoder.encode(request.getPassword()));
        user.setEnabled(request.isEnabled());
        user.setTokenVersion(user.getTokenVersion() + 1); // revoke tokens issued before this change
        user.setUpdatedAt(LocalDateTime.now());

        return TenantAdminResponse.from(user);
    }

    /** Returns the deleted administrator. */
    @Transactional
    @Audited(action = "DELETE_TENANT_ADMIN", resourceType = "MANAGEMENT_USER",
            resourceId = "#result?.id ?: #organizationId", organization = "#organizationId",
            details = "'Tenant administrator deleted'")
    public TenantAdminResponse deleteTenantAdmin(Long organizationId) {
        ManagementUser user = getTenantAdminEntity(organizationId);
        TenantAdminResponse deleted = TenantAdminResponse.from(user);

        managementUserRepository.delete(user);
        return deleted;
    }

    @Transactional(readOnly = true)
    public OrganizationResponse getOwnOrganization() {
        return OrganizationResponse.from(tenantContext.getOrganization());
    }

    @Transactional
    @Audited(action = "UPDATE_OWN_ORGANIZATION", resourceType = "ORGANIZATION", resourceId = "#result?.id",
            details = "'Tenant updated its organization name'")
    public OrganizationResponse updateOwnOrganization(TenantOrganizationRequest request) {
        Organization organization = tenantContext.getOrganization();

        if(!organization.getName().equalsIgnoreCase(request.getName())
                && organizationRepository.existsByNameIgnoreCase(request.getName())) {
            throw new ApiException(HttpStatus.CONFLICT, "Organization name already exists");
        }

        organization.setName(request.getName());
        organization.setUpdatedAt(LocalDateTime.now());

        return OrganizationResponse.from(organization);
    }

    private Organization getOrganization(Long id) {
        return organizationRepository.findByIdAndStatusNot(id, OrganizationStatus.DELETED)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Organization not found"));
    }

    private ManagementUser getTenantAdminEntity(Long organizationId) {
        getOrganization(organizationId);
        return managementUserRepository.findByOrganizationId(organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Tenant administrator not found"));
    }

    private void checkUnique(String name, String slug, Long currentId) {
        if(organizationRepository.existsByNameIgnoreCase(name)) {
            Organization current = currentId == null ?
                    null : organizationRepository.findById(currentId).orElse(null);

            if(current == null || !current.getName().equalsIgnoreCase(name)) {
                throw new ApiException(HttpStatus.CONFLICT, "Organization name already exists");
            }
        }

        if(organizationRepository.existsBySlugIgnoreCase(slug)) {
            Organization current = currentId == null ?
                    null : organizationRepository.findById(currentId).orElse(null);

            if(current == null || !current.getSlug().equalsIgnoreCase(slug)) {
                throw new ApiException(HttpStatus.CONFLICT, "Organization slug already exists");
            }
        }
    }
}