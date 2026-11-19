package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.stereotype.Component;

import java.util.Locale;

/** Validates backup and Google addresses; any domain is accepted. */
@Component
@SuppressWarnings("PMD.AtLeastOneConstructor")
public class SecondaryEmailDomainPolicy {

    /**
     * Rejects a backup address that is missing or equal to the account's main address.
     *
     * @param email backup address to validate
     * @param accountEmail primary address of the same account
     */
    public void reject(String email, String accountEmail) {
        if (email == null || email.isBlank()) {
            throw ApiException.institutionalEmail();
        }
        if (accountEmail != null
                && email.trim().toLowerCase(Locale.ROOT).equals(accountEmail.trim().toLowerCase(Locale.ROOT))) {
            throw ApiException.sameAsMainEmail();
        }
    }

    /**
     * Rejects a social address that is missing. Any domain is accepted.
     *
     * @param email social address to validate
     */
    public void rejectForGoogle(String email) {
        if (email == null || email.isBlank()) {
            throw ApiException.institutionalEmail();
        }
    }
}
