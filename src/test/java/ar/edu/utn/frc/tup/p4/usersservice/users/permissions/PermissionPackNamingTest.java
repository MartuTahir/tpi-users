package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import ar.edu.utn.frc.tup.p4.usersservice.config.PermissionCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PermissionPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.PermissionRuleException.Rule;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationPackOverrideRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.PermissionPackRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPackAssignmentRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserPermissionGrantRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PermissionPackNamingTest {

    @Mock private UserRepository users;
    @Mock private PermissionPackRepository packs;
    @Mock private UserPackAssignmentRepository assignments;
    @Mock private UserPermissionGrantRepository grants;
    @Mock private OrganizationPackOverrideRepository overrides;
    @Mock private EffectivePermissionService effective;
    @Mock private AccessVersionService versions;
    @Mock private AdministratorGuard administrators;
    @Mock private ApplicationEventPublisher events;

    private UUID organizationId;
    private UUID actorId;
    private PermissionAdministration administration;

    @BeforeEach
    void setUp() throws IOException {
        organizationId = UUID.randomUUID();
        actorId = UUID.randomUUID();
        PermissionCatalog catalog;
        try (InputStream resource = getClass().getResourceAsStream("/permission-catalog/compose-catalogue.json")) {
            catalog = PermissionCatalog.parse(new String(resource.readAllBytes(), StandardCharsets.UTF_8));
        }
        administration = new PermissionAdministration(new PermissionStore(users, packs, assignments, grants, overrides),
                effective, versions, administrators, catalog, Clock.systemUTC(), events);
    }

    private void organizationActor() {
        when(effective.snapshot(actorId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                actorId, organizationId, 0, Set.of(UsersPermissions.PACK_WRITE))));
    }

    private void platformActor() {
        when(effective.snapshot(actorId)).thenReturn(Optional.of(new EffectivePermissionService.Snapshot(
                actorId, null, 0, Set.of(UsersPermissions.PLATFORM_PACK_WRITE))));
    }

    private static void assertNameTaken(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(PermissionRuleException.class,
                exception -> assertThat(exception.rule()).isEqualTo(Rule.PACK_NAME_TAKEN));
    }

    @Test
    void anOrganizationPackGetsAGeneratedKeyAndItsTrimmedNameIsChecked() {
        organizationActor();
        when(packs.saveAndFlush(any(PermissionPack.class))).thenAnswer(returnsFirstArg());

        PermissionPack created = administration.createPack(actorId, " Tutors ", null, Set.of());

        assertThat(created.getKey()).matches("PACK_[0-9a-f]{32}");
        assertThat(created.getName()).isEqualTo("Tutors");
        verify(packs).existsByNameAndOrganizationIdAndDeletedAtIsNull("Tutors", organizationId);
    }

    @Test
    void aNameOfTheOrganizationIsTaken() {
        organizationActor();
        when(packs.existsByNameAndOrganizationIdAndDeletedAtIsNull("Tutors", organizationId)).thenReturn(true);

        assertNameTaken(() -> administration.createPack(actorId, "Tutors", null, Set.of()));

        verify(packs, never()).saveAndFlush(any(PermissionPack.class));
    }

    @Test
    void aNameOfASharedOrganizationPackIsTakenButAPlatformOneIsNot() {
        organizationActor();
        when(packs.existsByNameAndOrganizationIdIsNullAndHolderKindAndDeletedAtIsNull("Tutors",
                AccountKind.ORGANIZATION)).thenReturn(true);

        assertNameTaken(() -> administration.createPack(actorId, "Tutors", null, Set.of()));

        verify(packs, never()).existsByNameAndOrganizationIdIsNullAndDeletedAtIsNull(any());
    }

    @Test
    void theNameASystemPackShowsIsTakenWithoutCaseOrAccents() {
        organizationActor();

        assertNameTaken(() -> administration.createPack(actorId, "ADMINISTRADOR DE ORGANIZACION", null, Set.of()));
        assertNameTaken(() -> administration.createPack(actorId, "professor", null, Set.of()));
    }

    @Test
    void aPlatformPackChecksEverySharedName() {
        platformActor();
        when(packs.existsByNameAndOrganizationIdIsNullAndDeletedAtIsNull("Readers")).thenReturn(true);

        assertNameTaken(() -> administration.createPlatformPack(actorId, "Readers", null, Set.of()));
    }

    @Test
    void aPlatformPackCanKeepItsNameButNotTakeAnother() {
        platformActor();
        PermissionPack pack = PermissionPack.customPlatform("PACK_key", "Readers", Set.of(), actorId, Instant.now());
        when(packs.findByIdForUpdate(pack.getId())).thenReturn(Optional.of(pack));
        when(packs.saveAndFlush(any(PermissionPack.class))).thenAnswer(returnsFirstArg());
        when(packs.existsByNameAndOrganizationIdIsNullAndIdNotAndDeletedAtIsNull("Writers", pack.getId()))
                .thenReturn(true);

        assertNameTaken(() -> administration.updatePlatformPack(actorId, pack.getId(), "Writers", null));
        administration.updatePlatformPack(actorId, pack.getId(), "Readers", "Kept");

        assertThat(pack.getName()).isEqualTo("Readers");
        assertThat(pack.getDescription()).isEqualTo("Kept");
    }

    @Test
    void aCopyChecksTheNameOfTheCopy() {
        organizationActor();
        PermissionPack source = PermissionPack.custom(organizationId, "PACK_key", "Source", Set.of(), actorId, null,
                Instant.now());
        when(packs.findByIdAndDeletedAtIsNull(source.getId())).thenReturn(Optional.of(source));
        when(packs.existsByNameAndOrganizationIdAndDeletedAtIsNull("Source", organizationId)).thenReturn(true);

        assertNameTaken(() -> administration.copyPack(actorId, source.getId(), "Source"));
    }

    @Test
    void aRaceLostAgainstTheUniqueIndexIsATakenName() {
        organizationActor();
        when(packs.saveAndFlush(any(PermissionPack.class))).thenThrow(new DataIntegrityViolationException("duplicate",
                new IllegalStateException("Duplicate entry for key 'uq_permission_packs_active_name'")));

        assertNameTaken(() -> administration.createPack(actorId, "Tutors", null, Set.of()));
    }

    @Test
    void anotherIntegrityFailureIsNotDisguisedAsATakenName() {
        organizationActor();
        DataIntegrityViolationException failure = new DataIntegrityViolationException("other",
                new IllegalStateException("Duplicate entry for key 'uq_permission_packs_active_key'"));
        when(packs.saveAndFlush(any(PermissionPack.class))).thenThrow(failure);

        assertThatThrownBy(() -> administration.createPack(actorId, "Tutors", null, Set.of())).isSameAs(failure);
    }
}
