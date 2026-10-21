package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data repository for {@link EmailWhitelist} rows.
 *
 * <p>Only active rows ({@code deletedAt IS NULL}) are queried, preserving the
 * uniqueness contract required by non-negotiable 6.
 */
// Javadoc kept whole: it carries either one @param per dependency or the
// decision behind the endpoint, and six lines do not fit it.
@SuppressWarnings("PMD.CommentSize")
public interface EmailWhitelistRepository extends JpaRepository<EmailWhitelist, UUID>, JpaSpecificationExecutor<EmailWhitelist> {

    /**
 * Checks whether an active whitelist row exists for the given e-mail.
 *
 * @param email the e-mail address to look up.
 * @return {@code true} when an active row matches, {@code false} otherwise.
 * @param organizationId the organization identifier that scopes the operation.
 */
    boolean existsByOrganizationIdAndEmailAndDeletedAtIsNull(UUID organizationId, String email);

    /**
     * Finds an active whitelist entry for an address inside one organization.
     * @param organizationId organization identifier
     * @param email normalized email address
     * @return the active entry, if one exists
     */
    Optional<EmailWhitelist> findByOrganizationIdAndEmailAndDeletedAtIsNull(UUID organizationId, String email);

    /**
 * Checks whether an active whitelist row exists for the given e-mail and role.
 *
 * @param email the e-mail address to look up.
 * @param role  the role to match against the row.
 * @return {@code true} when an active row matches both fields, {@code false} otherwise.
 * @param organizationId the organization identifier that scopes the operation.
 */
    boolean existsByOrganizationIdAndEmailAndRoleAndDeletedAtIsNull(UUID organizationId, String email, Role role);

    /**
 * Finds an active whitelist row by id, excluding already-removed rows so
 * that removing an already-removed entry is treated as not found instead
 * of silently reapplying the removal.
 *
 * @param id the id of the entry to look up.
 * @return the active row, or empty if it does not exist or was removed.
 */
    Optional<EmailWhitelist> findByIdAndDeletedAtIsNull(UUID id);

    /**
 * Lists every active whitelist row.
 *
 * @return all rows with {@code deletedAt IS NULL}, in no guaranteed order.
 */
    List<EmailWhitelist> findAllByDeletedAtIsNull();

    /**
 * Lists active rows only in the requested organization, or platform when null.
 * @param organizationId the organization identifier that scopes the operation.
 * @return active whitelist entries in the requested organization scope
 */
    List<EmailWhitelist> findAllByOrganizationIdAndDeletedAtIsNull(UUID organizationId);

    /**
 * Pages active rows only in the requested organization.
 * @param organizationId the organization identifier that scopes the operation.
 * @param pageable the page and size requested by the caller.
 * @return the requested page of active whitelist entries
 */
    Page<EmailWhitelist> findAllByOrganizationIdAndDeletedAtIsNull(UUID organizationId, Pageable pageable);

    /**
 * Retrieves one database page of active whitelist rows.
 *
 * @param pageable page bounds and deterministic ordering
 * @return the page and totals, excluding soft-deleted rows
 */
    Page<EmailWhitelist> findAllByDeletedAtIsNull(Pageable pageable);

    /**
 * @param roles roles visible to the actor
 * @param pageable page bounds and ordering
 * @return active whitelist rows matching one of the roles
 */
    Page<EmailWhitelist> findAllByRoleInAndDeletedAtIsNull(Collection<Role> roles, Pageable pageable);

    /**
 * Lists active rows for selected roles within the requested organization.
     * @param organizationId the organization identifier that scopes the operation.
     * @param roles the roles assigned to the account.
     * @param pageable the page and size requested by the caller.
     * @return the matching whitelist entries in the requested page.
 */
    Page<EmailWhitelist> findAllByOrganizationIdAndRoleInAndDeletedAtIsNull(
            UUID organizationId, Collection<Role> roles, Pageable pageable);

    /**
 * Batch lookup of active whitelisted emails through the generated column.
 *
 * @param emails non-empty collection of normalized emails
 * @return active whitelisted emails matching any of the supplied emails
 * @param organizationId the organization identifier that scopes the operation.
 */
    @Query(value = "select active_email from email_whitelist where active_email in (:emails) "
            + "and ((:organizationId is null and organization_id is null) "
            + "or organization_id = :organizationId)", nativeQuery = true)
    List<String> findActiveEmailsIn(@Param("organizationId") String organizationId,
                                    @Param("emails") Collection<String> emails);
}
