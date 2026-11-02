package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LegalSettings;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.LegalSettingsRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads and updates the single {@link LegalSettings} row. Platform only
 * (DEC-T07).
 */
@Service
public class LegalSettingsService {

    /** Persistence for the single settings row. */
    private final LegalSettingsRepository repo;

    /**
     * @param settingsRepository persistence for the single settings row
     */
    public LegalSettingsService(LegalSettingsRepository settingsRepository) {
        this.repo = settingsRepository;
    }

    /**
     * @return the current settings
     */
    @Transactional(readOnly = true)
    public LegalSettings current() {
        return repo.findById(LegalSettings.SINGLETON_ID)
                .orElseThrow(() -> new IllegalStateException("legal_settings row is missing"));
    }

    /**
     * Changes the configured cooldown and fallback locale (DEC-T05/T16).
     *
     * @param minDaysBetweenVersions the new cooldown, in days
     * @param fallbackLocale the new fallback locale
     */
    @Transactional
    public void update(int minDaysBetweenVersions, String fallbackLocale) {
        LegalSettings settings = repo.getForUpdate();
        settings.changeMinDaysBetweenVersions(minDaysBetweenVersions);
        settings.changeFallbackLocale(fallbackLocale);
    }
}
