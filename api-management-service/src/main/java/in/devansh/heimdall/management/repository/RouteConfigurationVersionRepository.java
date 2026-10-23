package in.devansh.heimdall.management.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

import in.devansh.heimdall.management.entity.RouteConfigurationVersion;

public interface RouteConfigurationVersionRepository extends JpaRepository<RouteConfigurationVersion, Long> {

    List<RouteConfigurationVersion> findAllByOrganizationIdAndRouteIdOrderByVersionNumberDesc(Long organizationId,
                                                                                              String routeId);

}