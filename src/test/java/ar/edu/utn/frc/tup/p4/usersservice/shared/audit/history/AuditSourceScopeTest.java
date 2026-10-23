package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.ServiceClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * An organization administrator never reads platform entities or another
 * organization's rows; a platform account reads the platform's own rows and the
 * platform-only kinds. The queries are checked as built, with no database.
 */
class AuditSourceScopeTest {

    private static final PageRequest WINDOW = PageRequest.of(0, 10);

    private final UUID organization = UUID.randomUUID();
    private final CurrentStateReader reader = mock(CurrentStateReader.class);
    private final UserAuditRepository users = mock(UserAuditRepository.class);
    private final ServiceClientAuditRepository serviceClients = mock(ServiceClientAuditRepository.class);

    private AuditSource<UserAudit, User> userSource() {
        return new AuditSource<>(AuditEntityType.USER, users, User.class, reader,
                AuditSnapshots.USER_HISTORY, AuditSnapshots.USER_CURRENT, true);
    }

    private AuditSource<ServiceClientAudit, ServiceClient> serviceClientSource() {
        return new AuditSource<>(AuditEntityType.SERVICE_CLIENT, serviceClients, ServiceClient.class, reader,
                AuditSnapshots.SERVICE_CLIENT_HISTORY, AuditSnapshots.SERVICE_CLIENT_CURRENT, false);
    }

    private static AuditFilter everything() {
        return new AuditFilter((java.util.Set<AuditEntityType>) null, null, null, null, null);
    }

    @SuppressWarnings("unchecked")
    private void emptyPages() {
        when(users.findAll(any(Specification.class), any(PageRequest.class))).thenReturn(new PageImpl<>(List.of()));
        when(serviceClients.findAll(any(Specification.class), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of()));
        when(reader.read(any(), any(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyBoolean(), any()))
                .thenReturn(new CurrentStateReader.Found<>(List.of(), 0));
    }

    @Test
    void a_platform_only_kind_is_never_read_for_an_organization() {
        long total = serviceClientSource().collect(everything(), WINDOW, new ArrayList<>(), organization);

        assertThat(total).isZero();
        verifyNoInteractions(serviceClients, reader);
    }

    @Test
    void a_platform_only_kind_is_read_whole_for_the_platform() {
        emptyPages();

        serviceClientSource().collect(everything(), WINDOW, new ArrayList<>(), null);

        verify(reader).read(eq(ServiceClient.class), any(), eq(10), eq(false), eq(null));
    }

    @Test
    @SuppressWarnings("unchecked")
    void the_current_rows_of_an_organization_scoped_kind_are_read_with_the_callers_organization() {
        emptyPages();

        userSource().collect(everything(), WINDOW, new ArrayList<>(), organization);

        verify(reader).read(eq(User.class), any(), eq(10), eq(true), eq(organization));
    }

    @Test
    @SuppressWarnings("unchecked")
    void the_history_rows_of_an_organization_scoped_kind_are_cut_to_the_callers_organization() {
        emptyPages();
        ArgumentCaptor<Specification<UserAudit>> spec = ArgumentCaptor.forClass(Specification.class);

        userSource().collect(everything(), WINDOW, new ArrayList<>(), organization);

        verify(users).findAll(spec.capture(), any(PageRequest.class));
        CriteriaBuilder builder = mock(CriteriaBuilder.class);
        Root<UserAudit> root = mock(Root.class);
        Path<Object> path = mock(Path.class);
        Predicate equal = mock(Predicate.class);
        when(root.get("organizationId")).thenReturn(path);
        when(builder.equal(path, organization)).thenReturn(equal);
        when(builder.and(any(Predicate[].class))).thenReturn(mock(Predicate.class));

        spec.getValue().toPredicate(root, null, builder);

        verify(builder).equal(path, organization);
        verify(builder, never()).isNull(path);
    }

    @Test
    @SuppressWarnings("unchecked")
    void the_history_of_a_scoped_kind_for_the_platform_is_the_rows_without_organization() {
        emptyPages();
        ArgumentCaptor<Specification<UserAudit>> spec = ArgumentCaptor.forClass(Specification.class);

        userSource().collect(everything(), WINDOW, new ArrayList<>(), null);

        verify(users).findAll(spec.capture(), any(PageRequest.class));
        CriteriaBuilder builder = mock(CriteriaBuilder.class);
        Root<UserAudit> root = mock(Root.class);
        Path<Object> path = mock(Path.class);
        when(root.get("organizationId")).thenReturn(path);
        when(builder.isNull(path)).thenReturn(mock(Predicate.class));
        when(builder.and(any(Predicate[].class))).thenReturn(mock(Predicate.class));

        spec.getValue().toPredicate(root, null, builder);

        verify(builder).isNull(path);
    }

    /** The scope of every kind is part of the isolation contract and is pinned here. */
    @Test
    @SuppressWarnings("unchecked")
    void the_configuration_scopes_exactly_the_kinds_that_belong_to_an_organization() {
        AuditSourcesConfiguration configuration = new AuditSourcesConfiguration();
        List<AuditSource<?, ?>> sources = List.of(
                configuration.userAuditSource(mock(UserAuditRepository.class), reader),
                configuration.whitelistEntryAuditSource(mock(EmailWhitelistAuditRepository.class), reader),
                configuration.whitelistRequestAuditSource(mock(WhitelistRequestAuditRepository.class), reader),
                configuration.serviceClientAuditSource(mock(ServiceClientAuditRepository.class), reader),
                configuration.gitProviderLinkAuditSource(mock(GitProviderLinkAuditRepository.class), reader),
                configuration.platformSettingsAuditSource(mock(PlatformSettingsAuditRepository.class), reader),
                configuration.legalSettingsAuditSource(mock(LegalSettingsAuditRepository.class), reader),
                configuration.staffInvitationAuditSource(mock(StaffInvitationAuditRepository.class), reader));

        Map<AuditEntityType, Boolean> scoped = sources.stream()
                .collect(Collectors.toMap(AuditSource::type, AuditSource::isOrganizationScoped));

        assertThat(scoped).containsOnlyKeys(AuditEntityType.values());
        assertThat(scoped.entrySet().stream().filter(Map.Entry::getValue).map(Map.Entry::getKey).toList())
                .containsExactlyInAnyOrder(AuditEntityType.USER, AuditEntityType.WHITELIST_ENTRY,
                        AuditEntityType.WHITELIST_REQUEST, AuditEntityType.GIT_PROVIDER_LINK,
                        AuditEntityType.STAFF_INVITATION);
    }
}
