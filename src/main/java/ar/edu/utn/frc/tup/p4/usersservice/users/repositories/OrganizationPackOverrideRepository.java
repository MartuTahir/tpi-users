package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.OrganizationPackOverride;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Per-organization overrides of SYSTEM packs. */
public interface OrganizationPackOverrideRepository extends JpaRepository<OrganizationPackOverride, UUID> {

    /**
     * Finds the override one organization has on one system pack.
     *
     * @param organizationId the organization
     * @param packId the system pack
     * @return the override, if the organization customized the pack
     */
    Optional<OrganizationPackOverride> findByOrganizationIdAndPackId(UUID organizationId, UUID packId);

    /**
     * Finds the overrides one organization has on several system packs.
     *
     * @param organizationId the organization
     * @param packIds the system packs
     * @return the overrides that exist
     */
    List<OrganizationPackOverride> findByOrganizationIdAndPackIdIn(UUID organizationId, Collection<UUID> packIds);

    /**
     * Finds every override of one organization.
     *
     * @param organizationId the organization
     * @return its overrides
     */
    List<OrganizationPackOverride> findByOrganizationId(UUID organizationId);
}
