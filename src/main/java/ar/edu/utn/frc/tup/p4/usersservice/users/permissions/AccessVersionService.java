package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.AccountAccessVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.AccountAccessVersionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Collection;
import java.util.UUID;

/**
 * Keeps the version of the effective permissions of each account. Callers
 * advance it inside the same transaction as the change, so a rollback leaves
 * it alone.
 */
@Service
public class AccessVersionService {

    /** Persistence of the versions. */
    private final AccountAccessVersionRepository versions;

    /** Source of the change instant. */
    private final Clock clock;

    /**
     * Creates the service.
     *
     * @param versionRepository persistence of the versions
     * @param timeSource source of the change instant
     */
    public AccessVersionService(AccountAccessVersionRepository versionRepository, Clock timeSource) {
        this.versions = versionRepository;
        this.clock = timeSource;
    }

    /**
     * Reads the version of an account.
     *
     * @param userId the account
     * @return its version, zero when it never changed
     */
    @Transactional(readOnly = true)
    public long current(UUID userId) {
        return versions.findById(userId).map(AccountAccessVersion::getVersion).orElse(0L);
    }

    /**
     * Advances the version of every given account by one.
     *
     * @param userIds the accounts whose effective result changed
     */
    @Transactional
    public void advance(Collection<UUID> userIds) {
        for (UUID userId : userIds) {
            AccountAccessVersion version = versions.findForUpdate(userId)
                    .orElseGet(() -> versions.saveAndFlush(AccountAccessVersion.start(userId, clock.instant())));
            version.advance(clock.instant());
            versions.save(version);
        }
    }
}
