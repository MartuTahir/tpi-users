package ar.edu.utn.frc.tup.p4.usersservice.users.repositories;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.GitProviderLink;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence for the links between users and external Git providers.
 */
public interface GitProviderLinkRepository extends JpaRepository<GitProviderLink, UUID> {

    /**
     * Lists the active provider links of a user.
     *
     * @param userId the id of the user
     * @return the active links, possibly empty
     */
    List<GitProviderLink> findByUserIdAndDeletedAtIsNull(UUID userId);

    /**
     * Tells whether the user already has an active link for the provider.
     *
     * @param userId the id of the user
     * @param provider the provider to check
     * @return {@code true} when the active link exists
     */
    boolean existsByUserIdAndProviderAndDeletedAtIsNull(UUID userId, GitProvider provider);

    /**
     * DEC-20 rule 5: check-then-act under FOR UPDATE.
     *
     * @param userId the id of the user
     * @param provider the provider of the link
     * @return the locked link, empty when it does not exist
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<GitProviderLink> findByUserIdAndProviderAndDeletedAtIsNull(UUID userId, GitProvider provider);

    /**
     * Read-only active-link lookup without the pessimistic lock used for mutations.
     * @param userId owner of the link
     * @param provider provider to look up
     * @return the active provider link, when present
     */
    Optional<GitProviderLink> findFirstByUserIdAndProviderAndDeletedAtIsNull(UUID userId,
                                                                            GitProvider provider);

    /**
     * Locks the active link that owns the provider account.
     *
     * @param provider the provider of the link
     * @param externalUserId the account id at the provider
     * @return the locked link, empty when it does not exist
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<GitProviderLink> findByOrganizationIdAndProviderAndExternalUserIdAndDeletedAtIsNull(
            UUID organizationId, GitProvider provider, String externalUserId);
}
