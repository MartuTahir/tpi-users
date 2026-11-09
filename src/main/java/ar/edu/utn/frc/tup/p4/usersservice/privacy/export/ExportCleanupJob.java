package ar.edu.utn.frc.tup.p4.usersservice.privacy.export;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Deletes the access exports after their 7 days. */
@Component
public class ExportCleanupJob {

    /** Export service. */
    private final AccessExportService exports;

    /** @param exportService export service */
    public ExportCleanupJob(AccessExportService exportService) {
        this.exports = exportService;
    }

    /** Runs the cleanup. */
    @Scheduled(initialDelayString = "${users.privacy.exports.cleanup-initial-delay:PT15M}",
            fixedDelayString = "${users.privacy.exports.cleanup-delay:PT1H}")
    public void run() {
        exports.deleteExpired();
    }
}
