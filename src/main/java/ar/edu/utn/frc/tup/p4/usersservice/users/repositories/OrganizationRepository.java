package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

/** Persistence for organization identity and brand settings. */
public interface OrganizationRepository extends JpaRepository<Organization, UUID> {

    /** Looks up an organization by its public slug. */
    Optional<Organization> findBySlug(String slug);

    /** Looks up an active organization by its public slug. */
    Optional<Organization> findBySlugAndStatus(String slug, Organization.Status status);
}
