package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.support.FakeBackoffice;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.RegistrationService;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.context.annotation.Import;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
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
 * DEC-50: a legajo is unique across the WHOLE history, unlike the e-mail
 * (DEC-21). Nothing is physically deleted, so a deactivated account keeps its
 * legajo and blocks a new registration. The service check gives the friendly
 * 409; the platform-scoped legajo index is the real guard for these accounts.
 */
@Import({TestRosterStub.Config.class, FakeBackoffice.Config.class})
class LegajoUniquenessIT extends AbstractIntegrationTest {

    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired RegistrationService registration;
    @Autowired UserRepository repo;
    @Autowired TestRosterStub roster;
    @Autowired TermsVersionRepository terms;

    @BeforeEach
    void resetRosterStub() {
        roster.reset();
    }

    /** Reads the live version dynamically; see RegistrationIT for why. */
    private String currentTermsVersion() {
        return terms.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE).orElseThrow().getVersionCode();
    }

    /**
     * The test database is shared and never cleaned, so a fixed legajo from a
     * fixture is a collision waiting to happen (see AbstractIntegrationTest).
     */
    private static String uniqueLegajo() {
        return "L" + UUID.randomUUID().toString().substring(0, 12);
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@frc.utn.edu.ar";
    }

    @Test
    void two_active_students_cannot_share_a_legajo() {
        String legajo = uniqueLegajo();
        registration.registerStudent("Ana", "Perez", legajo, uniqueEmail("owner"),
                "validpassword1", "PROG4-2026-A1", currentTermsVersion(), TUP_ID);

        assertThatThrownBy(() -> registration.registerStudent("Other", "Name", legajo,
                uniqueEmail("intruder"), "validpassword1", "PROG4-2026-A1", currentTermsVersion(), TUP_ID))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getType()).isEqualTo(ErrorTypes.DUPLICATE_LEGAJO);
                });
    }

    @Test
    void a_deactivated_legajo_CANNOT_be_registered_again() {
        String legajo = uniqueLegajo();
        String firstEmail = uniqueEmail("no-reuse-old");
        registration.registerStudent("Ana", "Perez", legajo, firstEmail,
                "validpassword1", "PROG4-2026-A1", currentTermsVersion(), TUP_ID);
        User first = repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(TUP_ID, firstEmail).orElseThrow();
        first.deactivate();
        repo.saveAndFlush(first);

        assertThatThrownBy(() -> registration.registerStudent("Ana", "Perez", legajo,
                uniqueEmail("no-reuse-new"), "validpassword1", "PROG4-2026-A1", currentTermsVersion(), TUP_ID))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getType()).isEqualTo(ErrorTypes.DUPLICATE_LEGAJO);
                });
    }

    @Test
    void the_unique_index_is_the_real_guard_even_after_deactivation() {
        String legajo = uniqueLegajo();
        User first = User.createForOrganization(TUP_ID, "A", "A", uniqueEmail("db-first"),
                "$2a$12$h", Role.STUDENT, "v1");
        first.setLegajo(legajo);
        repo.saveAndFlush(first);
        first.deactivate();
        repo.saveAndFlush(first);

        User second = User.createForOrganization(TUP_ID, "B", "B", uniqueEmail("db-second"),
                "$2a$12$h", Role.STUDENT, "v1");
        second.setLegajo(legajo);

        assertThatThrownBy(() -> repo.saveAndFlush(second))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(failure -> assertThat(failure.getCause())
                        .isInstanceOfSatisfying(ConstraintViolationException.class,
                                cause -> assertThat(cause.getConstraintName()).contains("uq_users_organization_legajo")));
    }

    @Test
    void staff_accounts_without_a_legajo_do_not_collide() {
        // legajo is NULL for PROFESSOR/GESTOR/ADMIN, and MySQL treats every
        // NULL in a unique index as distinct: the key must not block them.
        User p1 = repo.saveAndFlush(
                User.create("P1", "One", uniqueEmail("prof-1"), "$2a$12$h", Role.PROFESSOR, "v1"));
        User p2 = repo.saveAndFlush(
                User.create("P2", "Two", uniqueEmail("prof-2"), "$2a$12$h", Role.PROFESSOR, "v1"));

        assertThat(p1.getId()).isNotEqualTo(p2.getId());
    }

    @Test
    void the_legajo_is_trimmed_before_checking_and_storing() {
        String legajo = uniqueLegajo();
        String email = uniqueEmail("trim");
        registration.registerStudent("Ana", "Perez", "  " + legajo + " ", email,
                "validpassword1", "PROG4-2026-A1", currentTermsVersion(), TUP_ID);

        assertThat(repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(TUP_ID, email)).get()
                .extracting(User::getLegajo).isEqualTo(legajo);
    }

    /**
     * Both registrations can pass the existsByLegajo check before either
     * commits, so only the scoped unique index can stop the second one. The loser must
     * still receive `duplicate-legajo`, not a generic conflict.
     */
    @Test
    void two_CONCURRENT_registrations_with_the_same_legajo_leave_one_active_account() throws Exception {
        String legajo = uniqueLegajo();
        var pool = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        var losers = new ConcurrentLinkedQueue<RuntimeException>();
        List<Future<?>> attempts = new ArrayList<>();

        for (int i = 0; i < 2; i++) {
            String email = uniqueEmail("race-" + i);
            attempts.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                try {
                    registration.registerStudent("Ana", "Perez", legajo, email,
                            "validpassword1", "PROG4-2026-A1", currentTermsVersion(), TUP_ID);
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
        assertThat(losers).singleElement().isInstanceOfSatisfying(ApiException.class,
                api -> {
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(api.getType()).isEqualTo(ErrorTypes.DUPLICATE_LEGAJO);
                });
    }

    /**
     * Two different students who register at the same moment are not rivals, but their e-mail
     * probes lock the same record of the e-mail index when no other account sorts between the two
     * addresses, and MySQL rolls one of them back as a deadlock victim. That registration starts
     * again and goes through: nobody is told about a legajo they do not share.
     */
    @Test
    void two_CONCURRENT_registrations_of_different_students_both_succeed() throws Exception {
        // An account that sorts after both addresses: the probes then queue on a real record of
        // the index, which is the case that picks the transaction still in the probe as the victim.
        User neighbour = User.createForOrganization(TUP_ID, "Zoe", "Zeta", uniqueEmail("zzzz-neighbour"),
                "$2a$12$h", Role.STUDENT, "v1");
        neighbour.setLegajo(uniqueLegajo());
        repo.saveAndFlush(neighbour);
        String pair = "pair-" + UUID.randomUUID();
        var pool = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var failures = new ConcurrentLinkedQueue<RuntimeException>();
        List<String> emails = List.of(pair + "-a@frc.utn.edu.ar", pair + "-b@frc.utn.edu.ar");
        List<Future<?>> attempts = new ArrayList<>();

        for (String email : emails) {
            attempts.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                try {
                    registration.registerStudent("Ana", "Perez", uniqueLegajo(), email,
                            "validpassword1", "PROG4-2026-A1", currentTermsVersion(), TUP_ID);
                } catch (RuntimeException e) {
                    failures.add(e);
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

        assertThat(failures).isEmpty();
        assertThat(emails).allSatisfy(email ->
                assertThat(repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(TUP_ID, email)).isPresent());
    }
}
