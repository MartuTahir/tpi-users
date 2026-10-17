package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.TupAdminBootstrapProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.cli.TupAdminBootstrap;
import ar.edu.utn.frc.tup.p4.usersservice.users.cli.TupBootstrapRepositories;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserEmailScopeGuard;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TupAdminBootstrapTest {

    private final UserRepository users = mock(UserRepository.class);
    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final AccountEventPublisher events = mock(AccountEventPublisher.class);
    private final UserEmailScopeGuard emailScopeGuard = mock(UserEmailScopeGuard.class);
    private final InitialPackAssignment initialPacks = mock(InitialPackAssignment.class);
    private final KafkaTopicsProperties topics = new KafkaTopicsProperties(
            "users.events", "notifications.events", "identity.audit.events", "courses.events");
    private final Organization tup = Organization.create("tup", "TUP");

    private TupAdminBootstrap bootstrap(String email) {
        return bootstrap(email, "safe-test-password1");
    }

    private TupAdminBootstrap bootstrap(String email, String password) {
        when(encoder.encode(any())).thenReturn("encoded-password");
        when(users.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var properties = new TupAdminBootstrapProperties(
                email, password, "TUP", "Admin", "v1");
        return new TupAdminBootstrap(new TupBootstrapRepositories(users, organizations), encoder, events, topics, emailScopeGuard,
                initialPacks, properties);
    }

    @Test
    void creates_the_first_active_admin_inside_tup() {
        when(organizations.findBySlug("tup")).thenReturn(Optional.of(tup));
        when(users.countByOrganizationIdAndRoleAndDeletedAtIsNull(tup.getId(), Role.ADMIN)).thenReturn(0L);
        when(users.findByOrganizationIdAndEmailAndDeletedAtIsNull(tup.getId(), "tup-admin@example.test"))
                .thenReturn(Optional.empty());

        bootstrap("TUP-Admin@example.test").run(null);

        var saved = org.mockito.ArgumentCaptor.forClass(User.class);
        verify(users).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getOrganizationId()).isEqualTo(tup.getId());
        assertThat(saved.getValue().getRole()).isEqualTo(Role.ADMIN);
        verify(emailScopeGuard).assertAvailable(eq(tup.getId()), eq("tup-admin@example.test"), any());
        verify(initialPacks).give(saved.getValue().getId(), FactoryPack.ORG_ADMIN);
        verify(events).publish(eq("identity.audit.events"), any(), eq("ADMIN_BOOTSTRAP_CREATED"), eq(1),
                eq("user"), any(), any());
    }

    @Test
    void skips_if_no_environment_email_was_configured() {
        bootstrap("").run(null);

        verify(organizations, never()).findBySlug("tup");
        verify(users, never()).saveAndFlush(any());
    }

    @Test
    void skips_if_tup_already_has_an_active_admin() {
        when(organizations.findBySlug("tup")).thenReturn(Optional.of(tup));
        when(users.countByOrganizationIdAndRoleAndDeletedAtIsNull(tup.getId(), Role.ADMIN)).thenReturn(1L);

        bootstrap("tup-admin@example.test").run(null);

        verify(users, never()).saveAndFlush(any());
        verify(emailScopeGuard, never()).assertAvailable(any(), any(), any());
        verify(initialPacks, never()).give(any(), any());
    }

    @Test
    void bootstrap_never_logs_the_configured_email_or_password() {
        when(organizations.findBySlug("tup")).thenReturn(Optional.of(tup));
        when(users.countByOrganizationIdAndRoleAndDeletedAtIsNull(tup.getId(), Role.ADMIN)).thenReturn(0L);
        when(users.findByOrganizationIdAndEmailAndDeletedAtIsNull(tup.getId(), "private-seed@example.test"))
                .thenReturn(Optional.of(mock(User.class)));
        Logger logger = (Logger) LoggerFactory.getLogger(TupAdminBootstrap.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            bootstrap("private-seed@example.test", "Secret-Test-Password-987!").run(null);

            assertThat(appender.list).allSatisfy(event -> {
                assertThat(event.getFormattedMessage()).doesNotContain("private-seed@example.test");
                assertThat(event.getFormattedMessage()).doesNotContain("Secret-Test-Password-987!");
            });
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void an_email_without_a_configured_secret_does_not_create_an_unlogged_password() {
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() ->
                bootstrap("tup-admin@example.test", " ").run(null)))
                .isInstanceOf(IllegalStateException.class);
        verify(users, never()).saveAndFlush(any());
    }
}
