package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionCatalogSeenCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException.Rule;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionAuditRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionCatalogSeenCodeRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Instant;
import java.util.HashSet;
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

class PermissionAdministrationIT extends AbstractIntegrationTest {

    @Autowired private OrganizationRepository organizations;
    @Autowired private UserRepository users;
    @Autowired private PermissionPackRepository packs;
    @Autowired private UserPackAssignmentRepository assignments;
    @Autowired private FactoryPackSeeder seeder;
    @Autowired private InitialPackAssignment initial;
    @Autowired private PermissionAdministration administration;
    @Autowired private EffectivePermissionService effective;
    @Autowired private PermissionAuditRepository audit;
    @Autowired private PermissionCatalogSeenCodeRepository seen;

    @BeforeEach
    void seedSystemPacks() {
        seeder.seed();
    }

    private UUID organization() {
        String slug = "o" + UUID.randomUUID().toString().substring(0, 8);
        return organizations.save(Organization.create(slug, "Org " + slug)).getId();
    }

    private UUID account(UUID organizationId, Role role) {
        User user = User.createForOrganization(organizationId, "Test", "Account",
                "p-" + UUID.randomUUID() + "@utn.edu.ar", "hash", role, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return users.save(user).getId();
    }

    private UUID orgAdmin(UUID organizationId) {
        UUID id = account(organizationId, Role.ADMIN);
        initial.give(id, FactoryPack.ORG_ADMIN);
        return id;
    }

    private UUID systemPack(FactoryPack pack) {
        return packs.findByKeyAndOrganizationIdIsNullAndDeletedAtIsNull(pack.name()).orElseThrow().getId();
    }

    private Set<String> permissionsOf(UUID userId) {
        return effective.snapshot(userId).orElseThrow().permissions();
    }

    private static void assertRule(Runnable action, Rule rule) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(PermissionRuleException.class,
                e -> assertThat(e.rule()).isEqualTo(rule));
    }

    @Test
    void theRolePackGivesTheAccessOfTheRoleAndAnUnknownAccountHasNoSnapshot() {
        UUID org = organization();
        UUID professor = account(org, Role.PROFESSOR);
        initial.forRole(professor, Role.PROFESSOR);

        assertThat(permissionsOf(professor)).containsExactlyInAnyOrderElementsOf(
                packs.findById(systemPack(FactoryPack.PROFESSOR)).orElseThrow().getPermissions());
        assertThat(effective.snapshot(UUID.randomUUID())).isEmpty();
    }

    @Test
    void anAccountThatIsNotActiveOrWhoseOrganizationIsSuspendedHasNothing() {
        UUID org = organization();
        UUID gestor = account(org, Role.GESTOR);
        initial.forRole(gestor, Role.GESTOR);
        assertThat(permissionsOf(gestor)).isNotEmpty();

        Organization organization = organizations.findById(org).orElseThrow();
        organization.suspend();
        organizations.save(organization);

        assertThat(permissionsOf(gestor)).isEmpty();
    }

    @Test
    void anAdministratorClearsADenialOnlyForAPermissionTheyHold() {
        UUID org = organization();
        UUID admin = orgAdmin(org);
        UUID gestor = account(org, Role.GESTOR);
        initial.forRole(gestor, Role.GESTOR);
        String outsideTheirPack = "theoretical-challenge.item.read";
        long before = effective.snapshot(gestor).orElseThrow().version();

        administration.denyPermission(admin, gestor, outsideTheirPack);
        administration.denyPermission(admin, gestor, UsersPermissions.USERS_READ);

        assertThat(permissionsOf(gestor)).doesNotContain(outsideTheirPack, UsersPermissions.USERS_READ);
        assertThat(effective.snapshot(gestor).orElseThrow().version()).isGreaterThan(before);
        assertRule(() -> administration.clearPermission(admin, gestor, outsideTheirPack), Rule.ESCALATION);
        assertThat(permissionsOf(gestor)).doesNotContain(outsideTheirPack);
        administration.clearPermission(admin, gestor, UsersPermissions.USERS_READ);
        assertThat(permissionsOf(gestor)).contains(UsersPermissions.USERS_READ);
    }

    @Test
    void nobodyGrantsWhatTheyLack() {
        UUID org = organization();
        UUID admin = orgAdmin(org);
        UUID actor = account(org, Role.STUDENT);
        UUID student = account(org, Role.STUDENT);
        administration.addPermission(admin, actor, UsersPermissions.ACCESS_WRITE);
        administration.addPermission(admin, actor, UsersPermissions.PACK_WRITE);

        UUID customPack = administration.createPack(admin, "Custom reader", null,
                Set.of(UsersPermissions.USERS_READ)).getId();
        assertRule(() -> administration.assignPack(actor, student, customPack), Rule.ESCALATION);
        assertRule(() -> administration.addPermission(actor, student, UsersPermissions.AUDIT_READ), Rule.ESCALATION);
        assertRule(() -> administration.createPack(actor, "Mine", null,
                Set.of(UsersPermissions.USERS_READ)), Rule.ESCALATION);
        assertRule(() -> administration.addPermission(actor, actor, UsersPermissions.USERS_READ), Rule.ESCALATION);
    }

    @Test
    void anOrganizationAdministratorCanAssignAFactoryRolePackThatContainsPermissionsTheyLack() {
        UUID org = organization();
        UUID admin = orgAdmin(org);
        UUID student = account(org, Role.STUDENT);
        initial.forRole(student, Role.STUDENT);

        assertThat(permissionsOf(admin)).doesNotContain("users.whitelist-requests.write");

        administration.assignPack(admin, student, systemPack(FactoryPack.PROFESSOR));

        assertThat(permissionsOf(student)).containsAll(FactoryPack.PROFESSOR.permissions());
    }

    @Test
    void anOrganizationAccountNeverReceivesAPlatformPermissionOrPack() {
        UUID org = organization();
        UUID admin = orgAdmin(org);
        UUID student = account(org, Role.STUDENT);

        assertRule(() -> administration.addPermission(admin, student, UsersPermissions.PLATFORM_ORGANIZATION_WRITE),
                Rule.WRONG_SCOPE);
        assertRule(() -> administration.assignPack(admin, student, systemPack(FactoryPack.PLATFORM_SUPER_ADMIN)),
                Rule.WRONG_SCOPE);
        assertRule(() -> administration.createPack(admin, "Bad", null,
                Set.of(UsersPermissions.PLATFORM_ORGANIZATION_WRITE)), Rule.WRONG_SCOPE);
        assertRule(() -> administration.addPermission(admin, student, "users.nothing.read"),
                Rule.UNKNOWN_PERMISSION);
    }

    @Test
    void aResourceOfAnotherOrganizationIsAnsweredAsMissing() {
        UUID orgA = organization();
        UUID orgB = organization();
        UUID adminA = orgAdmin(orgA);
        UUID studentB = account(orgB, Role.STUDENT);
        UUID packB = administration.createPack(orgAdmin(orgB), "Pack B", null,
                Set.of(UsersPermissions.USERS_READ)).getId();
        UUID studentA = account(orgA, Role.STUDENT);

        assertRule(() -> administration.assignPack(adminA, studentB, systemPack(FactoryPack.STUDENT)), Rule.NOT_FOUND);
        assertRule(() -> administration.assignPack(adminA, studentA, packB), Rule.NOT_FOUND);
        assertRule(() -> administration.deletePack(adminA, packB), Rule.NOT_FOUND);
    }

    @Test
    void theLastAdministratorCannotBeRemovedOrDeniedAndTheChangeIsRolledBack() {
        UUID org = organization();
        UUID only = orgAdmin(org);
        UUID adminPack = systemPack(FactoryPack.ORG_ADMIN);

        assertRule(() -> administration.unassignPack(only, only, adminPack), Rule.LAST_ORG_ADMIN);
        assertRule(() -> administration.denyPermission(only, only, UsersPermissions.ACCESS_WRITE),
                Rule.LAST_ORG_ADMIN);
        assertThat(permissionsOf(only)).contains(UsersPermissions.ACCESS_WRITE, UsersPermissions.PACK_WRITE);

        UUID second = orgAdmin(org);
        administration.unassignPack(second, only, adminPack);
        assertThat(permissionsOf(only)).doesNotContain(UsersPermissions.PACK_WRITE);
    }

    @Test
    void aCopyOfTheAdministratorPackDoesNotKeepTheOrganizationAlive() {
        UUID org = organization();
        UUID only = orgAdmin(org);
        UUID copy = administration.copyPack(only, systemPack(FactoryPack.ORG_ADMIN), "Copy").getId();
        UUID holder = account(org, Role.STUDENT);
        administration.assignPack(only, holder, copy);

        assertThat(packs.findById(copy).orElseThrow().getKind()).isEqualTo(PermissionPack.Kind.CUSTOM);
        assertRule(() -> administration.unassignPack(only, only, systemPack(FactoryPack.ORG_ADMIN)),
                Rule.LAST_ORG_ADMIN);
    }

    @RepeatedTest(8)
    void twoAdministratorsRemovingEachOtherAtTheSameTimeLeaveOne() throws Exception {
        UUID org = organization();
        UUID first = orgAdmin(org);
        UUID second = orgAdmin(org);
        UUID adminPack = systemPack(FactoryPack.ORG_ADMIN);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<String> firstRemovesSecond = () -> attempt(go, () -> administration.unassignPack(first, second,
                    adminPack));
            Callable<String> secondRemovesFirst = () -> attempt(go, () -> administration.unassignPack(second, first,
                    adminPack));
            List<Future<String>> results = List.of(pool.submit(firstRemovesSecond), pool.submit(secondRemovesFirst));
            go.countDown();
            List<String> outcomes = List.of(results.get(0).get(), results.get(1).get());

            assertThat(outcomes).containsExactlyInAnyOrder("ok", "last");
            assertThat(assignments.findUserIdsByPackId(adminPack)).filteredOn(id -> id.equals(first) || id.equals(second))
                    .hasSize(1);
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

    @Test
    void editingAnAssignedPackAdvancesEveryHolderAndASystemPackCannotBeEdited() {
        UUID org = organization();
        UUID admin = orgAdmin(org);
        UUID pack = administration.createPack(admin, "Readers", "Read only",
                Set.of(UsersPermissions.USERS_READ)).getId();
        UUID holder = account(org, Role.STUDENT);
        administration.assignPack(admin, holder, pack);
        long before = effective.snapshot(holder).orElseThrow().version();

        administration.replacePackPermissions(admin, pack,
                Set.of(UsersPermissions.USERS_READ, UsersPermissions.WHITELIST_READ));

        assertThat(permissionsOf(holder)).containsExactlyInAnyOrder(UsersPermissions.USERS_READ,
                UsersPermissions.WHITELIST_READ);
        assertThat(effective.snapshot(holder).orElseThrow().version()).isGreaterThan(before);
        assertRule(() -> administration.replacePackPermissions(admin, systemPack(FactoryPack.ADMIN), Set.of()),
                Rule.NOT_FOUND);
        assertRule(() -> administration.deletePack(admin, pack), Rule.CONFLICT);
        assertRule(() -> administration.createPack(admin, "READERS", null, Set.of()), Rule.PACK_NAME_TAKEN);
    }

    @Test
    void aPackNobodyHoldsCanBeDeletedAndItsNameReused() {
        UUID org = organization();
        UUID admin = orgAdmin(org);
        UUID pack = administration.createPack(admin, "Temp", null, Set.of()).getId();

        administration.deletePack(admin, pack);

        assertThat(administration.createPack(admin, "Temp", null, Set.of())).isNotNull();
    }

    @Test
    void aPackGetsAGeneratedKeyAndItsNameIsUniqueInsideItsOrganization() {
        UUID org = organization();
        UUID admin = orgAdmin(org);

        PermissionPack created = administration.createPack(admin, "Tutorías", null, Set.of());

        assertThat(created.getKey()).matches("PACK_[0-9a-f]{32}");
        assertRule(() -> administration.createPack(admin, " TUTORIAS ", null, Set.of()), Rule.PACK_NAME_TAKEN);
        assertRule(() -> administration.copyPack(admin, created.getId(), "tutorías"), Rule.PACK_NAME_TAKEN);
        assertRule(() -> administration.createPack(admin, "Profesor", null, Set.of()), Rule.PACK_NAME_TAKEN);
        assertThat(administration.createPack(orgAdmin(organization()), "Tutorías", null, Set.of())).isNotNull();
    }

    @Test
    void theUniqueIndexRefusesARepeatedNameThatSkipsTheCheck() {
        UUID org = organization();
        packs.saveAndFlush(PermissionPack.custom(org, "first-key", "Same name", Set.of(), null, null, Instant.now()));
        PermissionPack repeated = PermissionPack.custom(org, "second-key", "same name", Set.of(), null, null,
                Instant.now());

        assertThatThrownBy(() -> packs.saveAndFlush(repeated)).isInstanceOfSatisfying(
                DataIntegrityViolationException.class, e -> assertThat(e.getMostSpecificCause().getMessage())
                        .contains("uq_permission_packs_active_name"));
    }

    @Test
    void theSeederAddsOnlyCodesItHasNotSeenAndMovesTheHoldersToANewVersion() {
        UUID org = organization();
        UUID professor = account(org, Role.PROFESSOR);
        initial.forRole(professor, Role.PROFESSOR);
        long before = effective.snapshot(professor).orElseThrow().version();
        PermissionPack pack = packs.findById(systemPack(FactoryPack.PROFESSOR)).orElseThrow();
        Set<String> original = pack.getPermissions();
        String removedByAnAdministrator = "users.whitelist-requests.write";
        String notSeenYet = "users.directory.read";
        Set<String> remaining = new HashSet<>(original);
        remaining.removeAll(Set.of(removedByAnAdministrator, notSeenYet));
        pack.replacePermissions(remaining, Instant.now());
        packs.saveAndFlush(pack);
        seen.deleteById(new PermissionCatalogSeenCode.Key(FactoryPack.PROFESSOR.name(), notSeenYet));

        try {
            seeder.seed();

            assertThat(permissionsOf(professor)).contains(notSeenYet).doesNotContain(removedByAnAdministrator);
            assertThat(effective.snapshot(professor).orElseThrow().version()).isGreaterThan(before);
        } finally {
            // System packs are shared by every test of the run.
            PermissionPack changed = packs.findById(pack.getId()).orElseThrow();
            changed.replacePermissions(original, Instant.now());
            packs.saveAndFlush(changed);
        }
    }

    @Test
    void theRoutineGivesTheRolePackOnceAndNeverTheAdministratorPackByRole() {
        UUID org = organization();
        UUID gestor = account(org, Role.GESTOR);

        initial.forRole(gestor, Role.GESTOR);
        long version = effective.snapshot(gestor).orElseThrow().version();
        initial.forRole(gestor, Role.GESTOR);

        assertThat(effective.snapshot(gestor).orElseThrow().version()).isEqualTo(version);
        assertThat(permissionsOf(gestor)).doesNotContain(UsersPermissions.PACK_WRITE);
        assertThat(permissionsOf(gestor)).hasSize(FactoryPack.GESTOR.permissions().size());
    }

    @Test
    void everyEffectiveChangeLeavesAnAuditLineAndAnEventButARejectedOneLeavesNothing() {
        UUID org = organization();
        UUID admin = orgAdmin(org);
        UUID student = account(org, Role.STUDENT);
        long events = countOutboxEvents(student, "PERMISSIONS_CHANGED");

        administration.addPermission(admin, student, UsersPermissions.USERS_READ);

        assertThat(countOutboxEvents(student, "PERMISSIONS_CHANGED")).isEqualTo(events + 1);
        JsonNode envelope = outboxEnvelope(findOutboxEvent(student, "PERMISSIONS_CHANGED"));
        assertThat(envelope.get("payload").get("scope").asText()).isEqualTo("user");
        assertThat(envelope.get("payload").get("user_id").asText()).isEqualTo(student.toString());
        assertThat(envelope.get("payload").has("permissions")).isFalse();
        assertThat(audit.findByTargetUserId(student)).singleElement().satisfies(entry -> {
            assertThat(entry.getOperation()).isEqualTo("permission added");
            assertThat(entry.getVersionAfter()).isEqualTo(effective.snapshot(student).orElseThrow().version());
        });

        long auditBefore = audit.findByTargetUserId(student).size();
        UUID weak = account(org, Role.STUDENT);
        administration.addPermission(admin, weak, UsersPermissions.ACCESS_WRITE);
        assertRule(() -> administration.addPermission(weak, student, UsersPermissions.AUDIT_READ), Rule.ESCALATION);
        assertThat(audit.findByTargetUserId(student)).hasSize((int) auditBefore);
        assertThat(countOutboxEvents(student, "PERMISSIONS_CHANGED")).isEqualTo(events + 1);
    }

    @Test
    void editingAPackLeavesOneEventForThePackNotOnePerHolder() {
        UUID org = organization();
        UUID admin = orgAdmin(org);
        UUID pack = administration.createPack(admin, "Events", null, Set.of()).getId();
        administration.assignPack(admin, account(org, Role.STUDENT), pack);
        administration.assignPack(admin, account(org, Role.STUDENT), pack);

        administration.replacePackPermissions(admin, pack, Set.of(UsersPermissions.USERS_READ));

        assertThat(countOutboxEvents(pack, "PERMISSIONS_CHANGED")).isEqualTo(1);
        assertThat(outboxPayload(findOutboxEvent(pack, "PERMISSIONS_CHANGED")).get("scope").asText())
                .isEqualTo("pack");
    }

    @Test
    void anAdministratorCanRemoveADenialTheySetOnThemselvesButNotOneSetByAnother() {
        UUID org = organization();
        UUID first = orgAdmin(org);
        UUID second = orgAdmin(org);
        UUID professor = account(org, Role.PROFESSOR);
        initial.forRole(professor, Role.PROFESSOR);

        administration.denyPermission(first, first, UsersPermissions.ACCESS_WRITE);
        assertThat(permissionsOf(first)).doesNotContain(UsersPermissions.ACCESS_WRITE);

        administration.clearPermission(first, first, UsersPermissions.ACCESS_WRITE);
        assertThat(permissionsOf(first)).contains(UsersPermissions.ACCESS_WRITE);

        administration.denyPermission(second, professor, UsersPermissions.USERS_READ);
        assertRule(() -> administration.clearPermission(professor, professor, UsersPermissions.USERS_READ),
                Rule.MISSING_PERMISSION);
        assertThat(permissionsOf(professor)).doesNotContain(UsersPermissions.USERS_READ);
    }

    @Test
    void theOnlyAdministratorCannotDenyThemselvesTheirManagementPermissions() {
        UUID org = organization();
        UUID only = orgAdmin(org);

        assertRule(() -> administration.denyPermission(only, only, UsersPermissions.PACK_WRITE), Rule.LAST_ORG_ADMIN);
        assertRule(() -> administration.denyPermission(only, only, UsersPermissions.ACCESS_WRITE), Rule.LAST_ORG_ADMIN);
        assertThat(permissionsOf(only)).contains(UsersPermissions.PACK_WRITE, UsersPermissions.ACCESS_WRITE);
    }
}
