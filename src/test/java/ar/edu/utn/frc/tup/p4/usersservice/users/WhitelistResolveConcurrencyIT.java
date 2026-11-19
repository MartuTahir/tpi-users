package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.support.FakeBackoffice;
import org.springframework.context.annotation.Import;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.WhitelistRequestRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A whitelist request is resolved exactly once. Two admins racing on the same
 * request must produce one winner and a clean 400 for the rest, never a 500.
 */
@Import(FakeBackoffice.Config.class)
class WhitelistResolveConcurrencyIT extends AbstractIntegrationTest {

    @Autowired ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder packSeeder;
    @Autowired ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment initialPacks;

    /** Gives the saved account the factory pack of its role, as account creation does. */
    private User withPack(User saved) {
        packSeeder.seed();
        initialPacks.forRole(saved.getId(), saved.getRole());
        return saved;
    }

    /** Upper bound for the whole race, so a hang fails instead of blocking the build. */
    private static final int TIMEOUT_SECONDS = 30;
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired WhitelistService whitelist;
    @Autowired WhitelistRequestRepository requests;
    @Autowired UserRepository repo;
    @Autowired JdbcTemplate jdbc;

    private UUID createActive(Role role, String email) {
        User user = User.createForOrganization(TUP_ID, "N", "A", email, "$2a$12$h", role, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return withPack(repo.saveAndFlush(user)).getId();
    }

    private UUID professorId() {
        return createActive(Role.PROFESSOR, "prof-" + UUID.randomUUID() + "@frc.utn.edu.ar");
    }

    private UUID adminId() {
        return createActive(Role.ADMIN, "adm-" + UUID.randomUUID() + "@frc.utn.edu.ar");
    }

    /** Resolves the request once per entry of {@code approvals}, all at the same time. */
    private List<Throwable> resolveConcurrently(UUID requestId, List<Boolean> approvals) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(approvals.size());
        CountDownLatch ready = new CountDownLatch(approvals.size());
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<Throwable>> attempts = new ArrayList<>();
            for (boolean approve : approvals) {
                UUID admin = adminId();
                Callable<Throwable> attempt = () -> {
                    ready.countDown();
                    go.await();
                    try {
                        whitelist.resolve(admin, requestId, approve, approve ? null : "not applicable");
                        return null;
                    } catch (Throwable failure) {
                        return failure;
                    }
                };
                attempts.add(pool.submit(attempt));
            }
            ready.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            go.countDown();

            List<Throwable> failures = new ArrayList<>();
            for (Future<Throwable> attempt : attempts) {
                Throwable failure = attempt.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                if (failure != null) {
                    failures.add(failure);
                }
            }
            return failures;
        } finally {
            pool.shutdownNow();
        }
    }

    private long activeEntriesFor(String email) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM email_whitelist WHERE email = ? AND deleted_at IS NULL", Long.class, email);
    }

    @Test
    void concurrent_approvals_of_the_same_request_yield_one_winner_and_clean_400s() throws Exception {
        String email = "race-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        UUID requestId = whitelist.request(professorId(), email, "is the course chair");

        List<Throwable> failures = resolveConcurrently(requestId, List.of(true, true, true, true));

        assertThat(failures).hasSize(3).allSatisfy(failure -> assertThat(failure)
                .isInstanceOfSatisfying(ApiException.class, api -> {
                    assertThat(api.getType()).isEqualTo(ErrorTypes.VALIDATION);
                    assertThat(api.getCode()).isIn(UsersErrorCode.USERS_WHITELIST_REQUEST_ALREADY_RESOLVED,
                            UsersErrorCode.USERS_EMAIL_ALREADY_WHITELISTED);
                    assertThat(api.getErrors()).isEmpty();
                }));
        assertThat(activeEntriesFor(email)).isEqualTo(1);
        assertThat(requests.findById(requestId)).get()
                .extracting(r -> r.getStatus()).isEqualTo(RequestStatus.APPROVED);
    }

    @Test
    void an_approval_racing_a_rejection_leaves_the_request_and_the_whitelist_consistent() throws Exception {
        String email = "race-" + UUID.randomUUID() + "@frc.utn.edu.ar";
        UUID requestId = whitelist.request(professorId(), email, "is the course chair");

        List<Throwable> failures = resolveConcurrently(requestId, List.of(true, false));

        assertThat(failures).hasSize(1).allSatisfy(failure -> assertThat(failure)
                .isInstanceOfSatisfying(ApiException.class,
                        api -> assertThat(api.getType()).isEqualTo(ErrorTypes.VALIDATION)));
        RequestStatus status = requests.findById(requestId).orElseThrow().getStatus();
        assertThat(activeEntriesFor(email)).isEqualTo(status == RequestStatus.APPROVED ? 1 : 0);
    }

    @Test
    void resolving_an_already_resolved_request_is_a_validation_error() {
        UUID requestId = whitelist.request(professorId(), "once-" + UUID.randomUUID() + "@frc.utn.edu.ar", "reason");
        whitelist.resolve(adminId(), requestId, true, null);

        assertThatThrownBy(() -> whitelist.resolve(adminId(), requestId, true, null))
                .isInstanceOfSatisfying(ApiException.class, api -> {
                    assertThat(api.getType()).isEqualTo(ErrorTypes.VALIDATION);
                    assertThat(api.getStatus().value()).isEqualTo(400);
                    assertThat(api.getCode()).isEqualTo(UsersErrorCode.USERS_WHITELIST_REQUEST_ALREADY_RESOLVED);
                    assertThat(api.getMessage()).isEqualTo("The request has already been resolved.");
                    assertThat(api.getErrors()).isEmpty();
                });
    }

    @Test
    void rejecting_without_a_reason_is_a_validation_error() {
        UUID requestId = whitelist.request(professorId(), "noreason-" + UUID.randomUUID() + "@frc.utn.edu.ar", "reason");

        assertThatThrownBy(() -> whitelist.resolve(adminId(), requestId, false, "  "))
                .isInstanceOfSatisfying(ApiException.class,
                        api -> assertThat(api.getType()).isEqualTo(ErrorTypes.VALIDATION));
    }
}
