package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.InvitationPeekResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * The public invitation endpoints that prepare an account (peek, register,
 * avatar upload, OTP). It re-classifies the account when the link is opened
 * (contract rule 3), so the photo and the next step never come from a stale
 * snapshot.
 */
@SuppressWarnings("PMD.CommentSize") // Constructor @param tags push past the cap.
@Service
public class InvitationFlowService {

    /** The front should open the registration form. */
    private static final String STEP_REGISTER = "REGISTER";

    /** The front should open the 6-digit code screen. */
    private static final String STEP_OTP = "OTP";

    /** The front should open the course-code screen. */
    private static final String STEP_REDEEM = "REDEEM";

    /** Token state and counters in Redis. */
    private final InvitationTokenService tokens;

    /** Account rows, deactivated ones included for re-classification. */
    private final UserRepository repo;

    /** Newest-row rule of the classification table. */
    private final InvitationClassifier classifier;

    /**
     * @param invitationTokenService token state in Redis
     * @param userRepository account rows
     * @param invitationClassifier newest-row classification
     */
    public InvitationFlowService(InvitationTokenService invitationTokenService,
                                 UserRepository userRepository,
                                 InvitationClassifier invitationClassifier) {
        this.tokens = invitationTokenService;
        this.repo = userRepository;
        this.classifier = invitationClassifier;
    }

    /**
     * Reads a link without consuming it, so opening the page (or a mail
     * scanner visiting it) does not burn the invitation. The account is
     * re-classified: the answer is a photo of the present, not of the batch.
     *
     * @param token the plaintext token from the link
     * @return what the page must show and which screen comes next
     */
    public InvitationPeekResponse peek(String token) {
        InvitationTokenState state = tokens.peek(token).orElseThrow(ApiException::invalidInvitation);
        User account = newestAccount(state.email());
        if (account == null) {
            return peek(state, InvitationKind.NEW, STEP_REGISTER);
        }
        if (InvitationClassifier.isDeactivated(account) || account.getRole() != Role.STUDENT) {
            // A closed account is never invited back and never re-created.
            throw ApiException.invalidInvitation();
        }
        return switch (account.getAccountStatus()) {
            case ACTIVE -> peek(state, InvitationKind.EXISTING, STEP_REDEEM);
            case PENDING_EMAIL -> peek(state, InvitationKind.RESUME, STEP_OTP);
            case PENDING_COURSE -> peek(state, InvitationKind.RESUME, STEP_REDEEM);
            // Unreachable: newestAccount resolves the newest row and the guard
            // above catches DEACTIVATED; kept so the switch stays exhaustive.
            case DEACTIVATED -> throw ApiException.invalidInvitation();
        };
    }

    private InvitationPeekResponse peek(InvitationTokenState state, InvitationKind kind, String nextStep) {
        return new InvitationPeekResponse(kind.name(), state.email(), state.courseName(), nextStep);
    }

    /**
     * The newest row that ever used the e-mail, deactivated included, so the
     * classification table sees the person as they are today.
     *
     * @param email normalized e-mail the link was sent to
     * @return the newest row, or {@code null} when the address is unknown
     */
    private User newestAccount(String email) {
        Map<String, User> rows = classifier.latestByEmail(repo.findByEmailIn(List.of(email)));
        return rows.get(email);
    }
}
