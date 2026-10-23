package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsAcceptanceEventType;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsAcceptanceRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.RegistrationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * DoD #2: student registration includes the invitation code in the same form;
 * the account moves from PENDING_EMAIL to PENDING_COURSE when the email is
 * activated, and STUDENT_REGISTERED is published only then (DEC-34). DoD #17
 * (registration half): without accepted terms, 400 (DEC-11); the other half
 * (ADMIN deactivation) belongs to AdminRulesIT.
 */
@Import(TestActivationSpy.Config.class)
class RegistrationIT extends AbstractIntegrationTest {

    @Autowired RegistrationService registration;
    @Autowired UserRepository repo;
    @Autowired EmailWhitelistRepository whitelist;
    @Autowired OutboxRepository outbox;
    @Autowired TestActivationSpy mailSpy;
    @Autowired ObjectMapper mapper;
    @Autowired TermsVersionRepository terms;
    @Autowired TermsAcceptanceRepository acceptances;

    /**
     * Reads the live version dynamically (B6 isolation note): the shared JVM
     * database has no cleanup between test classes, so another class may
     * have activated a version other than the migration's seeded "v1".
     */
    private String currentTermsVersion() {
        return terms.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE).orElseThrow().getVersionCode();
    }

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@utn.edu.ar";
    }

    private String uniqueLegajo() {
        return "L" + UUID.randomUUID().toString().substring(0, 12);
    }

    /**
     * MySQL normalizes JSON when storing it (adding spaces after ":" and ","),
     * so the string read with findAll() is not byte-for-byte what Jackson wrote
     * when publishing. Comparing a literal substring is brittle; parse the
     * actual envelope instead.
     */
    private boolean outboxHasStudentRegistered(String userId) {
        return outbox.findAll().stream().anyMatch(e -> {
            try {
                var node = mapper.readTree(e.getPayload());
                return "STUDENT_REGISTERED".equals(node.path("event_type").asText())
                        && userId.equals(node.path("payload").path("user_id").asText());
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
        });
    }

    @Test
    void student_registration_remains_PENDING_EMAIL_and_does_not_publish_STUDENT_REGISTERED_yet() {
        String email = uniqueEmail("registration");
        registration.registerStudent("Ana", "Perez", uniqueLegajo(), email,
                "validpassword1", "PROG4-2026-A1", currentTermsVersion());

        String userId = repo.findByEmailAndDeletedAtIsNull(email).orElseThrow().getId().toString();
        assertThat(repo.findByEmailAndDeletedAtIsNull(email)).get()
                .extracting(u -> u.getAccountStatus()).isEqualTo(AccountStatus.PENDING_EMAIL);

        // DEC-34: the activation email is already queued, but the business event
        // identified by THIS account's userId does not exist yet.
        assertThat(outboxHasStudentRegistered(userId)).isFalse();
    }

    @Test
    void student_registration_leaves_its_acceptance_in_the_persons_own_terms_log() {
        String email = uniqueEmail("terms-log");
        registration.registerStudent("Ana", "Perez", uniqueLegajo(), email,
                "validpassword1", "PROG4-2026-A1", currentTermsVersion());

        User created = repo.findByEmailAndDeletedAtIsNull(email).orElseThrow();
        var log = acceptances.findByUserIdAndDeletedAtIsNullOrderByOccurredAtDesc(
                created.getId(), PageRequest.of(0, 10)).getContent();
        assertThat(log).hasSize(1);
        assertThat(log.get(0).getVersionCode()).isEqualTo(currentTermsVersion());
        assertThat(log.get(0).getEventType()).isEqualTo(TermsAcceptanceEventType.ACCEPTED);
    }

    @Test
    void activation_moves_to_PENDING_COURSE_and_only_then_publishes_STUDENT_REGISTERED() {
        String email = uniqueEmail("event");
        registration.registerStudent("Ana", "Perez", uniqueLegajo(), email,
                "validpassword1", "PROG4-2026-A1", currentTermsVersion());
        String userId = repo.findByEmailAndDeletedAtIsNull(email).orElseThrow().getId().toString();

        registration.activate(mailSpy.latestActivationToken());

        assertThat(repo.findByEmailAndDeletedAtIsNull(email)).get()
                .extracting(u -> u.getAccountStatus()).isEqualTo(AccountStatus.PENDING_COURSE);
        assertThat(outboxHasStudentRegistered(userId))
                .as("STUDENT_REGISTERED must exist after activation with this account userId")
                .isTrue();
    }

    @Test
    void a_whitelisted_professor_must_use_staff_invitation_flow() {
        String email = uniqueEmail("professor");
        whitelist.saveAndFlush(EmailWhitelist.create(email, Role.PROFESSOR, UUID.randomUUID()));

        assertThatThrownBy(() -> registration.registerProfessor("Juan", "Diaz", email, "validpassword1", "v1"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getType()).isEqualTo(ErrorTypes.ENDPOINT_REMOVED));

        assertThat(repo.findByEmailAndDeletedAtIsNull(email)).isEmpty();
    }

    @Test
    void a_whitelisted_GESTOR_must_use_staff_invitation_flow() {
        String email = uniqueEmail("manager");
        whitelist.saveAndFlush(EmailWhitelist.create(email, Role.GESTOR, UUID.randomUUID()));

        assertThatThrownBy(() -> registration.registerManager("Gustavo", "Estor", email, "validpassword1", "v1"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getType()).isEqualTo(ErrorTypes.ENDPOINT_REMOVED));
        assertThat(repo.findByEmailAndDeletedAtIsNull(email)).isEmpty();
    }

    /**
     * An email whitelisted only as PROFESSOR does not enable GESTOR
     * registration: each role has its own row
     * (existsByEmailAndRoleAndDeletedAtIsNull).
     */
    @Test
    void a_GESTOR_with_a_PROFESSOR_whitelist_entry_is_rejected() {
        String email = uniqueEmail("professor-not-manager");
        whitelist.saveAndFlush(EmailWhitelist.create(email, Role.PROFESSOR, UUID.randomUUID()));

        assertThatThrownBy(() -> registration.registerManager("Gustavo", "Estor", email, "validpassword1", "v1"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.GONE));

        assertThat(repo.findByEmailAndDeletedAtIsNull(email)).isEmpty();
    }

    @Test
    void a_professor_outside_the_whitelist_is_rejected() {
        String email = uniqueEmail("not-professor");

        assertThatThrownBy(() -> registration.registerProfessor("Juan", "Diaz", email, "validpassword1", "v1"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.GONE));

        assertThat(repo.findByEmailAndDeletedAtIsNull(email)).isEmpty();
    }

    @Test
    void registration_without_accepting_the_current_terms_returns_400() {
        String email = uniqueEmail("no-terms");

        assertThatThrownBy(() -> registration.registerStudent("Ana", "Perez", uniqueLegajo(), email,
                "validpassword1", "PROG4-2026-A1", null))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() -> registration.registerStudent("Ana", "Perez", uniqueLegajo(), email,
                "validpassword1", "PROG4-2026-A1", "v0-old"))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));

        assertThat(repo.findByEmailAndDeletedAtIsNull(email)).isEmpty();
    }

    @Test
    void a_password_that_does_not_meet_the_policy_returns_400() {
        String email = uniqueEmail("weak-password");

        assertThatThrownBy(() -> registration.registerStudent("Ana", "Perez", uniqueLegajo(), email,
                "short", "PROG4-2026-A1", currentTermsVersion()))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void two_registrations_with_the_same_active_email_fail_with_conflict() {
        String email = uniqueEmail("duplicate");
        registration.registerStudent("Ana", "Perez", uniqueLegajo(), email,
                "validpassword1", "PROG4-2026-A1", currentTermsVersion());

        assertThatThrownBy(() -> registration.registerStudent("Other", "Name", uniqueLegajo(), email,
                "validpassword1", "PROG4-2026-A1", currentTermsVersion()))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT));
    }

    /**
     * HU #888: two sign-ups racing for an e-mail that a deactivated account
     * used to hold. Both can pass the findByEmail check in the service before
     * either commits, so only uq_users_active_email can stop the second one:
     * this is the test that proves the DATABASE is the real guard (DEC-21).
     */
    @Test
    void two_CONCURRENT_registrations_with_the_same_email_leave_one_active_account() throws Exception {
        String email = uniqueEmail("concurrent");
        User old = repo.saveAndFlush(
                User.create("Old", "Account", email, "$2a$12$h", Role.STUDENT, "v1"));
        old.deactivate();
        repo.saveAndFlush(old);

        var pool = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        var losers = new ConcurrentLinkedQueue<RuntimeException>();
        List<Future<?>> attempts = new ArrayList<>();

        for (String legajo : List.of(uniqueLegajo(), uniqueLegajo())) {
            attempts.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                try {
                    registration.registerStudent("Ana", "Perez", legajo, email,
                            "validpassword1", "PROG4-2026-A1", currentTermsVersion());
                    successes.incrementAndGet();
                } catch (RuntimeException e) {
                    losers.add(e);
                }
                return null;
            }));
        }
        ready.await();
        start.countDown();
        for (Future<?> attempt : attempts) {
            attempt.get(30, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertThat(successes.get()).isEqualTo(1);
        // The loser either saw the winner's row (409 from the service) or
        // slipped past that check and hit the unique key. Anything else is a
        // real failure, not a lost race.
        assertThat(losers).singleElement().satisfiesAnyOf(
                e -> assertThat(e).isInstanceOf(DataIntegrityViolationException.class),
                e -> assertThat(e).isInstanceOfSatisfying(ApiException.class,
                        api -> assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT)));
        assertThat(repo.findByEmailAndDeletedAtIsNull(email)).get()
                .extracting(User::getId).isNotEqualTo(old.getId());
        assertThat(repo.findById(old.getId())).get()
                .extracting(User::getDeletedAt).isNotNull();
    }

    @Test
    void a_student_with_a_non_institutional_domain_is_rejected() {
        // The test profile allows utn.edu.ar; gmail.com is outside it.
        String email = "outsider-" + UUID.randomUUID() + "@gmail.com";

        assertThatThrownBy(() -> registration.registerStudent("Ana", "Perez", uniqueLegajo(), email,
                "validpassword1", "PROG4-2026-A1", currentTermsVersion()))
                .isInstanceOf(ApiException.class)
                .hasFieldOrPropertyWithValue("type", ErrorTypes.EMAIL_NOT_WHITELISTED)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        assertThat(repo.findByEmailAndDeletedAtIsNull(email)).isEmpty();
    }

    @Test
    void email_is_normalized_to_lowercase_during_registration() {
        String email = uniqueEmail("uppercase");
        registration.registerStudent("Ana", "Perez", uniqueLegajo(), email.toUpperCase(),
                "validpassword1", "PROG4-2026-A1", currentTermsVersion());

        assertThat(repo.findByEmailAndDeletedAtIsNull(email)).isPresent();
    }
}
