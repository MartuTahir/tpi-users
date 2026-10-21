package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsAcceptance;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsAcceptanceRepository;
import org.springframework.stereotype.Component;

/**
 * Writes the ACCEPTED entry of the terms log (DEC-T13) for an account that
 * accepted a version while signing up. Call it in the transaction that saves
 * the account, so both exist together or not at all.
 */
@Component
public class TermsAcceptanceRecorder {

    /** The event log. */
    private final TermsAcceptanceRepository acceptances;

    /**
     * @param acceptanceRepository the event log
     */
    public TermsAcceptanceRecorder(TermsAcceptanceRepository acceptanceRepository) {
        this.acceptances = acceptanceRepository;
    }

    /**
     * Logs the acceptance a new account carries, at the instant the account
     * recorded it. An account with no accepted version logs nothing (DEC-T08).
     *
     * @param user the account just created, holding its accepted version
     */
    public void recordSignUp(User user) {
        String versionCode = user.getAcceptedTermsVersion();
        if (versionCode == null) {
            return;
        }
        acceptances.save(TermsAcceptance.accepted(
                user.getId(), versionCode, user.getTermsAcceptedAt()));
    }
}
