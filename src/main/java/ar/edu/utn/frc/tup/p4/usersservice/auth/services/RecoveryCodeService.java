package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.UserRecoveryCode;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.UserRecoveryCodeRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.twofactor.RecoveryCodes;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The recovery codes of a user: issuing a set, spending one and counting what
 * is left. They are stored hashed, so the clear text exists only in the list
 * {@link #issue} returns. Methods join the caller's transaction.
 */
@Service
public class RecoveryCodeService {

    /** Recovery codes in a set. */
    public static final int COUNT = 10;

    /** Recovery codes of users. */
    private final UserRecoveryCodeRepository rows;

    /** Makes and hashes recovery codes. */
    private final RecoveryCodes codes;

    /** Where "now" comes from. */
    private final Clock clock;

    /**
     * Wires the service.
     *
     * @param userRecoveryCodeRepository recovery codes
     * @param recoveryCodes makes and hashes recovery codes
     * @param systemClock where "now" comes from
     */
    public RecoveryCodeService(UserRecoveryCodeRepository userRecoveryCodeRepository, RecoveryCodes recoveryCodes,
                               Clock systemClock) {
        this.rows = userRecoveryCodeRepository;
        this.codes = recoveryCodes;
        this.clock = systemClock;
    }

    /**
     * Retires the unused codes and makes a new set.
     *
     * @param userId the owner
     * @return the new codes in clear, for the only time
     */
    @Transactional
    public List<String> issue(UUID userId) {
        Instant now = clock.instant();
        rows.retireUnused(userId, now);
        List<String> clear = new ArrayList<>(COUNT);
        List<UserRecoveryCode> hashed = new ArrayList<>(COUNT);
        for (int i = 0; i < COUNT; i++) {
            String code = codes.generate();
            clear.add(code);
            hashed.add(UserRecoveryCode.create(userId, codes.hash(code), now));
        }
        rows.saveAll(hashed);
        return clear;
    }

    /**
     * Spends a code. A value that is not shaped like one is refused before it
     * is looked up.
     *
     * @param userId the owner
     * @param code what the user typed
     * @throws ApiException {@code invalid-code} if it is malformed, unknown or used
     */
    @Transactional
    public void accept(UUID userId, String code) {
        if (!codes.looksLikeCode(code) || rows.consume(userId, codes.hash(code), clock.instant()) != 1) {
            throw ApiException.invalidCode();
        }
    }

    /**
     * Retires every unused code, as when TOTP is turned off.
     *
     * @param userId the owner
     * @param when the instant to stamp them with
     */
    @Transactional
    public void retireUnused(UUID userId, Instant when) {
        rows.retireUnused(userId, when);
    }

    /**
     * Counts the codes that can still be used.
     *
     * @param userId the owner
     * @return how many are left
     */
    @Transactional(readOnly = true)
    public long remaining(UUID userId) {
        return rows.countByUserIdAndUsedAtIsNull(userId);
    }
}
