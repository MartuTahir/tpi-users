package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GitLinkSettingResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PlatformSettings;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PlatformSettingsRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Reads and changes the platform settings. The audit listener records who
 * changed what, so nothing here has to.
 */
@Service
public class PlatformSettingsService {

    /** What a read answers if the row is missing: today's behavior, a link is required. */
    private static final boolean DEFAULT_REQUIRED = true;

    /** Stores the single settings row. */
    private final PlatformSettingsRepository repo;

    /** Resolves the author of the last write to a name an ADMIN can read. */
    private final UserRepository users;

    /**
     * Creates the service with its repositories.
     *
     * @param repository the settings repository
     * @param userRepository the user repository
     */
    public PlatformSettingsService(PlatformSettingsRepository repository, UserRepository userRepository) {
        this.repo = repository;
        this.users = userRepository;
    }

    /**
     * Returns the stored git-link switch.
     *
     * @return whether an ADMIN currently requires students to link a Git provider
     */
    @Transactional(readOnly = true)
    public boolean gitLinkRequired() {
        return repo.findById(PlatformSettings.ID).map(PlatformSettings::isGitLinkRequired).orElse(DEFAULT_REQUIRED);
    }

    /**
     * Returns the git-link switch with the instant and author of its last write.
     *
     * @return the stored state
     */
    @Transactional(readOnly = true)
    public GitLinkSettingResponse gitLink() {
        return repo.findById(PlatformSettings.ID).map(this::view)
                .orElseGet(() -> new GitLinkSettingResponse(DEFAULT_REQUIRED, null, null, null));
    }

    /**
     * Changes the git-link switch, creating the row if it is missing. Saving the
     * current value again is not a change and leaves no audit entry.
     *
     * @param required whether students must link a Git provider to finish onboarding
     * @return the stored state after the write
     */
    // The lock failure carries nothing the client needs; the 409 is the whole answer.
    @SuppressWarnings("PMD.PreserveStackTrace")
    @Transactional
    public GitLinkSettingResponse changeGitLinkRequired(boolean required) {
        // A missing row is recreated so an ADMIN can repair it through the API.
        PlatformSettings row = repo.findById(PlatformSettings.ID).orElseGet(PlatformSettings::create);
        row.setGitLinkRequired(required);
        // Flush: the audit listener stamps the actor and instant on flush.
        try {
            return view(repo.saveAndFlush(row));
        } catch (ObjectOptimisticLockingFailureException e) {
            throw ApiException.settingChangeConflict();
        }
    }

    private GitLinkSettingResponse view(PlatformSettings row) {
        UUID author = row.getLastUpdatedUser();
        // A deleted ADMIN still wrote the value, so the lookup ignores soft deletion.
        String name = author == null ? null : users.findById(author)
                .map(u -> UserBatchService.composeFullName(u.getFirstNames(), u.getLastNames()))
                .filter(n -> !n.isBlank())
                .orElse(null);
        return new GitLinkSettingResponse(row.isGitLinkRequired(), row.getUpdatedAt(), author, name);
    }
}
