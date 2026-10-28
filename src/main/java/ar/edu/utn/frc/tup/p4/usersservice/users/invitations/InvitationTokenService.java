package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.CourseOriginProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.InvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.TokenHashing;
import ar.edu.utn.frc.tup.p4.usersservice.shared.tx.OnRollback;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Magic-link tokens for course invitations. Lives in {@code users/}, so it
 * reaches Redis ONLY through {@link EphemeralTokenService} (SPEC §5.3 rule U4,
 * enforced by ArchitectureTest). The token is 256 random bits; the store holds
 * its SHA-256, never the plaintext (AGENTS.md rule 7).
 *
 * <p>Redis keys, all namespaced under {@code invit:}:
 * <ul>
 *   <li>{@code invit:token:{sha256}} — the {@link InvitationTokenState} JSON.</li>
 *   <li>{@code invit:index:{courseCohortId}:{email}} — SHA-256 of the live token,
 *       so {@code resend:false} keeps it and {@code resend:true} invalidates it.</li>
 *   <li>{@code invit:attempts:{courseCohortId}:{email}} — wrong-code counter,
 *       deliberately per (cohort, e-mail) so a resend never hands it back.</li>
 *   <li>{@code invit:cohort:{courseCohortId}} — set of live token hashes, so an
 *       ADMIN can revoke a whole cohort without SCAN or KEYS.</li>
 *   <li>{@code invit:mail:{mailEventId}} — SHA-256 of the token the mail request
 *       carries, so a delivery result (E5) finds the link it belongs to without
 *       scanning. It expires with the link.</li>
 * </ul>
 */
// The four key families are one piece of state: keeping them together is what
// makes revocation, rotation and delivery agree.
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass"})
@Service
public class InvitationTokenService {

    /** Logs unreadable stored values; never a token, a hash or an e-mail. */
    private static final Logger LOG = LoggerFactory.getLogger(InvitationTokenService.class);

    /** Key prefix of the token data, namespaced by its SHA-256. */
    private static final String TOKEN_PREFIX = "invit:token:";

    /** Key prefix of the live-token index, per (cohort, e-mail). */
    private static final String INDEX_PREFIX = "invit:index:";

    /** Key prefix of the wrong-code counter, per (cohort, e-mail). */
    private static final String ATTEMPTS_PREFIX = "invit:attempts:";

    /** Key prefix of the persisted trusted organization for one course cohort. */
    private static final String COHORT_ORIGIN_PREFIX = "invit:cohort-origin:";
    /** A cohort's persisted link states may describe only one organization. */
    private static final int MAX_COHORT_ORIGINS = 1;

    /** Key prefix of the revocation set, per cohort. */
    private static final String COHORT_PREFIX = "invit:cohort:";

    /** Key prefix of the delivery-result join, per mail-request event id. */
    private static final String MAIL_PREFIX = "invit:mail:";

    /** Random bytes behind a token: 256 bits, as the contract fixes. */
    private static final int TOKEN_BYTES = 32;

    /** Suppression shared by the javadocs that exceed the configured cap. */
    private static final String COMMENT_SIZE = "PMD.CommentSize";

    /**
     * Times the delivery update re-reads the token when another writer won the
     * compare-and-set. Contention needs two results for the same mail or a
     * concurrent rewrite; exhausting it is transient, so the listener retries.
     */
    private static final int MAX_CAS_ATTEMPTS = 5;

    /** Floor applied to the TTL Cursos asks for. */
    private static final Duration MIN_TTL = Duration.ofHours(1);

    /** Source of the invitation tokens. */
    private static final SecureRandom RANDOM = new SecureRandom();

    /** The permitted users/ boundary into Redis. */
    private final EphemeralTokenService ephemeral;

    /** Serializes the token data stored in Redis. */
    private final ObjectMapper mapper;

    /** Invitation settings: TTL ceiling, attempt TTL and budget. */
    private final InvitationProperties properties;

    /** Server-side origin used until Courses adds organization ownership. */
    private final CourseOriginProperties courseOrigin;

    /**
 * @param ephemeralTokenService the Redis boundary of {@code users/}
 * @param objectMapper serializes the token data
 * @param invitationProperties invitation settings
 * @param originProperties trusted course organization source
 */
    public InvitationTokenService(EphemeralTokenService ephemeralTokenService,
                                  ObjectMapper objectMapper,
                                  InvitationProperties invitationProperties,
                                  CourseOriginProperties originProperties) {
        this.ephemeral = ephemeralTokenService;
        this.mapper = objectMapper;
        this.properties = invitationProperties;
        this.courseOrigin = originProperties;
    }

    /**
     * Issues the invitation token of one roster entry, or keeps the live one.
     * With {@code resend=false} and a live token for (cohort, e-mail) no new
     * token is created and no mail is required (contract rule 1). With
     * {@code resend=true} the previous token is invalidated first, so two
     * links are never valid at once. The wrong-code counter is per
     * (cohort, e-mail) and survives the resend (contract rule 2): a fresh link
     * never hands back a spent budget.
     *
     * @param courseCohortId cohort the invitation belongs to
     * @param email normalized destination e-mail
     * @param rosterEntryId roster entry the link belongs to
     * @param kind classification the token is issued for
     * @param courseName course name stored for {@code peek}
     * @param requestedTtl TTL requested by Cursos, clamped to the configured range
     * @param resend whether the caller asks to replace links already sent
     * @return the new or kept token, and whether a mail must be queued
     */
    @SuppressWarnings({COMMENT_SIZE, "PMD.ExcessiveParameterList"})
    public InvitationTokenIssue issueOrReuse(UUID courseCohortId, String email, UUID rosterEntryId,
                                             InvitationKind kind, String courseName,
                                             Duration requestedTtl, boolean resend) {
        return issueOrReuse(new InvitationTokenSpec(courseCohortId, email, rosterEntryId, kind,
                courseName, requestedTtl, resend, courseOrigin.courseOriginOrganizationId()));
    }

    /** Issues or reuses a token whose organization is already trusted by its caller.
     * @param spec token data from the trusted Courses event and server configuration
     * @return the new or kept token, and whether a mail must be queued
     */
    public InvitationTokenIssue issueOrReuse(InvitationTokenSpec spec) {
        UUID courseCohortId = spec.courseCohortId();
        String email = spec.email();
        UUID rosterEntryId = spec.rosterEntryId();
        InvitationKind kind = spec.kind();
        String courseName = spec.courseName();
        Duration requestedTtl = spec.requestedTtl();
        boolean resend = spec.resend();
        UUID organizationId = spec.organizationId();
        if (organizationId == null) {
            throw new IllegalArgumentException("organizationId is required for course invitations");
        }
        persistCohortOrganization(courseCohortId, organizationId);
        String indexKey = indexKey(courseCohortId, email);
        if (resend) {
            invalidate(indexKey, courseCohortId);
            // Contract rule 2: the wrong-code counter is per (cohort, e-mail)
            // and survives the resend. Only its natural expiry or a successful
            // redeem clear it, so re-sending a link never returns a spent
            // budget to a brute-force attempt.
        } else {
            Optional<InvitationTokenState> live = liveState(indexKey);
            if (live.isPresent()) {
                return new InvitationTokenIssue(live.get(), null, null);
            }
        }

        Duration ttl = effectiveTtl(requestedTtl);
        InvitationTokenState state = new InvitationTokenState(InvitationTokenState.CURRENT_VERSION,
                kind, rosterEntryId, courseCohortId, email, courseName, Instant.now().plus(ttl), organizationId);
        String token = generateToken();
        String hash = TokenHashing.sha256Base64Url(token);
        ephemeral.save(tokenKey(hash), write(state), ttl);
        // DEC-47 (see shared/tx/OnRollback): Redis does not roll back with the
        // batch transaction. If the outbox write fails after this point, the
        // compensation deletes the token just issued, so no link survives
        // without its mail; the redelivery of the same E1 (whose processed
        // claim rolled back too) issues a fresh link and queues E4 again.
        OnRollback.run(() -> discardIssuedToken(courseCohortId, indexKey, hash));
        ephemeral.save(indexKey, hash, ttl);
        // The revocation set must outlive every possible link, so it gets the
        // max link TTL, not the (validated >=) attempts TTL. A shorter set
        // would lose the hashes while tokens are still redeemable, turning an
        // ADMIN's cohort revocation into a no-op for the surviving links.
        ephemeral.addToSet(cohortKey(courseCohortId), hash, properties.maxLinkTtl());
        return confirmIssued(courseCohortId, indexKey, hash, state, token, ttl);
    }

    /**
     * Remembers which token an outgoing mail carries, so the delivery result
     * (E5) can find it by {@code mail_event_id}, and records that id on the
     * token so deleting the link also drops the index. Called in the same
     * transaction that queues the mail; both writes are deleted if that
     * transaction rolls back, like the token itself (DEC-47).
     *
     * <p>The index is written only after the token accepted the id: a link
     * revoked or rotated while the mail was being queued is left without an
     * index, instead of leaving one that nothing would ever clean. The id is
     * recorded with the same compare-and-set as a delivery result, so a revoke
     * that wins the race is not undone. A previous index of the same link (it
     * was sent twice) is dropped, so the old mail cannot overwrite the new
     * delivery state.
     *
     * @param secret plaintext token embedded in the mail link
     * @param mailEventId {@code event_id} of the mail request (E4)
     * @param ttl effective TTL of the link, so the index dies with it
     */
    @SuppressWarnings(COMMENT_SIZE)
    public void rememberMail(String secret, UUID mailEventId, Duration ttl) {
        String hash = TokenHashing.sha256Base64Url(secret);
        String tokenKey = tokenKey(hash);
        for (int attempt = 0; attempt < MAX_CAS_ATTEMPTS; attempt++) {
            if (rememberMailOnce(tokenKey, hash, mailEventId, ttl)) {
                return;
            }
        }
        LOG.warn("INVITATION_MAIL_INDEX_CONTENDED mailEventId={}", mailEventId);
    }

    /**
     * One attempt at recording the mail id and its index.
     *
     * @param tokenKey key of the token the mail carries
     * @param hash hash of that token, the index value
     * @param mailEventId {@code event_id} of the mail request
     * @param ttl effective TTL of the link
     * @return true when there is nothing left to retry
     */
    private boolean rememberMailOnce(String tokenKey, String hash, UUID mailEventId, Duration ttl) {
        Optional<String> raw = ephemeral.find(tokenKey);
        Optional<InvitationTokenState> parsed = raw.flatMap(this::read);
        if (parsed.isEmpty()) {
            LOG.warn("INVITATION_MAIL_INDEX_SKIPPED mailEventId={}", mailEventId);
            return true;
        }
        InvitationTokenState state = parsed.get();
        if (!ephemeral.replaceIfUnchanged(tokenKey, raw.get(), write(state.withMail(mailEventId)))) {
            return false;
        }
        dropMailIndex(Optional.of(state));
        ephemeral.save(mailKey(mailEventId), hash, ttl);
        OnRollback.run(() -> ephemeral.delete(mailKey(mailEventId)));
        return true;
    }

    /**
     * Says whether this service queued the mail an event id refers to and its
     * link still exists. The shared notifications topic carries every
     * service's mail results, so the caller checks this before claiming the
     * event: a result that is not ours must not grow {@code processed_events}.
     *
     * @param mailEventId {@code event_id} of an E4 mail request
     * @return whether the delivery result has a link to be applied to
     */
    public boolean knowsMail(UUID mailEventId) {
        return ephemeral.find(mailKey(mailEventId)).isPresent();
    }

    /**
     * Applies one delivery result to the token its mail carries. The join is
     * the mail index: a result for a rotated, redeemed, revoked or expired link
     * resolves to nothing and changes nothing. The write is a compare-and-set
     * on the value just read, so a link consumed or revoked in between is never
     * recreated: a single-use link cannot come back from the dead.
     *
     * @param mailEventId {@code event_id} of the mail request the result is about
     * @param status reported delivery status
     * @param occurredAt moment the provider reported it
     * @param reason provider reason, nullable
     * @param recipient address Notifications reported; checked against the token
     * @return what happened, for the caller's log line
     */
    @SuppressWarnings(COMMENT_SIZE) // Six @param entries push past the cap.
    public InvitationDeliveryOutcome applyDelivery(UUID mailEventId, InvitationDeliveryStatus status,
                                                   Instant occurredAt, String reason, String recipient) {
        String mailKey = mailKey(mailEventId);
        Optional<String> hash = ephemeral.find(mailKey);
        if (hash.isEmpty()) {
            return InvitationDeliveryOutcome.UNKNOWN;
        }
        String tokenKey = tokenKey(hash.get());
        for (int attempt = 0; attempt < MAX_CAS_ATTEMPTS; attempt++) {
            Optional<LiveToken> live = readLive(mailKey, tokenKey);
            if (live.isEmpty()) {
                return InvitationDeliveryOutcome.UNKNOWN;
            }
            LiveToken token = live.get();
            Optional<InvitationDeliveryOutcome> rejected =
                    rejection(mailEventId, mailKey, token.state(), recipient);
            if (rejected.isPresent()) {
                return rejected.get();
            }
            Optional<InvitationTokenState> updated =
                    InvitationDeliveryTransitions.apply(token.state(), status, occurredAt, reason);
            if (updated.isEmpty()) {
                return InvitationDeliveryOutcome.IGNORED;
            }
            if (ephemeral.replaceIfUnchanged(tokenKey, token.raw(), write(updated.get()))) {
                return InvitationDeliveryOutcome.APPLIED;
            }
        }
        // Losing the race repeatedly is transient: the claim rolls back and
        // Kafka redelivers, so the result is applied on the next attempt. The
        // shared handler gives it three more, then parks it in the DLT.
        throw new InvitationDeliveryContendedException(
                "INVITATION_DELIVERY_CONTENDED mailEventId=" + mailEventId);
    }

    /**
     * Reads the link a mail index points at, dropping the index when the link
     * is gone or unreadable: nothing will ever resolve it again.
     *
     * @param mailKey index of the mail event
     * @param tokenKey key of the token the index points at
     * @return the raw and parsed state, or empty when the link no longer exists
     */
    private Optional<LiveToken> readLive(String mailKey, String tokenKey) {
        Optional<String> raw = ephemeral.find(tokenKey);
        if (raw.isEmpty()) {
            // Rotated, redeemed or revoked: the mail index will never resolve.
            ephemeral.delete(mailKey);
            return Optional.empty();
        }
        Optional<InvitationTokenState> parsed = read(raw.get());
        if (parsed.isEmpty()) {
            ephemeral.delete(mailKey);
            return Optional.empty();
        }
        return Optional.of(new LiveToken(raw.get(), parsed.get()));
    }

    /**
     * Decides whether the event may not be applied to this link at all,
     * independent of the delivery ladder. A result for another mail of the
     * same link (it was sent again) is discarded and its stale index dropped;
     * an expired link or a different recipient is discarded too.
     *
     * @param mailEventId event being applied, for the log line
     * @param mailKey index of the mail event
     * @param state state the link currently holds
     * @param recipient address Notifications reported
     * @return the outcome to answer, or empty when the event may be applied
     */
    private Optional<InvitationDeliveryOutcome> rejection(UUID mailEventId, String mailKey,
                                                          InvitationTokenState state, String recipient) {
        if (state.mailEventId() != null && !state.mailEventId().equals(mailEventId)) {
            // The link was sent again and this result belongs to the old mail.
            // The index is stale by definition: drop it instead of letting it
            // live until the link TTL.
            LOG.debug("INVITATION_DELIVERY_OTHER_MAIL mailEventId={}", mailEventId);
            ephemeral.delete(mailKey);
            return Optional.of(InvitationDeliveryOutcome.IGNORED);
        }
        if (state.isExpired(Instant.now())) {
            ephemeral.delete(mailKey);
            return Optional.of(InvitationDeliveryOutcome.EXPIRED);
        }
        if (recipient == null || !state.email().equalsIgnoreCase(recipient)) {
            LOG.warn("INVITATION_DELIVERY_RECIPIENT_MISMATCH mailEventId={}", mailEventId);
            return Optional.of(InvitationDeliveryOutcome.IGNORED);
        }
        return Optional.empty();
    }

    /**
     * A token as read for a compare-and-set: the exact bytes to compare and
     * their parsed state.
     *
     * @param raw stored value
     * @param state parsed value
     */
    private record LiveToken(String raw, InvitationTokenState state) {
    }

    /**
     * Re-reads the index after writing token, index and set. E1 batches of one
     * cohort share a partition and a single consumer, so the only way two
     * processes rotate the same link is a rebalance that briefly leaves both
     * reading the partition. This is a bounded mitigation, NOT atomicity: when
     * the re-read shows another hash, this process lost the race, so its token
     * is deleted and the winner's state is returned (no second mail). In the
     * worst interleaving both processes can still finish before the other's
     * write, leaving one token out of the index; it stays redeemable through
     * {@code peek} until it expires or an ADMIN revokes the pair.
     *
     * @param courseCohortId cohort the link belongs to
     * @param indexKey live-token index of the pair
     * @param hash hash of the token this process just wrote
     * @param state state of that token
     * @param token plaintext of that token
     * @param ttl effective TTL of that token
     * @return this token's issue, or the winner's state when the race was lost
     */
    private InvitationTokenIssue confirmIssued(UUID courseCohortId, String indexKey, String hash,
                                               InvitationTokenState state, String token, Duration ttl) {
        Optional<String> indexed = ephemeral.find(indexKey);
        if (indexed.isPresent() && !hash.equals(indexed.get())) {
            LOG.warn("INVITATION_ISSUE_SUPERSEDED courseCohortId={}", courseCohortId);
            discardIssuedToken(courseCohortId, indexKey, hash);
            return liveState(indexKey)
                    .map(live -> new InvitationTokenIssue(live, null, null))
                    .orElseThrow(() -> new IllegalStateException(
                            "Invitation index was replaced but its state is unreadable"));
        }
        return new InvitationTokenIssue(state, token, ttl);
    }

    /**
 * Deletes one token this process just wrote, plus its index when it still
 * points at that token, and its member of the cohort set. The index is
 * checked first so a concurrent rotation's index is never removed.
 *
 * @param courseCohortId cohort the token belongs to
 * @param indexKey live-token index of the pair
 * @param hash hash of the token to discard
 */
    private void discardIssuedToken(UUID courseCohortId, String indexKey, String hash) {
        deleteLink(hash);
        if (ephemeral.find(indexKey).filter(hash::equals).isPresent()) {
            ephemeral.delete(indexKey);
        }
        ephemeral.removeFromSet(cohortKey(courseCohortId), hash);
    }

    /**
 * Reads the token behind a link without consuming it, so opening the page
 * does not burn the link (mail scanners visit it).
 *
 * @param token the plaintext token from the link
 * @return the token state, or empty when it is unknown, expired or corrupt
 */
    public Optional<InvitationTokenState> peek(String token) {
        return findState(tokenKey(TokenHashing.sha256Base64Url(token)));
    }

    /** Resolves a cohort's persisted organization for audit events.
     * @param courseCohortId cohort being revoked
     * @return unique persisted origin, or empty when no source was stored
     */
    public Optional<UUID> organizationForCohort(UUID courseCohortId) {
        Set<UUID> origins = ephemeral.members(cohortKey(courseCohortId)).stream()
                .map(hash -> findState(tokenKey(hash)))
                .flatMap(Optional::stream)
                .filter(state -> courseCohortId.equals(state.courseCohortId()))
                .map(InvitationTokenState::organizationId)
                .collect(Collectors.toSet());
        if (origins.size() > MAX_COHORT_ORIGINS) {
            throw new IllegalStateException("Invitation cohort has conflicting persisted organizations");
        }
        Optional<UUID> storedOrigin = ephemeral.find(cohortOriginKey(courseCohortId))
                .map(InvitationTokenService::parseOrganizationId);
        Optional<UUID> tokenOrigin = origins.stream().findFirst();
        if (storedOrigin.isEmpty() && tokenOrigin.isEmpty()) {
            return Optional.empty();
        }
        if (storedOrigin.isPresent() && tokenOrigin.isPresent() && !storedOrigin.get().equals(tokenOrigin.get())) {
            throw new IllegalStateException("Invitation cohort origin does not match its live tokens");
        }
        UUID origin = storedOrigin.orElseGet(tokenOrigin::orElseThrow);
        if (storedOrigin.isEmpty()) {
            persistCohortOrganization(courseCohortId, origin);
        }
        return Optional.of(origin);
    }

    /**
 * Reads and deletes the token in one atomic step, so exactly one caller
 * can redeem a link, however many times it is submitted.
 *
 * @param token the plaintext token from the link
 * @return the consumed token state, or empty when it is unknown or expired
 */
    public Optional<InvitationTokenState> consume(String token) {
        return consumeState(tokenKey(TokenHashing.sha256Base64Url(token)));
    }

    /**
     * Puts a consumed token back after a MySQL rollback (DEC-47). Only a still
     * valid token is restored; an expired one stays dead. The live-token index
     * and the delivery-result index are restored with it, so a rolled-back
     * redeem does not leave a link that no result can reach.
     *
     * @param token the plaintext token that was consumed
     * @param state the state that was consumed
     */
    public void restore(String token, InvitationTokenState state) {
        Duration remaining = Duration.between(Instant.now(), state.expiresAt());
        if (remaining.isZero() || remaining.isNegative()) {
            return;
        }
        String hash = TokenHashing.sha256Base64Url(token);
        persistCohortOrganization(state.courseCohortId(), state.organizationId());
        ephemeral.save(tokenKey(hash), write(state), remaining);
        ephemeral.save(indexKey(state.courseCohortId(), state.email()), hash, remaining);
        if (state.mailEventId() != null) {
            ephemeral.save(mailKey(state.mailEventId()), hash, remaining);
        }
        ephemeral.addToSet(cohortKey(state.courseCohortId()), hash, properties.maxLinkTtl());
    }

    /**
 * @param courseCohortId cohort the invitation belongs to
 * @param email normalized e-mail of the student
 * @return wrong codes already counted, 0 when none
 */
    public int codeAttempts(UUID courseCohortId, String email) {
        return ephemeral.find(attemptsKey(courseCohortId, email))
                .map(InvitationTokenService::parse)
                .orElse(0);
    }

    /**
 * Counts one wrong invitation code. The counter is per (cohort, e-mail)
 * and survives a resend, so re-sending a link never hands back attempts
 * (contract rule 2).
 *
 * @param courseCohortId cohort the invitation belongs to
 * @param email normalized e-mail of the student
 * @return the count AFTER this attempt
 */
    public int recordCodeAttempt(UUID courseCohortId, String email) {
        long attempts = ephemeral.increment(attemptsKey(courseCohortId, email), properties.attemptsTtl());
        return (int) attempts;
    }

    /**
 * Clears the wrong-code counter of an invitation after a correct code, so
 * a successful redeem leaves no budget behind.
 *
 * @param courseCohortId cohort the invitation belongs to
 * @param email normalized e-mail of the student
 */
    public void clearCodeAttempts(UUID courseCohortId, String email) {
        ephemeral.delete(attemptsKey(courseCohortId, email));
    }

    /**
 * Revokes the live token of one (cohort, e-mail): deletes the token and
 * its index. The wrong-code counter survives, like it does across a
 * resend (contract rule 2): revoking a leaked link and issuing a new one
 * must never hand back a spent budget. Idempotent: revoking what is gone
 * is a no-op.
 *
 * @param courseCohortId cohort the invitation belongs to
 * @param email normalized e-mail of the student
 */
    public void revoke(UUID courseCohortId, String email) {
        String indexKey = indexKey(courseCohortId, email);
        ephemeral.consume(indexKey).ifPresent(hash -> {
            deleteLink(hash);
            ephemeral.removeFromSet(cohortKey(courseCohortId), hash);
        });
    }

    /**
 * Revokes every live token of a cohort using the secondary index, never
 * SCAN or KEYS (the boundary exposes neither). Tokens whose state already
 * expired are skipped: their index expires with them. The wrong-code
 * counters survive the revocation (contract rule 2): a later resend must
 * not return a spent budget.
 *
 * @param courseCohortId cohort whose links are revoked
 * @return how many live tokens were deleted
 */
    public int revokeCohort(UUID courseCohortId) {
        Set<String> hashes = ephemeral.members(cohortKey(courseCohortId));
        int revoked = 0;
        for (String hash : hashes) {
            Optional<InvitationTokenState> state = deleteLink(hash);
            if (state.isPresent()) {
                ephemeral.delete(indexKey(courseCohortId, state.get().email()));
                revoked++;
            }
            ephemeral.removeFromSet(cohortKey(courseCohortId), hash);
        }
        return revoked;
    }

    private Optional<InvitationTokenState> liveState(String indexKey) {
        // The index may outlive a consumed token: the token key is the source
        // of truth for "live", so a stale index never blocks a fresh link.
        return ephemeral.find(indexKey)
                .flatMap(hash -> findState(tokenKey(hash)));
    }

    private void invalidate(String indexKey, UUID courseCohortId) {
        ephemeral.consume(indexKey).ifPresent(hash -> {
            deleteLink(hash);
            ephemeral.removeFromSet(cohortKey(courseCohortId), hash);
        });
    }

    private Duration effectiveTtl(Duration requested) {
        if (requested == null) {
            return properties.maxLinkTtl();
        }
        if (requested.compareTo(properties.maxLinkTtl()) > 0) {
            LOG.warn("INVITATION_TTL_CLAMPED requested={} max={}", requested, properties.maxLinkTtl());
            return properties.maxLinkTtl();
        }
        if (requested.compareTo(MIN_TTL) < 0) {
            LOG.warn("INVITATION_TTL_CLAMPED requested={} min={}", requested, MIN_TTL);
            return MIN_TTL;
        }
        return requested;
    }

    private static String generateToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String write(InvitationTokenState state) {
        try {
            return mapper.writeValueAsString(state);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize an invitation token", exception);
        }
    }

    private Optional<InvitationTokenState> read(String json) {
        try {
            return Optional.of(mapper.readValue(json, InvitationTokenState.class));
        } catch (JsonProcessingException exception) {
            // Never log the stored value: it embeds the token's SHA-256.
            LOG.warn("INVITATION_TOKEN_UNREADABLE cause={}", exception.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private Optional<InvitationTokenState> findState(String key) {
        return ephemeral.find(key).flatMap(this::read);
    }

    /**
     * Consumes the token and drops the delivery-result index its state points
     * at, so a redeemed link leaves no key behind. The index would otherwise
     * live until the link's TTL, and nothing would ever resolve it again.
     *
     * @param key the token key
     * @return the consumed state, or empty when the token was already gone
     */
    private Optional<InvitationTokenState> consumeState(String key) {
        Optional<InvitationTokenState> state = ephemeral.consume(key).flatMap(this::read);
        dropMailIndex(state);
        return state;
    }

    /**
     * Deletes a link and its delivery-result index. Read and delete are one
     * GETDEL, like {@link #consumeState(String)}: a rewrite that lands in
     * between cannot leave the index behind with a state the caller never saw.
     *
     * @param hash hash of the token to delete
     * @return the state that was deleted, or empty when it was already gone
     */
    private Optional<InvitationTokenState> deleteLink(String hash) {
        Optional<InvitationTokenState> state = ephemeral.consume(tokenKey(hash)).flatMap(this::read);
        dropMailIndex(state);
        return state;
    }

    /**
     * Drops the delivery-result index a state points at, so no
     * {@code invit:mail:} key outlives the link that carried it.
     *
     * @param state the state that was just removed, when it was readable
     */
    private void dropMailIndex(Optional<InvitationTokenState> state) {
        state.map(InvitationTokenState::mailEventId)
                .ifPresent(mailEventId -> ephemeral.delete(mailKey(mailEventId)));
    }

    private static int parse(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            return 0;
        }
    }

    private static String tokenKey(String hash) {
        return TOKEN_PREFIX + hash;
    }

    private static String indexKey(UUID courseCohortId, String email) {
        return INDEX_PREFIX + courseCohortId + ":" + email;
    }

    private static String attemptsKey(UUID courseCohortId, String email) {
        return ATTEMPTS_PREFIX + courseCohortId + ":" + email;
    }

    private void persistCohortOrganization(UUID courseCohortId, UUID organizationId) {
        String key = cohortOriginKey(courseCohortId);
        Optional<String> stored = ephemeral.find(key);
        if (stored.isPresent() && !parseOrganizationId(stored.get()).equals(organizationId)) {
            throw new IllegalStateException("Invitation cohort origin conflicts with its persisted source");
        }
        if (stored.isEmpty()) {
            ephemeral.save(key, organizationId.toString(), properties.maxLinkTtl());
        }
    }

    private static UUID parseOrganizationId(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Invitation cohort origin is unreadable", exception);
        }
    }

    private static String cohortKey(UUID courseCohortId) {
        return COHORT_PREFIX + courseCohortId;
    }

    private static String cohortOriginKey(UUID courseCohortId) {
        return COHORT_ORIGIN_PREFIX + courseCohortId;
    }

    private static String mailKey(UUID mailEventId) {
        return MAIL_PREFIX + mailEventId;
    }
}
