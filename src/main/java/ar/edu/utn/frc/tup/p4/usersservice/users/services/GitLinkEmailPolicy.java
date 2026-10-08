package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderIdentity;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;

import java.util.Locale;

/**
 * DEC-52: a STUDENT's GitHub account must prove it belongs to the person who
 * is linking it, by carrying the platform account e-mail as its primary
 * verified address. Trim and case are normalized before the comparison;
 * anything else (aliases, dots, plus tags) stays literal. Non-STUDENT accounts
 * and existing links are out of scope, and the rule is disabled with
 * {@code users.git-providers.require-email-match=false}.
 */
final class GitLinkEmailPolicy {

    /** Whether the rule is enforced at all. */
    private final boolean enabled;

    /**
     * @param enforced whether the e-mail match is enforced
     */
    GitLinkEmailPolicy(boolean enforced) {
        this.enabled = enforced;
    }

    /**
     * Refuses the link when the provider e-mail differs from the account e-mail.
     *
     * @param user account performing the link
     * @param provider provider being linked
     * @param identity provider identity with its verified e-mail
     */
    void assertMatches(User user, GitProvider provider, GitProviderIdentity identity) {
        if (provider != GitProvider.GITHUB || !enabled || user.getRole() != Role.STUDENT) {
            return;
        }
        if (!normalize(user.getEmail()).equals(normalize(identity.authorEmail()))) {
            throw ApiException.emailMismatch(provider, identity.username(),
                    identity.authorEmail(), user.getEmail());
        }
    }

    private static String normalize(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }
}
