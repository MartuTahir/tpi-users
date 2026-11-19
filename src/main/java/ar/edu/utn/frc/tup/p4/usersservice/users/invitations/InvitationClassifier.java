package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Applies the shared contract's classification table. The repository query
 * that feeds it has NO deleted-at filter: deactivated accounts must be SEEN
 * (they are SKIPPED, not invisible), while a re-registered address must
 * resolve to its live row. When an e-mail has several rows, the newest one
 * wins ({@code createdAt} descending, ties broken by id).
 */
@SuppressWarnings("PMD.AtLeastOneConstructor") // Stateless: nothing to initialise.
@Component
public class InvitationClassifier {

    /**
     * @param account the newest account for the e-mail, or {@code null} when
     *                no account has ever used it
     * @return the classification the contract assigns to that account
     */
    public InvitationClassification classify(User account) {
        if (account == null) {
            return InvitationClassification.of(InvitationKind.NEW);
        }
        // Deactivated (and therefore logically deleted) beats the role rule:
        // a deactivated professor is still a closed account, not a live one.
        if (isDeactivated(account)) {
            return InvitationClassification.skipped(InvitationSkipReason.DEACTIVATED);
        }
        if (account.getRole() != Role.STUDENT) {
            return InvitationClassification.skipped(InvitationSkipReason.NOT_A_STUDENT);
        }
        return switch (account.getAccountStatus()) {
            case ACTIVE -> InvitationClassification.of(InvitationKind.EXISTING);
            case PENDING_EMAIL, PENDING_COURSE -> InvitationClassification.of(InvitationKind.RESUME);
            case SUSPENDED -> InvitationClassification.skipped(InvitationSkipReason.DEACTIVATED);
            // Unreachable: DEACTIVATED already returned above. Kept so the
            // switch stays exhaustive even if the enum grows.
            case DEACTIVATED -> InvitationClassification.skipped(InvitationSkipReason.DEACTIVATED);
        };
    }

    /**
     * Groups the rows of one batch by normalized e-mail, keeping the newest
     * row of each. The caller decides which e-mails are invited; this method
     * only resolves "which row is the person today".
     *
     * @param rows rows found for the batch, deactivated ones included
     * @return newest row per normalized e-mail
     */
    public Map<String, User> latestByEmail(List<User> rows) {
        Map<String, User> latest = new HashMap<>();
        for (User row : rows) {
            latest.merge(row.getEmail().toLowerCase(Locale.ROOT), row, InvitationClassifier::newest);
        }
        return latest;
    }

    /**
     * @param account an account row
     * @return whether the account is logically deleted, deactivated, or suspended
     */
    public static boolean isDeactivated(User account) {
        return account.getDeletedAt() != null || account.getAccountStatus() == AccountStatus.DEACTIVATED
                || account.getAccountStatus() == AccountStatus.SUSPENDED;
    }

    private static User newest(User left, User right) {
        int byCreatedAt = left.getCreatedAt().compareTo(right.getCreatedAt());
        if (byCreatedAt != 0) {
            return byCreatedAt > 0 ? left : right;
        }
        // A stable tie-break: both rows share createdAt, so the id decides,
        // never the order the database happened to return.
        return compareIds(left.getId(), right.getId()) >= 0 ? left : right;
    }

    private static int compareIds(UUID left, UUID right) {
        return left.compareTo(right);
    }
}
