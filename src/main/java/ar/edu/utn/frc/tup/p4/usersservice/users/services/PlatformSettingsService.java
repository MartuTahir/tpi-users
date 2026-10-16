package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PlatformSettings;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PlatformSettingsRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads and changes the platform settings. The audit listener records who
 * changed what, so nothing here has to.
 */
@Service
public class PlatformSettingsService {

    /** Stores the single settings row. */
    private final PlatformSettingsRepository repo;

    /**
     * Creates the service with its repository.
     *
     * @param repository the settings repository
     */
    public PlatformSettingsService(PlatformSettingsRepository repository) {
        this.repo = repository;
    }

    /**
     * Returns the stored git-link switch.
     *
     * @return whether an ADMIN currently requires students to link a Git provider
     */
    @Transactional(readOnly = true)
    public boolean gitLinkRequired() {
        return row().isGitLinkRequired();
    }

    /**
     * Changes the git-link switch. Saving the current value again is not a change
     * and leaves no audit entry.
     *
     * @param required whether students must link a Git provider to finish onboarding
     */
    @Transactional
    public void setGitLinkRequired(boolean required) {
        row().setGitLinkRequired(required);
    }

    private PlatformSettings row() {
        return repo.findById(PlatformSettings.ID)
                .orElseThrow(() -> new IllegalStateException("platform_settings row is missing"));
    }
}
