package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserEmailScopeGuard;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** MySQL constraints and the clean-start organization seed. */
class OrganizationModelIT extends AbstractIntegrationTest {

    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired UserEmailScopeGuard emailScopeGuard;
    @Autowired PlatformTransactionManager transactionManager;

    @Test
    void a_clean_flyway_start_seeds_tup() {
        assertThat(jdbc.queryForObject(
                "select count(*) from organizations where id = ? and slug = 'tup' "
                        + "and name = 'Tecnicatura Universitaria en Programación' and status = 'ACTIVE'",
                Integer.class, TUP_ID.toString())).isEqualTo(1);
    }

    @Test
    void organization_slugs_must_already_be_lowercase_kebab_case() {
        assertThatThrownBy(() -> ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization
                .create("TUP-Org", "Test"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void an_email_can_be_reused_between_organizations_but_not_inside_one() {
        UUID first = organization("email-a");
        UUID second = organization("email-b");
        String email = uniqueEmail();

        account(first, email, null, null, null);
        account(second, email, null, null, null);

        assertThatThrownBy(() -> account(first, email, null, null, null))
                .isInstanceOf(DataAccessException.class);
        assertThat(users.findByOrganizationIdAndEmailAndDeletedAtIsNull(first, email)).isPresent();
        assertThat(users.findByOrganizationIdAndEmailAndDeletedAtIsNull(second, email)).isPresent();
    }

    @Test
    void a_secondary_email_can_be_reused_between_organizations_but_not_inside_one() {
        UUID first = organization("secondary-a");
        UUID second = organization("secondary-b");
        String secondaryEmail = uniqueEmail();

        account(first, uniqueEmail(), null, secondaryEmail, null);
        account(second, uniqueEmail(), null, secondaryEmail, null);

        assertThatThrownBy(() -> account(first, uniqueEmail(), null, secondaryEmail, null))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void a_legajo_is_reserved_per_organization_even_after_soft_deletion() {
        UUID first = organization("legajo-a");
        UUID second = organization("legajo-b");
        String legajo = "L" + UUID.randomUUID().toString().substring(0, 12);
        UUID deletedUser = account(first, uniqueEmail(), legajo, null, null);
        account(second, uniqueEmail(), legajo, null, null);
        jdbc.update("update users set deleted_at = current_timestamp(6) where id = ?", deletedUser.toString());

        assertThatThrownBy(() -> account(first, uniqueEmail(), legajo, null, null))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void google_identity_is_scoped_to_an_organization() {
        UUID first = organization("google-a");
        UUID second = organization("google-b");
        String sub = "google-" + UUID.randomUUID();
        account(first, uniqueEmail(), null, null, sub);
        account(second, uniqueEmail(), null, null, sub);

        assertThatThrownBy(() -> account(first, uniqueEmail(), null, null, sub))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void git_identity_is_scoped_to_an_organization() {
        UUID firstOrg = organization("git-a");
        UUID secondOrg = organization("git-b");
        UUID firstUser = account(firstOrg, uniqueEmail(), null, null, null);
        UUID secondUser = account(secondOrg, uniqueEmail(), null, null, null);
        UUID duplicateUser = account(firstOrg, uniqueEmail(), null, null, null);
        String externalId = "external-" + UUID.randomUUID();

        gitLink(firstOrg, firstUser, externalId);
        gitLink(secondOrg, secondUser, externalId);
        assertThatThrownBy(() -> gitLink(firstOrg, duplicateUser, externalId))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void platform_and_organization_accounts_cannot_share_an_email_in_either_order() {
        UUID org = organization("platform-email");
        String platformFirst = uniqueEmail();
        account(null, platformFirst, null, null, null);
        assertThatThrownBy(() -> guardedAccount(org, platformFirst))
                .isInstanceOf(ApiException.class);

        String organizationFirst = uniqueEmail();
        account(org, organizationFirst, null, null, null);
        assertThatThrownBy(() -> guardedAccount(null, organizationFirst))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void concurrent_platform_and_organization_claims_cannot_both_commit() throws Exception {
        UUID org = organization("platform-race");
        String email = uniqueEmail();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> platform = executor.submit(() -> tryGuardedAccount(null, email, ready, start));
            Future<Boolean> tenant = executor.submit(() -> tryGuardedAccount(org, email, ready, start));
            ready.await();
            start.countDown();
            assertThat((platform.get() ? 1 : 0) + (tenant.get() ? 1 : 0)).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    private void guardedAccount(UUID organizationId, String email) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            emailScopeGuard.assertAvailable(organizationId, email, UUID.randomUUID());
            account(organizationId, email, null, null, null);
        });
    }

    private boolean tryGuardedAccount(UUID organizationId, String email, CountDownLatch ready, CountDownLatch start) {
        ready.countDown();
        try {
            start.await();
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                emailScopeGuard.assertAvailable(organizationId, email, UUID.randomUUID());
                account(organizationId, email, null, null, null);
            });
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (RuntimeException conflict) {
            return false;
        }
    }

    private UUID organization(String slugPrefix) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into organizations (id, slug, name, status, created_at, updated_at) "
                        + "values (?, ?, ?, 'ACTIVE', current_timestamp(6), current_timestamp(6))",
                id.toString(), slugPrefix + "-" + UUID.randomUUID().toString().substring(0, 8), slugPrefix);
        return id;
    }

    private UUID account(UUID organizationId, String email, String legajo, String secondaryEmail, String googleSub) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into users (id, organization_id, first_names, last_names, legajo, email, "
                        + "secondary_email, google_sub, google_email, password_hash, role, account_status, "
                        + "created_at, updated_at) values (?, ?, 'Test', 'User', ?, ?, ?, ?, ?, '$2a$12$h', "
                        + "'STUDENT', 'ACTIVE', current_timestamp(6), current_timestamp(6))",
                id.toString(), organizationId == null ? null : organizationId.toString(), legajo, email,
                secondaryEmail, googleSub, googleSub == null ? null : email + ".google");
        return id;
    }

    private void gitLink(UUID organizationId, UUID userId, String externalId) {
        jdbc.update("insert into user_git_provider_links (id, user_id, provider, external_user_id, username, "
                        + "organization_id, created_at, updated_at) "
                        + "values (?, ?, 'GITHUB', ?, 'octocat', ?, current_timestamp(6), current_timestamp(6))",
                UUID.randomUUID().toString(), userId.toString(), externalId, organizationId.toString());
    }

    private static String uniqueEmail() {
        return "org-" + UUID.randomUUID() + "@example.test";
    }
}
