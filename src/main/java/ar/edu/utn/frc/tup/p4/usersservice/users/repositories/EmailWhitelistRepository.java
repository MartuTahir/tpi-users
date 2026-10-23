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
     */
    boolean existsByEmailAndDeletedAtIsNull(String email);

    /**
     * Checks whether an active whitelist row exists for the given e-mail and role.
     *
     * @param email the e-mail address to look up.
     * @param role  the role to match against the row.
     * @return {@code true} when an active row matches both fields, {@code false} otherwise.
     */
    boolean existsByEmailAndRoleAndDeletedAtIsNull(String email, Role role);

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
     * Batch lookup of active whitelisted emails through the generated column.
     *
     * @param emails non-empty collection of normalized emails
     * @return active whitelisted emails matching any of the supplied emails
     */
    @Query(value = "select active_email from email_whitelist where active_email in (:emails)", nativeQuery = true)
    List<String> findActiveEmailsIn(@Param("emails") Collection<String> emails);
}
