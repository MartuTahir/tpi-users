package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackActors;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.ActorPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.RegistrationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.StaffInvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.InstitutionalDomainsProvider;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.GlobalExceptionHandler;
import ar.edu.utn.frc.tup.p4.usersservice.users.controllers.WhitelistController;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.InstitutionalEmailPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.invitations.staff.StaffInvitationPolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.WhitelistRequestRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.StaffNotificationPort;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.ReviewerAuthorization;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistRequestExpirationService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.OrganizationResourceGuard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Pagination contract and validation without infrastructure dependencies. */
class WhitelistPaginationTest {

    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private final EmailWhitelistRepository entries = mock(EmailWhitelistRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final User actor = User.createAdminForOrganization(TUP_ID, "Test", "Administrator",
            "manager@example.com", "$2a$12$h", "v1");
    private final Map<UUID, Role> permissionRoles = new HashMap<>();
    private final ActorPermissions actorPermissions = FactoryPackActors.of(id -> Optional.ofNullable(permissionRoles.get(id)));
    private final OrganizationResourceGuard organizationGuard = mock(OrganizationResourceGuard.class);
    private final WhitelistService service = new WhitelistService(entries, mock(WhitelistRequestRepository.class), users,
            mock(NotificationEventPublisher.class), mock(AccountEventPublisher.class), mock(KafkaTopicsProperties.class),
            mock(WhitelistRequestExpirationService.class), mock(StaffNotificationPort.class), null,
            new StaffInvitationPolicy(), new StaffInvitationProperties(),
            new InstitutionalEmailPolicy(new InstitutionalDomainsProvider(
                    new RegistrationProperties(List.of("frc.utn.edu.ar"), Duration.ofDays(7)))),
            null,
            actorPermissions,
            new ReviewerAuthorization(users), "https://app.example");
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        permissionRoles.put(actor.getId(), actor.getRole());
        when(users.findByIdAndDeletedAtIsNull(actor.getId())).thenReturn(Optional.of(actor));
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new GatewayPrincipal("user", actor.getId(), null, null, TUP_ID), null, List.of()));
        when(organizationGuard.requireReadableTenant(any())).thenReturn(TUP_ID);
        when(organizationGuard.requireWritableOrganizationActor(any())).thenReturn(TUP_ID);
        mvc = MockMvcBuilders.standaloneSetup(new WhitelistController(service, organizationGuard))
                .addPlaceholderValue("app.api.private-path", "/api/users")
                .setControllerAdvice(new GlobalExceptionHandler(Clock.systemUTC()))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();
    }

    @AfterEach
    void clearIdentity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void omitted_parameters_use_page_zero_and_size_ten_with_an_explicit_response() throws Exception {
        List<EmailWhitelist> pageEntries = IntStream.range(0, 10)
                .mapToObj(index -> EmailWhitelist.create("professor-" + index + "@example.com", Role.PROFESSOR, actor.getId()))
                .toList();
        EmailWhitelist entry = pageEntries.getFirst();
        when(entries.findAllByOrganizationIdAndDeletedAtIsNull(eq(TUP_ID), any(Pageable.class)))
                .thenReturn(new PageImpl<>(pageEntries, PageRequest.of(0, 10), 23));

        mvc.perform(get("/api/users/whitelist"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(entry.getId().toString()))
                .andExpect(jsonPath("$.content[0].email").value("professor-0@example.com"))
                .andExpect(jsonPath("$.content.length()").value(10))
                .andExpect(jsonPath("$.content[0].role").value("PROFESSOR"))
                .andExpect(jsonPath("$.content[0].created_at").exists())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.total_elements").value(23))
                .andExpect(jsonPath("$.total_pages").value(3));
        ArgumentCaptor<Pageable> bounds = ArgumentCaptor.forClass(Pageable.class);
        verify(entries).findAllByOrganizationIdAndDeletedAtIsNull(eq(TUP_ID), bounds.capture());
        assertThat(bounds.getValue().getPageNumber()).isZero();
        assertThat(bounds.getValue().getPageSize()).isEqualTo(10);
        assertThat(bounds.getValue().getSort()).isEqualTo(Sort.by(Sort.Direction.DESC, "createdAt", "id"));
        verify(users).findByIdAndDeletedAtIsNull(actor.getId());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 9, 10, 11, 25, 50, 100})
    void explicit_parameters_are_forwarded_to_the_database_query(int size) throws Exception {
        when(entries.findAllByOrganizationIdAndDeletedAtIsNull(eq(TUP_ID), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(EmailWhitelist.create("remaining@example.com", Role.PROFESSOR, actor.getId())),
                        PageRequest.of(1, size), size + 1));
        mvc.perform(get("/api/users/whitelist").param("page", "1").param("size", Integer.toString(size)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.size").value(size))
                .andExpect(jsonPath("$.total_elements").value(size + 1))
                .andExpect(jsonPath("$.total_pages").value(2));
        verify(entries).findAllByOrganizationIdAndDeletedAtIsNull(eq(TUP_ID),
                eq(PageRequest.of(1, size, Sort.by(Sort.Direction.DESC, "createdAt", "id"))));
    }

    @ParameterizedTest
    @CsvSource({"-1,10", "0,0", "0,-1", "0,101", "0,100000", "invalid,10", "0,invalid", "2147483647,10"})
    void invalid_parameters_return_validation_problem_details(String page, String size) throws Exception {
        mvc.perform(get("/api/users/whitelist").param("page", page).param("size", size))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()))
                .andExpect(jsonPath("$.detail").isNotEmpty());
        verifyNoInteractions(entries);
    }

    @ParameterizedTest
    @CsvSource({"0", "-1", "101", "100000"})
    void an_out_of_range_size_has_a_clear_validation_message(int size) throws Exception {
        mvc.perform(get("/api/users/whitelist").param("size", Integer.toString(size)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Page size must be between 1 and 100."));
        verifyNoInteractions(entries);
    }

    @ParameterizedTest
    @CsvSource({"3,23", "4,23", "1,0"})
    void nonexistent_pages_return_a_clear_validation_error(int page, long total) throws Exception {
        when(entries.findAllByOrganizationIdAndDeletedAtIsNull(eq(TUP_ID), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(page, 10), total));
        mvc.perform(get("/api/users/whitelist").param("page", Integer.toString(page)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()))
                .andExpect(jsonPath("$.detail").value("Requested page is out of range."));
    }

    @Test
    void page_zero_is_valid_for_an_empty_whitelist() throws Exception {
        when(entries.findAllByOrganizationIdAndDeletedAtIsNull(eq(TUP_ID), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 10), 0));
        mvc.perform(get("/api/users/whitelist"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.page").value(0)).andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.total_elements").value(0)).andExpect(jsonPath("$.total_pages").value(0));
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"PROFESSOR", "STUDENT"})
    void service_authorization_still_rejects_unprivileged_roles(Role role) {
        User unauthorized = User.create("Test", "User", "user@example.com", "$2a$12$h", role, "v1");
        permissionRoles.put(unauthorized.getId(), role);
        when(users.findByIdAndDeletedAtIsNull(unauthorized.getId())).thenReturn(Optional.of(unauthorized));
        assertThatThrownBy(() -> service.list(unauthorized.getId(), 0, 10))
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.getStatus().value()).isEqualTo(403));
        assertThatThrownBy(() -> service.list(unauthorized.getId(), new LinkedMultiValueMap<String, String>(), null))
                .isInstanceOfSatisfying(ApiException.class,
                        failure -> assertThat(failure.getStatus().value()).isEqualTo(403));
        verifyNoInteractions(entries);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"ADMIN", "GESTOR"})
    void filtered_listing_loads_the_authorized_actor_once(Role role) {
        User reviewer = User.create("Test", "Reviewer", "reviewer@example.com", "hash", role, "v1");
        permissionRoles.put(reviewer.getId(), role);
        when(users.findByIdAndDeletedAtIsNull(reviewer.getId())).thenReturn(Optional.of(reviewer));
        when(entries.findAll(org.mockito.ArgumentMatchers.<Specification<EmailWhitelist>>any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 10), 0));
        service.list(reviewer.getId(), new LinkedMultiValueMap<String, String>(), null);
        verify(users).findByIdAndDeletedAtIsNull(reviewer.getId());
    }

    @Test
    void missing_or_soft_deleted_actors_are_rejected_by_both_listing_paths() {
        when(users.findByIdAndDeletedAtIsNull(actor.getId())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.list(actor.getId(), 0, 10)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.list(actor.getId(), new LinkedMultiValueMap<String, String>(), null))
                .isInstanceOf(ApiException.class);
        verifyNoInteractions(entries);
    }
}
