package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.config.PermissionCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.LastOrgAdminRule.AdminState;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException.Rule;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PermissionRulesTest {

    private static final String READ = "course.cohort.read";
    private static final String WRITE = "course.cohort.write";
    private static final String PLATFORM = "platform.organization.write";

    private static AccessGrants packs(Set<String>... packs) {
        return new AccessGrants(List.of(packs), Set.of(), Set.of());
    }

    @Test
    void packsExtrasAndDenialsAreCombinedAndDenyWins() {
        AccessGrants grants = new AccessGrants(List.of(Set.of(READ), Set.of(READ, WRITE)), Set.of("a.b.c"),
                Set.of(WRITE));

        assertThat(EffectivePermissions.of(grants, true)).containsExactlyInAnyOrder(READ, "a.b.c");
    }

    @Test
    void aDenialBeatsAnExtraAndAPackAtTheSameTime() {
        AccessGrants grants = new AccessGrants(List.of(Set.of(READ)), Set.of(READ), Set.of(READ));

        assertThat(EffectivePermissions.of(grants, true)).isEmpty();
    }

    @Test
    void anAccountThatIsNotUsableHasNothing() {
        assertThat(EffectivePermissions.of(packs(Set.of(READ)), false)).isEmpty();
    }

    @Test
    void noGrantsMeansNoPermissions() {
        assertThat(EffectivePermissions.of(AccessGrants.none(), true)).isEmpty();
    }

    @Test
    void grantsAreCopiedAndCannotChangeAfterwards() {
        Set<String> extras = new java.util.HashSet<>(Set.of(READ));
        AccessGrants grants = new AccessGrants(List.of(), extras, Set.of());
        extras.add(WRITE);

        assertThat(grants.extras()).containsExactly(READ);
    }

    @Test
    void anActorMayGrantWhatTheyHold() {
        assertThatCode(() -> EscalationGuard.requireHeld(Set.of(READ, WRITE), Set.of(READ))).doesNotThrowAnyException();
    }

    @Test
    void anActorMayNotGrantWhatTheyLack() {
        assertThatThrownBy(() -> EscalationGuard.requireHeld(Set.of(READ), Set.of(READ, WRITE)))
                .isInstanceOfSatisfying(PermissionRuleException.class, e -> {
                    assertThat(e.rule()).isEqualTo(Rule.ESCALATION);
                    assertThat(e.permissions()).containsExactly(WRITE);
                });
    }

    @Test
    void assigningAPackThatHasMoreThanTheActorIsEscalation() {
        AccessGrants before = AccessGrants.none();
        AccessGrants after = packs(Set.of(READ, WRITE));

        assertThatThrownBy(() -> EscalationGuard.requireNoEscalation(Set.of(READ), before, after))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        e -> assertThat(e.rule()).isEqualTo(Rule.ESCALATION));
    }

    @Test
    void removingADenialOfWhatTheActorLacksIsEscalation() {
        AccessGrants before = new AccessGrants(List.of(Set.of(WRITE)), Set.of(), Set.of(WRITE));
        AccessGrants after = packs(Set.of(WRITE));

        assertThatThrownBy(() -> EscalationGuard.requireNoEscalation(Set.of(READ), before, after))
                .isInstanceOf(PermissionRuleException.class);
        assertThatCode(() -> EscalationGuard.requireNoEscalation(Set.of(WRITE), before, after))
                .doesNotThrowAnyException();
    }

    @Test
    void selfAssignmentOfSomethingNewIsEscalation() {
        Set<String> actor = Set.of(READ);
        AccessGrants before = packs(Set.of(READ));
        AccessGrants after = new AccessGrants(List.of(Set.of(READ)), Set.of(WRITE), Set.of());

        assertThatThrownBy(() -> EscalationGuard.requireNoEscalation(actor, before, after))
                .isInstanceOf(PermissionRuleException.class);
    }

    @Test
    void addingADenialOrNothingNewIsNeverEscalation() {
        AccessGrants before = packs(Set.of(READ, WRITE));
        AccessGrants after = new AccessGrants(List.of(Set.of(READ, WRITE)), Set.of(), Set.of(WRITE));

        assertThatCode(() -> EscalationGuard.requireNoEscalation(Set.of(), before, after)).doesNotThrowAnyException();
    }

    private static PermissionCatalog catalogue() throws IOException {
        try (InputStream in = PermissionRulesTest.class.getResourceAsStream(
                "/permission-catalog/rendered-by-compose.json")) {
            return PermissionCatalog.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void anOrganizationAccountMayHoldOrganizationPermissions() throws IOException {
        assertThatCode(() -> ScopeRules.requireAllowed(catalogue(), AccountKind.ORGANIZATION, Set.of(READ, WRITE)))
                .doesNotThrowAnyException();
    }

    @Test
    void anOrganizationAccountNeverHoldsAPlatformPermission() throws IOException {
        PermissionCatalog catalogue = catalogue();

        assertThatThrownBy(() -> ScopeRules.requireAllowed(catalogue, AccountKind.ORGANIZATION, Set.of(READ, PLATFORM)))
                .isInstanceOfSatisfying(PermissionRuleException.class, e -> {
                    assertThat(e.rule()).isEqualTo(Rule.WRONG_SCOPE);
                    assertThat(e.permissions()).containsExactly(PLATFORM);
                });
    }

    @Test
    void aPlatformAccountNeverHoldsAnOrganizationPermission() throws IOException {
        PermissionCatalog catalogue = catalogue();

        assertThatThrownBy(() -> ScopeRules.requireAllowed(catalogue, AccountKind.PLATFORM, Set.of(PLATFORM, READ)))
                .isInstanceOfSatisfying(PermissionRuleException.class, e -> {
                    assertThat(e.rule()).isEqualTo(Rule.WRONG_SCOPE);
                    assertThat(e.permissions()).containsExactly(READ);
                });
    }

    @Test
    void aCodeTheCatalogueDoesNotDeclareIsRejected() throws IOException {
        PermissionCatalog catalogue = catalogue();

        assertThatThrownBy(() -> ScopeRules.requireAllowed(catalogue, AccountKind.ORGANIZATION,
                Set.of(READ, "course.cohort.delete")))
                .isInstanceOfSatisfying(PermissionRuleException.class, e -> {
                    assertThat(e.rule()).isEqualTo(Rule.UNKNOWN_PERMISSION);
                    assertThat(e.permissions()).containsExactly("course.cohort.delete");
                });
    }

    private static AdminState admin(boolean active, boolean systemPack, boolean denied) {
        return new AdminState(UUID.randomUUID(), active, systemPack, denied);
    }

    @Test
    void onlyAnActiveHolderOfTheSystemPackWithoutDenialCounts() {
        assertThat(admin(true, true, false).qualifies()).isTrue();
        assertThat(admin(false, true, false).qualifies()).isFalse();
        assertThat(admin(true, false, false).qualifies()).isFalse();
        assertThat(admin(true, true, true).qualifies()).isFalse();
    }

    @Test
    void aDenialOnAnyPermissionOfThePackDisqualifies() {
        Set<String> pack = Set.of(READ, WRITE);

        assertThat(LastOrgAdminRule.deniedOnPack(pack, Set.of(WRITE, "x.y.z"))).isTrue();
        assertThat(LastOrgAdminRule.deniedOnPack(pack, Set.of("x.y.z"))).isFalse();
        assertThat(LastOrgAdminRule.deniedOnPack(pack, Set.of())).isFalse();
    }

    @Test
    void takingTheLastAdministratorAwayIsRejected() {
        AdminState last = admin(true, true, false);
        AdminState other = admin(true, false, false);
        AdminState blocked = new AdminState(last.accountId(), false, true, false);

        assertThatThrownBy(() -> LastOrgAdminRule.requireOneLeft(List.of(last, other), List.of(blocked, other)))
                .isInstanceOfSatisfying(PermissionRuleException.class,
                        e -> assertThat(e.rule()).isEqualTo(Rule.LAST_ORG_ADMIN));
    }

    @Test
    void aCopyOfThePackDoesNotKeepTheOrganizationAlive() {
        AdminState last = admin(true, true, false);
        AdminState holderOfACopy = admin(true, false, false);
        AdminState lastWithoutPack = new AdminState(last.accountId(), true, false, false);

        assertThatThrownBy(() -> LastOrgAdminRule.requireOneLeft(List.of(last, holderOfACopy),
                List.of(lastWithoutPack, holderOfACopy))).isInstanceOf(PermissionRuleException.class);
    }

    @Test
    void aDenialThatLeavesNoneIsRejected() {
        AdminState last = admin(true, true, false);
        AdminState denied = new AdminState(last.accountId(), true, true, true);

        assertThatThrownBy(() -> LastOrgAdminRule.requireOneLeft(List.of(last), List.of(denied)))
                .isInstanceOf(PermissionRuleException.class);
    }

    @Test
    void anotherAdministratorMakesTheChangeAcceptable() {
        AdminState first = admin(true, true, false);
        AdminState second = admin(true, true, false);
        AdminState firstBlocked = new AdminState(first.accountId(), false, true, false);

        assertThatCode(() -> LastOrgAdminRule.requireOneLeft(List.of(first, second), List.of(firstBlocked, second)))
                .doesNotThrowAnyException();
    }

    @Test
    void anOrganizationThatAlreadyHadNoneIsNotBlocked() {
        AdminState nobody = admin(true, false, false);

        assertThatCode(() -> LastOrgAdminRule.requireOneLeft(List.of(nobody), List.of(nobody)))
                .doesNotThrowAnyException();
    }
}
