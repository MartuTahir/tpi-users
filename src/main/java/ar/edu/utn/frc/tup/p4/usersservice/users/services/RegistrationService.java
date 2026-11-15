package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.RateLimitProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.EmailType;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.DynamicParameters;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.TokenHashing;
import ar.edu.utn.frc.tup.p4.usersservice.shared.tx.OnRollback;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.InstitutionalEmailPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.PasswordPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseRosterClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.CourseRosterCheck;
import ar.edu.utn.frc.tup.p4.usersservice.users.courses.RosterMembership;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Self-registration for STUDENT, PROFESSOR and GESTOR, plus account
 * activation and the anti-enumeration resend.
 */
@Service
// The constructor (11 dependencies) and registerStudent (7 parameters) need
// one @param line per parameter; the 6-line Javadoc cap cannot fit them.
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass"}) // Registration and activation share transaction-critical state.
public class RegistrationService {

    /** Logger; never receives tokens, invitation codes or bodies (AGENTS.md rule 7). */
    private static final Logger LOG = LoggerFactory.getLogger(RegistrationService.class);

    /** Anti-enumeration response: identical whether or not the email exists. */
    private static final String CONSTANT_RESPONSE = "Si el email existe, te enviamos un enlace.";

    /** Source of the activation tokens. */
    private static final SecureRandom RANDOM = new SecureRandom();

    /** 24 h. With a 256-bit token there is no tension between lifetime and brute force. */
    private static final Duration ACTIVATION_TTL = Duration.ofHours(24);

    /** Random bytes behind an activation token. */
    private static final int ACTIVATION_TOKEN_BYTES = 32;

    /**
 * Unique index behind the legajo race (DEC-50). The service check reports
 * the friendly 409; this name tells the two constraints apart when the
 * database wins the race instead.
 */
    private static final List<String> LEGAJO_INDEXES = List.of(
            "uq_users_organization_legajo", "uq_users_platform_legajo");

    /** Vendor error code MySQL reports to the transaction it rolls back to break a deadlock. */
    private static final int MYSQL_DEADLOCK = 1213;

    /** Times a registration is started before giving up on a deadlock; the first one counts. */
    private static final int REGISTRATION_ATTEMPTS = 3;

    /** Repository of users. */
    private final UserRepository repo;

    /** Repository of authorized emails. */
    private final EmailWhitelistRepository whitelist;

    /** Encoder applied to the initial password. */
    private final PasswordEncoder encoder;

    /** Ephemeral store for invitation codes and activation tokens. */
    private final EphemeralTokenService ephemeralTokens;

    /** Publisher that queues the notification emails. */
    private final NotificationEventPublisher mails;

    /** Publisher of account events to the outbox. */
    private final AccountEventPublisher events;

    /** Kafka topics for the published events. */
    private final KafkaTopicsProperties topics;

    /** Per-email rate limit configuration. */
    private final RateLimitProperties rate;

    /** Policy for institutional email domains. */
    private final InstitutionalEmailPolicy institutionalEmail;

    /** Reads the current ACTIVE terms version (DEC-T01/T05: versionable, not a fixed property). */
    private final TermsVersionService termsVersions;

    /** Logs the acceptance the new account signs up with (DEC-T13). */
    private final TermsAcceptanceRecorder termsLog;

    /** Public URL of the frontend, used in the activation links. */
    private final String frontUrl;

    /** Asks Courses whether a verified student is on the roster. */
    private final CourseRosterClient roster;

    /** Cross-namespace email lock shared with every account creation route. */
    private final UserEmailScopeGuard emailScopeGuard;

    /** Parameters Backoffice can change; the invitation code lifetime is one of them. */
    private final DynamicParameters dynamicParameters;

    /** Runs the activation transaction once the roster lookup is done. */
    private final TransactionTemplate tx;

    /**
     * Runs each registration attempt in a transaction of its own, even if a caller already has one open:
     * a deadlock rolls back only that attempt, so the retry never runs inside a doomed outer transaction.
     */
    private final TransactionTemplate attemptTx;

    /** Reads the slug when an activation link is sent from a user row. */
    @Autowired
    private OrganizationRepository organizationRepository;

    /** Gives a new account the pack of its role. */
    @Autowired
    private InitialPackAssignment initialPacks;
    /** Publishes the directory copy of an account that just became ACTIVE. */
    private final UserUpsertedPublisher userUpserted;

    /** Student numbers retired by erasures. */
    private final RetiredLegajos retiredLegajos;

    /**
     * Creates the service with its collaborators and configuration.
     * @param userRepository repository of users
     * @param whitelistRepository repository of authorized emails
     * @param passwordEncoder encoder applied to the initial password
     * @param ephemeralTokenService store for invitation codes and tokens
     * @param mailPublisher publisher that queues notification emails
     * @param eventPublisher publisher of account events to the outbox
     * @param kafkaTopics Kafka topics for the published events
     * @param rateLimitProperties per-email rate limit configuration
     * @param emailPolicy policy for institutional email domains
     * @param termsVersionService reads the current ACTIVE terms version
     * @param frontendUrl public URL of the frontend
     * @param rosterClient asks Courses whether a student is on the roster
     * @param scopeGuard serializes platform/organization primary-email claims
     * @param transactionManager opens the activation transaction after the roster lookup
     * @param termsAcceptanceRecorder logs the acceptance a new account signs up with
     * @param userUpsertedPublisher publishes the directory copy of an account that became ACTIVE
     * @param dynamicParametersCache the parameters Backoffice can change
     * @param retiredLegajoCheck rejects a student number retired by an erasure
     */
    public RegistrationService(UserRepository userRepository,
                            EmailWhitelistRepository whitelistRepository,
                            PasswordEncoder passwordEncoder,
                            EphemeralTokenService ephemeralTokenService,
                            NotificationEventPublisher mailPublisher,
                            AccountEventPublisher eventPublisher,
                            KafkaTopicsProperties kafkaTopics,
                            RateLimitProperties rateLimitProperties,
                            InstitutionalEmailPolicy emailPolicy,
                            TermsVersionService termsVersionService,
                            @Value("${users.front-url:https://app.tpi.utn.frc}") String frontendUrl,
                            CourseRosterClient rosterClient,
                            UserEmailScopeGuard scopeGuard,
                            PlatformTransactionManager transactionManager,
                            TermsAcceptanceRecorder termsAcceptanceRecorder,
                            UserUpsertedPublisher userUpsertedPublisher,
                            DynamicParameters dynamicParametersCache,
                            RetiredLegajos retiredLegajoCheck) {
        this.retiredLegajos = retiredLegajoCheck;
        this.repo = userRepository;
        this.whitelist = whitelistRepository;
        this.encoder = passwordEncoder;
        this.ephemeralTokens = ephemeralTokenService;
        this.mails = mailPublisher;
        this.events = eventPublisher;
        this.topics = kafkaTopics;
        this.rate = rateLimitProperties;
        this.institutionalEmail = emailPolicy;
        this.termsVersions = termsVersionService;
        this.termsLog = termsAcceptanceRecorder;
        this.frontUrl = frontendUrl;
        this.roster = rosterClient;
        this.emailScopeGuard = scopeGuard;
        this.dynamicParameters = dynamicParametersCache;
        this.tx = new TransactionTemplate(transactionManager);
        this.attemptTx = new TransactionTemplate(transactionManager);
        this.attemptTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.userUpserted = userUpsertedPublisher;
    }

    /**
 * Payload of the STUDENT_REGISTERED event.
 *
 * @param userId the new user id
 * @param studentNumber the student number
 * @param invitationCode the invitation code to route in Courses
 * @param institutionalEmail the verified email, Courses' roster key
 */
    public record StudentRegisteredPayload(String userId, String studentNumber, String invitationCode,
                                           String institutionalEmail) {

        /**
 * Validates that every component is present.
 *
 * @param userId the new user id
 * @param studentNumber the student number
 * @param invitationCode the invitation code to route in Courses
 * @param institutionalEmail the verified email, Courses' roster key
 */
        public StudentRegisteredPayload {
            Objects.requireNonNull(userId, "userId is required");
            Objects.requireNonNull(studentNumber, "studentNumber is required");
            Objects.requireNonNull(invitationCode, "invitationCode is required");
            Objects.requireNonNull(institutionalEmail, "institutionalEmail is required");
        }
    }

    /**
     * Registers a student from the selected organization's invitation roster.
     * @param firstNames the account holder's first names.
     * @param lastNames the account holder's last names.
     * @param legajo the student number.
     * @param email the account email address.
     * @param password the password supplied by the account holder.
     * @param invitationCode the course invitation code.
     * @param termsVersion the version of the accepted terms.
     * @param organizationId the organization identifier that scopes the operation.
 */
    // Not @Transactional on purpose: each attempt runs in its own transaction, so one that MySQL rolls
    // back as a deadlock victim can be started again. Exhausted attempts answer a neutral conflict.
    @SuppressWarnings("PMD.PreserveStackTrace")
    public void registerStudent(String firstNames, String lastNames, String legajo, String email,
                                String password, String invitationCode, String termsVersion, UUID organizationId) {
        for (int attempt = 1; ; attempt++) {
            try {
                attemptTx.executeWithoutResult(status -> registerStudentOnce(firstNames, lastNames, legajo, email,
                        password, invitationCode, termsVersion, organizationId));
                return;
            } catch (CannotAcquireLockException lost) {
                // Two registrations whose e-mails are neighbours in idx_users_email_scope_lookup, or that
                // contend on the legajo index, can deadlock; the victim has written nothing. Starting it
                // again lets it see what the winner committed: a taken legajo or e-mail answers its own
                // conflict, and an unrelated registration simply goes through. A lock wait timeout is not
                // retried: the caller has already waited long enough.
                boolean deadlock = isDeadlock(lost);
                if (!deadlock || attempt >= REGISTRATION_ATTEMPTS) {
                    LOG.warn("Student registration gave up on attempt {}: deadlock={}", attempt, deadlock);
                    throw ApiException.conflict("The registration could not be completed. Try again.");
                }
                LOG.warn("Student registration lost a deadlock on attempt {}; starting it again", attempt);
            }
        }
    }

    private static boolean isDeadlock(CannotAcquireLockException lost) {
        return lost.getMostSpecificCause() instanceof SQLException sql && sql.getErrorCode() == MYSQL_DEADLOCK;
    }

    // A losing insert race maps to the same public conflict as the unique-index path.
    @SuppressWarnings("PMD.PreserveStackTrace")
    private void registerStudentOnce(String firstNames, String lastNames, String legajo, String email,
                                     String password, String invitationCode, String termsVersion,
                                     UUID organizationId) {
        if (organizationId == null) {
            throw ApiException.invalidInvitation();
        }
        institutionalEmail.validate(email, organizationId);
        User u = create(firstNames, lastNames, email, password, Role.STUDENT, termsVersion, organizationId);
        // Unique across the whole organization history (DEC-50), unlike the
        // e-mail (DEC-21): a deactivated account keeps blocking that legajo.
        // The check gives the friendly 409; the scoped unique indexes guard races.
        String studentLegajo = legajo.trim();
        if (repo.existsByOrganizationIdAndLegajo(organizationId, studentLegajo)
                || retiredLegajos.isRetired(organizationId, studentLegajo)) {
            throw ApiException.duplicateLegajo();
        }
        u.setLegajo(studentLegajo);
        CourseRosterCheck proof = roster.checkScoped(invitationCode, u.getEmail(), organizationId);
        if (proof.membershipIn(organizationId) != RosterMembership.MEMBER) {
            throw ApiException.invalidInvitation();
        }
        emailScopeGuard.assertAvailable(organizationId, u.getEmail(), u.getId());
        try {
            repo.saveAndFlush(u);
            initialPacks.forNewAccount(u.getId(), u.getOrganizationId(), u.getRole());
        } catch (DataIntegrityViolationException raced) {
            // A concurrent registration slipped in between the check above and
            // this insert. Either unique key can have caught it, and the
            // generic handler would answer `duplicate-email` for both.
            throw registrationConflict(raced);
        }
        termsLog.recordSignUp(u);
        // The invitation code is NOT persisted in users: it is Courses' data.
        // It lives ephemerally in Redis until the account is activated and
        // travels in the event.
        saveInvitationCode(u, invitationCode);
        sendActivationLink(u);
    }

    /**
 * Registers a PROFESSOR whose email is already whitelisted.
 *
 * @param firstNames the account holder's first names
 * @param lastNames the account holder's last names
 * @param email the account email
 * @param password the initial password
 * @param termsVersion the accepted terms version
 */
    @Transactional
    public void registerProfessor(String firstNames, String lastNames, String email,
                                  String password, String termsVersion) {
        throw ApiException.endpointRemoved();
    }

    /**
 * Registers a GESTOR whose email is already whitelisted.
 *
 * @param firstNames the account holder's first names
 * @param lastNames the account holder's last names
 * @param email the account email
 * @param password the initial password
 * @param termsVersion the accepted terms version
 */
    @Transactional
    public void registerManager(String firstNames, String lastNames, String email,
                                String password, String termsVersion) {
        throw ApiException.endpointRemoved();
    }

    private User create(String firstNames, String lastNames, String email, String password,
                         Role role, String termsVersion, UUID organizationId) {
        // Acceptance stays global to the account and must match the live ACTIVE version.
        String currentTermsVersion = termsVersions.getActiveVersion()
                .map(TermsVersion::getVersionCode).orElse(null);
        if (termsVersion == null || !termsVersion.equals(currentTermsVersion)) {
            throw ApiException.termsVersionOutdated(
                    "The current Terms and Conditions must be accepted (version "
                            + currentTermsVersion + ").", currentTermsVersion);
        }
        PasswordPolicy.validate(password);

        String normalized = email.toLowerCase(Locale.ROOT);
        if (repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(organizationId, normalized).isPresent()
                || repo.findByOrganizationIdAndSecondaryEmailAndDeletedAtIsNull(organizationId, normalized).isPresent()) {
            throw ApiException.duplicateEmail();
        }
        return User.createForOrganization(organizationId, firstNames, lastNames, normalized,
                encoder.encode(password), role, termsVersion);
    }

    /**
 * Distinguishes the two unique-key races a student registration can hit
 * (e-mail and legajo) so the client receives the right problem type.
 *
 * @param raced persistence exception raised by the conflicting insert
 * @return API exception identifying the violated constraint
 */
    private static ApiException registrationConflict(DataIntegrityViolationException raced) {
        String cause = raced.getMostSpecificCause().getMessage();
        return cause != null && LEGAJO_INDEXES.stream().anyMatch(cause::contains)
                ? ApiException.duplicateLegajo()
                : ApiException.duplicateEmail();
    }

    /**
 * RF-USR-04 - possession of the e-mail is proved with a single-use LINK.
 * The token is 256 bits: there is nothing to brute-force, so the TTL can
 * be 24 h and no attempt counter is needed.
 *
 * @param u the user to send the activation link to
 */
    private void sendActivationLink(User u) {
        String namespace = namespace(u.getOrganizationId());
        // The token is stored HASHED under two keys:
        //   activacion:{sha256(token)} -> userId (used when the link is submitted)
        //   activacion:email:{email}   -> sha256 (index used to invalidate on resend)
        // Without the index, every resend would leave the old link valid too.
        // On resend, the previous link expires. Two links are never valid at once.
        ephemeralTokens.consume(indexKey(namespace, u.getEmail()))
                .ifPresent(oldHash -> ephemeralTokens.consume(activationKey(namespace, oldHash)));

        byte[] bytes = new byte[ACTIVATION_TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String hash = hash(token);

        ephemeralTokens.save(activationKey(namespace, hash), u.getId().toString(), ACTIVATION_TTL);
        ephemeralTokens.save(indexKey(namespace, u.getEmail()), hash, ACTIVATION_TTL);

        // Renew the invitation code together with the new token, so it cannot
        // expire before the link is used. Absent code (never saved or already
        // expired): nothing to renew, activation will answer invalidLink.
        if (u.getRole() == Role.STUDENT) {
            ephemeralTokens.find(invitationKey(namespace, u.getEmail()))
                    .ifPresent(code -> ephemeralTokens.save(invitationKey(namespace, u.getEmail()), code,
                            dynamicParameters.invitationTtl()));
        }

        // The link points to the FRONTEND, not the API. Institutional email
        // scanners (Safe Links, Proofpoint) visit links before the person does:
        // activation through GET would consume the token for the entire cohort.
        // The frontend activates only when someone presses the button, which a
        // scanner does not do.
        mails.send(EmailType.ACCOUNT_ACTIVATION, u.getId(), u.getEmail(),
                Map.of("firstNames", u.getFirstNames(),
                       "enlace", entryUrl(u) + "/activate?token=" + token));
    }

    /**
 * Activates only when the link is submitted within the namespace that issued it.
 * @param organizationId the organization identifier that scopes the operation.
 * @param token the token presented by the caller.
 */
    public void activate(String token, UUID organizationId) {
        // The roster lookup is an HTTP call to Courses. It runs before the
        // transaction opens, so a slow gateway holds neither a DB connection nor
        // the user row. It only reads: the token is still unspent if it fails.
        RosterMembership membership = lookUpRoster(token, organizationId);
        tx.executeWithoutResult(status -> activateInTransaction(token, membership, organizationId));
    }

    /**
 * Asks Courses about the student behind an activation token without
 * consuming it. Anything that is not a pending student with an invitation
 * code skips the call: the transactional part rejects an invalid link.
 *
 * @param token the activation token sent by email
 * @return the roster answer, or UNAVAILABLE when there is nothing to ask
 * @param organizationId the organization identifier that scopes the operation.
 */
    private RosterMembership lookUpRoster(String token, UUID organizationId) {
        String namespace = namespace(organizationId);
        return ephemeralTokens.find(activationKey(namespace, hash(token)))
                .flatMap(id -> repo.findByIdAndDeletedAtIsNull(UUID.fromString(id)))
                .filter(u -> u.getRole() == Role.STUDENT && u.getAccountStatus() == AccountStatus.PENDING_EMAIL)
                .filter(u -> Objects.equals(u.getOrganizationId(), organizationId))
                .flatMap(u -> ephemeralTokens.find(invitationKey(namespace, u.getEmail()))
                        .map(code -> checkRosterForOrganization(code, u.getEmail(), organizationId)))
                .orElse(RosterMembership.UNAVAILABLE);
    }

    private RosterMembership checkRosterForOrganization(String code, String email, UUID organizationId) {
        CourseRosterCheck result = roster.checkScoped(code, email, organizationId);
        return result.membershipIn(organizationId);
    }

    private void activateInTransaction(String token, RosterMembership membership, UUID organizationId) {
        String namespace = namespace(organizationId);
        // 1. Mutex: atomic consume, EXACTLY as before. Two requests with the
        //    same link: only one obtains the token; the other gets invalidLink.
        UUID userId = ephemeralTokens.consume(activationKey(namespace, hash(token))) // Single-use, atomic.
                .map(UUID::fromString)
                .orElseThrow(ApiException::invalidLink);

        User u = repo.findByIdAndDeletedAtIsNull(userId)
                .orElseThrow(ApiException::invalidLink);
        if (!Objects.equals(u.getOrganizationId(), organizationId)) {
            throw ApiException.invalidLink();
        }

        // 2. Replay/dead-link guard. Status-based, role-agnostic: every
        //    activatable role (STUDENT, GESTOR, PROFESSOR) starts PENDING_EMAIL
        //    and goes through here; an already-activated account does not come
        //    back. Same response as an invalid link (anti-enumeration).
        //    DELIBERATE: the throw rolls the transaction back WITHOUT a
        //    compensation registered (the one in step 3 comes after), so the
        //    token dies with the link — an account that already cleared the
        //    gate does not revive its link. Not registering here IS the call.
        if (u.getAccountStatus() != AccountStatus.PENDING_EMAIL) {
            throw ApiException.invalidLink();
        }

        if (isUnwhitelistedStaff(u)) {
            throw ApiException.invalidLink();
        }

        // 3. Compensation (DEC-47): the operation is "official" from here on.
        //    The callback does NOT run at registration: it is bound to the
        //    transaction and evaluated only at its end (afterCompletion on
        //    rollback). Registered BEFORE burning the index below: it is an
        //    insurance against the future — at rollback time both keys were
        //    already consumed and both go back to Redis.
        OnRollback.run(() -> {
            ephemeralTokens.save(activationKey(namespace, hash(token)), u.getId().toString(), ACTIVATION_TTL);
            ephemeralTokens.save(indexKey(namespace, u.getEmail()), hash(token), ACTIVATION_TTL);
        });

        ephemeralTokens.consume(indexKey(namespace, u.getEmail())); // Clean up the index, as before.
        u.activate();

        if (u.getRole() == Role.STUDENT) {
            String invitationCode = readInvitationCode(u);
            // Asked in lookUpRoster, once the email is proven, so the student learns right
            // away. Only MEMBER skips PENDING_COURSE: NOT_MEMBER waits for a
            // professor's exception, and UNAVAILABLE waits for STUDENT_ENROLLED,
            // which Courses sends once it processes STUDENT_REGISTERED.
            boolean onRoster = membership == RosterMembership.MEMBER;
            if (!onRoster) {
                // Cause only for support. The response and the mail stay identical
                // for both (rule 5): a different text would reveal who is on the
                // roster. No invitation code and no email in the line (rule 7).
                LOG.info("Student {} waits in PENDING_COURSE: roster cause={}", u.getId(),
                        membership == RosterMembership.NOT_MEMBER ? "NOT_MEMBER" : "UNAVAILABLE");
            }
            if (onRoster) {
                u.activateAfterCourseValidation();
            }
            repo.save(u);
            // DEC-34: publish only once the email is verified. It goes out even
            // for a MEMBER: this event is what makes Courses create the enrollment.
            events.publish(
                    topics.usersEvents(),
                    u.getId().toString(),
                    "STUDENT_REGISTERED",
                    1,
                    "user",
                    u.getId(),
                    new StudentRegisteredPayload(u.getId().toString(), u.getLegajo(), invitationCode,
                            u.getEmail()));
            if (onRoster) {
                userUpserted.publish(u);
                mails.send(EmailType.WHITELISTING_RESOLVED, u.getId(), u.getEmail(),
                        Map.of("firstNames", u.getFirstNames()));
            } else {
                mails.send(EmailType.REQUEST_PENDING, u.getId(), u.getEmail(),
                        Map.of("firstNames", u.getFirstNames(),
                               "accountStatus", AccountStatus.PENDING_COURSE.name()));
            }
            return;
        }
        repo.save(u);
        userUpserted.publish(u);
    }

    private boolean isUnwhitelistedStaff(User user) {
        boolean staffRole = user.getRole() == Role.PROFESSOR || user.getRole() == Role.GESTOR
                || user.getRole() == Role.ADMIN;
        return staffRole && !whitelist.existsByOrganizationIdAndEmailAndRoleAndDeletedAtIsNull(
                user.getOrganizationId(), user.getEmail(), user.getRole());
    }

    /**
     * Resends activation without revealing the account in the selected namespace.
     * @param email the account email address.
     * @param organizationId the organization identifier that scopes the operation.
     * @return the same acknowledgement for existing and unknown accounts.
 */
    @Transactional
    public String resendActivation(String email, UUID organizationId) {
        String namespace = namespace(organizationId);
        // Counted BEFORE looking the account up, and against the address as
        // given, exist or not. Reversing the order would leak: only registered
        // addresses would ever reach the limit, so hitting it would answer the
        // question the constant response exists to refuse.
        //
        // Attempts, not failures: this endpoint has no successful outcome that
        // could clear the budget. Same shape as PasswordService.requestReset,
        // which is the other public endpoint that sends mail — this one was
        // the only one of the two without a tope, so its only ceiling was the
        // gateway's per-IP bucket. That bucket does not protect a MAILBOX:
        // changing IP keeps flooding the same address, and every request also
        // appends a row to outbox_events.
        //
        // Counted through EphemeralTokenService and not TokenStore, where the
        // counter lives: rule U4 makes that interface the only crossing from
        // users/ into auth/, and ArchitectureTest fails the build otherwise.
        String normalizedEmail = email.toLowerCase(Locale.ROOT);
        String key = namespace + ":" + normalizedEmail;
        ephemeralTokens.checkRateLimit("activation", key, rate.activationWindow(), rate.activationMaxRequests())
                .ifPresent(remaining -> {
                    throw ApiException.tooManyAttempts(remaining);
                });

        // Staff accounts created before invitations also sit in PENDING_EMAIL.
        // They have no invitation row, so this is the only way they can ask for
        // the activation mail again. New staff signup never leaves this status.
        repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(organizationId, normalizedEmail)
                .filter(u -> u.getAccountStatus() == AccountStatus.PENDING_EMAIL)
                .ifPresent(this::sendActivationLink);
        return CONSTANT_RESPONSE;
    }

    private String activationKey(String namespace, String hash) {
        return "activacion:" + namespace + ":" + hash;
    }

    private String indexKey(String namespace, String email) {
        return "activacion:email:" + namespace + ":" + email;
    }

    private String invitationKey(String namespace, String email) {
        return "invitacion:" + namespace + ":" + email;
    }

    private String attemptsKey(String namespace, String email) {
        // COPY of InvitationCodeStore.attemptsKey, like invitationKey mirrors
        // InvitationCodeStore.read; keep the two in sync.
        return "invitacion-intentos:" + namespace + ":" + email;
    }

    private static String namespace(UUID organizationId) {
        return organizationId == null ? "platform" : organizationId.toString();
    }

    private String entryUrl(User user) {
        UUID organizationId = user.getOrganizationId();
        if (organizationId == null) {
            return frontUrl + "/platform";
        }
        Organization organization = organizationRepository.findById(organizationId)
                .orElseThrow(() -> new IllegalStateException("Organization is missing for an account."));
        return frontUrl + "/o/" + organization.getSlug();
    }

    /**
 * The token is stored hashed: whoever can read Redis must not be able to
 * activate another person's account. The hashing itself is shared with the
 * invitation tokens through {@link TokenHashing}.
 *
 * @param token the activation token in clear
 * @return the Base64url SHA-256 hash of the token
 */
    private String hash(String token) {
        return TokenHashing.sha256Base64Url(token);
    }

    /**
     * Stores the invitation code with its configured TTL and a fresh attempt budget.
     * @param u the user the code belongs to
     * @param code the invitation code from Courses
     */
    private void saveInvitationCode(User u, String code) {
        // The code is NOT our data: if the link lived for 24 hours and the code
        // for 30 minutes, a late activation would publish STUDENT_REGISTERED
        // with a null invitationCode and Courses could not route the request.
        // It is stored through EphemeralTokenService (the permitted users/
        // boundary into Redis), not OtpService: that engine is for six-digit
        // codes verified by a person, not for carrying data between two steps.
        String namespace = namespace(u.getOrganizationId());
        ephemeralTokens.save(invitationKey(namespace, u.getEmail()), code, dynamicParameters.invitationTtl());
        // New code, new attempt budget: a deleted or deactivated account's
        // counter must not leak into a re-registration with the same email.
        ephemeralTokens.consume(attemptsKey(namespace, u.getEmail()));
    }

    /**
 * The value is needed INSIDE the transaction for the event payload, but it
 * is no longer burned there: {@code find} leaves the key alive. If the
 * transaction rolls back there is nothing to restore for the invitation
 * code; if it commits, the leftover key expires by TTL (users.registration.invitation-ttl) and is inert
 * (only read from {@code activate()}, which the replay guard already
 * blocks). A missing code returns a controlled error without burning the
 * token — an improvement over the previous consume.
 *
 * @param u the user that is being activated
 * @return the invitation code, or a controlled error if it is missing
 */
    private String readInvitationCode(User u) {
        return ephemeralTokens.find(invitationKey(namespace(u.getOrganizationId()), u.getEmail()))
                .orElseThrow(ApiException::invalidLink);
    }
}
