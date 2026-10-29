package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsVersionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserEmailScopeGuard;
import ar.edu.utn.frc.tup.p4.usersservice.users.cli.AdminBootstrap;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

/** RF-USR-01 - the initial ADMIN of a clean installation. */
class AdminBootstrapTest {

    UserRepository repo = mock(UserRepository.class);
    PasswordEncoder encoder = new BCryptPasswordEncoder(4);   // low cost: it's a test
    TransactionTemplate tx = mock(TransactionTemplate.class);
    AccountEventPublisher events = mock(AccountEventPublisher.class);
    UserEmailScopeGuard emailScopeGuard = mock(UserEmailScopeGuard.class);
    InitialPackAssignment initialPacks = mock(InitialPackAssignment.class);
    TermsVersionService termsVersions = mock(TermsVersionService.class);
    KafkaTopicsProperties topics = new KafkaTopicsProperties(
            "users.events", "notifications.events", "identity.audit.events", "courses.events");

    private AdminBootstrap bootstrap(String password) {
        when(tx.execute(any())).thenAnswer(inv -> {
            var callback = inv.getArgument(0, org.springframework.transaction.support.TransactionCallback.class);
            return callback.doInTransaction(null);
        });
        when(repo.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        return new AdminBootstrap(repo, encoder, tx, events, topics, emailScopeGuard, initialPacks, termsVersions,
                "admin@frc.utn.edu.ar", password, "Admin", "Initial");
    }

    @Test
    void creates_an_ADMIN_required_to_change_the_password() {
        when(repo.countByOrganizationIdIsNullAndRoleAndDeletedAtIsNull(Role.ADMIN)).thenReturn(0L);
        when(repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(isNull(), any())).thenReturn(Optional.empty());

        bootstrap("validpassword1").run(null);

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(repo).saveAndFlush(saved.capture());
        verify(emailScopeGuard).assertAvailable(isNull(), eq("admin@frc.utn.edu.ar"), eq(saved.getValue().getId()));
        verify(initialPacks).give(saved.getValue().getId(), FactoryPack.PLATFORM_SUPER_ADMIN);
    }

    @Test
    void the_created_admin_accepts_the_terms_in_force_and_skips_onboarding() {
        // A platform account has no terms flow or guided tour; left pending, the account gates answer 403
        // to GET /me/capabilities and the platform console reads that as "no platform permission".
        TermsVersion inForce = mock(TermsVersion.class);
        when(inForce.getVersionCode()).thenReturn("v1.0.0");
        when(termsVersions.getActiveVersion()).thenReturn(Optional.of(inForce));
        when(repo.countByOrganizationIdIsNullAndRoleAndDeletedAtIsNull(Role.ADMIN)).thenReturn(0L);
        when(repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(isNull(), any())).thenReturn(Optional.empty());

        bootstrap("validpassword1").run(null);

        var captor = org.mockito.ArgumentCaptor.forClass(User.class);
        verify(repo).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getAcceptedTermsVersion()).isEqualTo("v1.0.0");
        assertThat(captor.getValue().getTermsAcceptedAt()).isNotNull();
        assertThat(captor.getValue().isFirstLogin()).isFalse();
        assertThat(captor.getValue().mustChangePassword()).isTrue();
    }

    @Test
    void the_created_admin_has_no_terms_version_when_none_is_in_force() {
        when(termsVersions.getActiveVersion()).thenReturn(Optional.empty());
        when(repo.countByOrganizationIdIsNullAndRoleAndDeletedAtIsNull(Role.ADMIN)).thenReturn(0L);
        when(repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(isNull(), any())).thenReturn(Optional.empty());

        bootstrap("validpassword1").run(null);

        var captor = org.mockito.ArgumentCaptor.forClass(User.class);
        verify(repo).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getAcceptedTermsVersion()).isNull();
        assertThat(captor.getValue().isFirstLogin()).isFalse();
    }

    @Test
    void does_nothing_when_an_active_ADMIN_already_exists() {
        when(repo.countByOrganizationIdIsNullAndRoleAndDeletedAtIsNull(Role.ADMIN)).thenReturn(1L);
        bootstrap("validpassword1").run(null);
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void a_weak_environment_password_makes_startup_fail() {
        when(repo.countByOrganizationIdIsNullAndRoleAndDeletedAtIsNull(Role.ADMIN)).thenReturn(0L);
        when(repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(isNull(), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> bootstrap("short").run(null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("12 characters");
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void a_missing_password_generates_one_for_the_initial_admin() {
        when(repo.countByOrganizationIdIsNullAndRoleAndDeletedAtIsNull(Role.ADMIN)).thenReturn(0L);
        when(repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(isNull(), any())).thenReturn(Optional.empty());

        bootstrap("").run(null);

        verify(repo).saveAndFlush(any());
    }

    @Test
    void bootstrap_never_logs_the_configured_password() {
        when(repo.countByOrganizationIdIsNullAndRoleAndDeletedAtIsNull(Role.ADMIN)).thenReturn(0L);
        when(repo.findByOrganizationIdAndEmailAndDeletedAtIsNull(isNull(),
                eq("private-platform@example.test"))).thenReturn(Optional.of(mock(User.class)));
        Logger logger = (Logger) LoggerFactory.getLogger(AdminBootstrap.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            new AdminBootstrap(repo, encoder, tx, events, topics, emailScopeGuard, initialPacks, termsVersions,
                    "private-platform@example.test", "Secret-Platform-Password-987!", "Admin", "Initial")
                    .run(null);

            assertThat(appender.list).allSatisfy(event -> {
                assertThat(event.getFormattedMessage()).doesNotContain("Secret-Platform-Password-987!");
            });
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void does_not_seed_a_repository_defined_platform_email_when_env_email_is_blank() {
        when(repo.countByOrganizationIdIsNullAndRoleAndDeletedAtIsNull(Role.ADMIN)).thenReturn(0L);

        new AdminBootstrap(repo, encoder, tx, events, topics, emailScopeGuard, initialPacks, termsVersions,
                "", "validpassword1", "Admin", "Initial").run(null);

        verify(repo, never()).saveAndFlush(any());
    }

    // The ADMIN_BOOTSTRAP_CREATED event itself is covered by AdminBootstrapIT
    // against a real transaction and a real outbox row: AccountEventPublisher
    // requires an active transaction (MANDATORY propagation), which a mock
    // cannot prove one way or the other.
}
