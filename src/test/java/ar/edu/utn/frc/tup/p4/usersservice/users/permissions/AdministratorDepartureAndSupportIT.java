package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.SupportGrant;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException.Rule;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.SupportGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The departure of an administrator and the permissions of a support session. */
class AdministratorDepartureAndSupportIT extends AbstractIntegrationTest {

    @Autowired private OrganizationRepository organizations;
    @Autowired private UserRepository users;
    @Autowired private SupportGrantRepository grants;
    @Autowired private FactoryPackSeeder seeder;
    @Autowired private InitialPackAssignment initial;
    @Autowired private AdministratorGuard guard;
    @Autowired private EffectivePermissionService effective;
    @Autowired private PlatformTransactionManager transactions;

    @BeforeEach
    void seedSystemPacks() {
        seeder.seed();
    }

    private UUID organization() {
        String slug = "d" + UUID.randomUUID().toString().substring(0, 8);
        return organizations.save(Organization.create(slug, "Org " + slug)).getId();
    }

    private UUID account(UUID organizationId, Role role) {
        User user = User.createForOrganization(organizationId, "Test", "Account",
                "d-" + UUID.randomUUID() + "@utn.edu.ar", "hash", role, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return users.save(user).getId();
    }

    private UUID orgAdmin(UUID organizationId) {
        UUID id = account(organizationId, Role.ADMIN);
        initial.give(id, FactoryPack.ORG_ADMIN);
        return id;
    }

    private TransactionTemplate readCommitted() {
        TransactionTemplate template = new TransactionTemplate(transactions);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return template;
    }

    private void leave(UUID organizationId, UUID leaving) {
        readCommitted().executeWithoutResult(status -> {
            guard.requireRemainsWithout(organizationId, leaving);
            User user = users.findById(leaving).orElseThrow();
            user.deactivate();
            users.saveAndFlush(user);
        });
    }

    @Test
    void theLastAdministratorCannotLeaveButOneOfTwoCan() {
        UUID org = organization();
        UUID only = orgAdmin(org);

        assertThatThrownBy(() -> leave(org, only)).isInstanceOfSatisfying(PermissionRuleException.class,
                e -> assertThat(e.rule()).isEqualTo(Rule.LAST_ORG_ADMIN));
        assertThat(users.findById(only).orElseThrow().getAccountStatus()).isEqualTo(AccountStatus.ACTIVE);

        UUID second = orgAdmin(org);
        leave(org, only);
        assertThat(users.findById(only).orElseThrow().getAccountStatus()).isEqualTo(AccountStatus.DEACTIVATED);
        assertThatThrownBy(() -> leave(org, second)).isInstanceOf(PermissionRuleException.class);
    }

    @RepeatedTest(5)
    void twoAdministratorsDeactivatingEachOtherAtTheSameTimeLeaveOne() throws Exception {
        UUID org = organization();
        UUID first = orgAdmin(org);
        UUID second = orgAdmin(org);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<String> firstLeaves = () -> attempt(go, () -> leave(org, first));
            Callable<String> secondLeaves = () -> attempt(go, () -> leave(org, second));
            List<Future<String>> results = List.of(pool.submit(firstLeaves), pool.submit(secondLeaves));
            go.countDown();

            assertThat(List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder("ok", "last");
            long active = Set.of(first, second).stream()
                    .filter(id -> users.findById(id).orElseThrow().getAccountStatus() == AccountStatus.ACTIVE).count();
            assertThat(active).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    private static String attempt(CountDownLatch go, Runnable action) throws InterruptedException {
        go.await();
        try {
            action.run();
            return "ok";
        } catch (PermissionRuleException e) {
            return e.rule() == Rule.LAST_ORG_ADMIN ? "last" : e.rule().name();
        }
    }

    private UUID superAdmin() {
        UUID id = account(null, Role.ADMIN);
        initial.give(id, FactoryPack.PLATFORM_SUPER_ADMIN);
        return id;
    }

    private SupportGrant grant(UUID platformUser, UUID organizationId, Duration sessionFor) {
        Instant now = Instant.now();
        SupportGrant grant = SupportGrant.create(platformUser, organizationId, "support case", platformUser, now,
                now.plus(Duration.ofHours(1)));
        grant.replaceSession(UUID.randomUUID(), now.plus(sessionFor));
        return grants.save(grant);
    }

    @Test
    void withoutASupportSessionAPlatformAccountKeepsItsPlatformPermissions() {
        UUID org = organization();
        UUID platform = superAdmin();
        Instant now = Instant.now();
        grants.save(SupportGrant.create(platform, org, "no session yet", platform, now, now.plus(Duration.ofHours(1))));

        EffectivePermissionService.Snapshot snapshot = effective.snapshot(platform).orElseThrow();

        assertThat(snapshot.organizationId()).isNull();
        assertThat(snapshot.permissions()).contains(UsersPermissions.PLATFORM_ORGANIZATION_WRITE);
    }

    @Test
    void duringASupportSessionTheAnswerIsTheGrantedOrganizationAndOnlyReadPermissions() {
        UUID org = organization();
        UUID platform = superAdmin();
        grant(platform, org, Duration.ofMinutes(30));

        EffectivePermissionService.Snapshot snapshot = effective.snapshot(platform).orElseThrow();

        assertThat(snapshot.organizationId()).isEqualTo(org);
        assertThat(snapshot.permissions()).contains(UsersPermissions.USERS_READ, UsersPermissions.AUDIT_READ,
                UsersPermissions.PACK_READ);
        assertThat(snapshot.permissions()).allMatch(code -> code.endsWith(".read"));
        assertThat(snapshot.permissions()).doesNotContain(UsersPermissions.USERS_WRITE,
                UsersPermissions.ACCESS_WRITE, UsersPermissions.PLATFORM_ORGANIZATION_WRITE);
    }

    @Test
    void anExpiredSessionARevokedGrantOrASuspendedOrganizationGiveNoSupportAccess() {
        UUID org = organization();
        UUID expired = superAdmin();
        grant(expired, org, Duration.ofMillis(1));
        sleep(50);
        assertThat(effective.snapshot(expired).orElseThrow().organizationId()).isNull();

        UUID revoked = superAdmin();
        SupportGrant live = grant(revoked, org, Duration.ofMinutes(30));
        live.revoke(revoked, Instant.now());
        grants.saveAndFlush(live);
        assertThat(effective.snapshot(revoked).orElseThrow().organizationId()).isNull();

        UUID suspendedOrg = organization();
        Organization organization = organizations.findById(suspendedOrg).orElseThrow();
        organization.suspend();
        organizations.save(organization);
        UUID inSuspended = superAdmin();
        grant(inSuspended, suspendedOrg, Duration.ofMinutes(30));
        EffectivePermissionService.Snapshot snapshot = effective.snapshot(inSuspended).orElseThrow();
        assertThat(snapshot.organizationId()).isEqualTo(suspendedOrg);
        assertThat(snapshot.permissions()).isEmpty();
    }

    @Test
    void anAccountWithoutTheSupportPermissionGetsNothingFromAGrant() {
        UUID org = organization();
        UUID plain = account(null, Role.ADMIN);
        grant(plain, org, Duration.ofMinutes(30));

        EffectivePermissionService.Snapshot snapshot = effective.snapshot(plain).orElseThrow();

        assertThat(snapshot.organizationId()).isNull();
        assertThat(snapshot.permissions()).isEmpty();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
