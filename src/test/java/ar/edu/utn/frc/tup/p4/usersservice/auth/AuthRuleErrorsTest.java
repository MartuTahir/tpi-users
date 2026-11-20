package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.ServiceClient;
import ar.edu.utn.frc.tup.p4.usersservice.auth.repositories.ServiceClientRepository;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AssessmentTokenAudit;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.AssessmentTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.ServiceClientService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.SessionManagementService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TokenService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.AssessmentRevocationStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.JwtProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.ScopeCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notifications.NotificationEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.UniformCostPasswordVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Issue #159: the session and machine-to-machine rules of the auth module carry
 * a code, params and {@code errors[]} while their {@code detail} stays the same.
 */
class AuthRuleErrorsTest {

    private static final String CLIENT_ID = "practical-challenge-service";
    private static final Instant NOW = Instant.parse("2026-10-06T12:00:00Z");
    private static final String CATALOG = "assessment.ingest:ingest-service,assessment.git:git-service";
    private static final String FIELD = "field";

    private final ServiceClientRepository repository = mock(ServiceClientRepository.class);

    private AssessmentTokenService assessment() {
        JwtProperties jwt = new JwtProperties("users-service", Duration.ofMinutes(10),
                Duration.ofDays(7), Duration.ofMinutes(5), Duration.ofHours(8), "key", "jwks", "kid",
                Duration.ofSeconds(30), Duration.ofMinutes(10));
        when(repository.findByClientIdAndDeletedAtIsNull(CLIENT_ID)).thenReturn(Optional.of(
                ServiceClient.create(CLIENT_ID, "hash", "test", Set.of("assessment.ingest"), Set.of("assessment"))));
        return new AssessmentTokenService(repository, mock(TokenService.class), new ScopeCatalog(CATALOG), jwt,
                mock(AssessmentRevocationStore.class), Clock.fixed(NOW, ZoneOffset.UTC),
                mock(AssessmentTokenAudit.class));
    }

    @Test
    void closing_the_current_session_has_its_own_code_and_the_same_detail() {
        SessionManagementService sessions = new SessionManagementService(mock(TokenStore.class),
                mock(AccountEventPublisher.class), new KafkaTopicsProperties("users", "notifications", "audit", "courses"),
                mock(NotificationEventPublisher.class), mock(CredentialService.class));

        ApiException error = catchThrowableOfType(ApiException.class,
                () -> sessions.close(UUID.randomUUID(), "sid", "sid"));

        assertThat(error.getCode()).isEqualTo(UsersErrorCode.USERS_CANNOT_CLOSE_CURRENT_SESSION);
        assertThat(error.getMessage()).isEqualTo("The current session cannot be closed remotely.");
        assertThat(error.getErrors()).isEmpty();
    }

    @Test
    void an_assessment_request_names_every_missing_field() {
        ApiException error = catchThrowableOfType(ApiException.class, () -> assessment().issue(CLIENT_ID, null,
                UUID.randomUUID(), null, "ingest-service", Set.of("assessment.ingest")));

        assertThat(error.getMessage()).isEqualTo("Assessment token fields are required.");
        assertThat(error.getErrors()).extracting(item -> item.get(FIELD)).containsExactly("student_id", "expires_at");
        assertThat(error.getErrors()).extracting(item -> item.get("code")).containsOnly("VALIDATION_REQUIRED");
    }

    @Test
    void a_scope_that_is_not_an_assessment_scope_lists_the_allowed_ones() {
        ApiException error = catchThrowableOfType(ApiException.class, () -> assessment().issue(CLIENT_ID,
                UUID.randomUUID(), UUID.randomUUID(), NOW.plusSeconds(60), "ingest-service", Set.of("users.read")));

        assertThat(error.getMessage()).isEqualTo("One or more requested scopes are not assessment scopes.");
        assertThat(error.getErrors()).hasSize(1);
        assertThat(error.getErrors().get(0)).containsEntry(FIELD, "scopes")
                .containsEntry("code", "VALIDATION_INVALID_VALUE");
        assertThat(error.getErrors().get(0).toString()).contains("assessment.ai", "assessment.ingest")
                .doesNotContain("users.read");
    }

    @Test
    void an_expiry_in_the_past_is_an_invalid_expires_at() {
        ApiException error = catchThrowableOfType(ApiException.class, () -> assessment().issue(CLIENT_ID,
                UUID.randomUUID(), UUID.randomUUID(), NOW.minusSeconds(5), "ingest-service",
                Set.of("assessment.ingest")));

        assertThat(error.getMessage())
                .isEqualTo("expiresAt must be a whole-second instant within the allowed lifetime.");
        assertThat(error.getErrors().get(0)).containsEntry(FIELD, "expires_at")
                .containsEntry("code", "VALIDATION_INVALID_VALUE");
    }

    @Test
    void a_huge_audience_or_scope_is_capped_in_the_detail() {
        UniformCostPasswordVerifier secrets = mock(UniformCostPasswordVerifier.class);
        when(secrets.matches(any(), any())).thenReturn(true);
        when(repository.findByClientIdAndDeletedAtIsNull(CLIENT_ID)).thenReturn(Optional.of(
                ServiceClient.create(CLIENT_ID, "hash", "test", Set.of("users.read"), Set.of())));
        ServiceClientService service = new ServiceClientService(repository, secrets, mock(TokenService.class),
                new ScopeCatalog("users.read:users-service"));
        String huge = "x".repeat(5000);

        ApiException audience = catchThrowableOfType(ApiException.class,
                () -> service.issueServiceToken(CLIENT_ID, "s", "users.read", huge));
        ApiException scope = catchThrowableOfType(ApiException.class,
                () -> service.issueServiceToken(CLIENT_ID, "s", huge, "ingest-service"));

        assertThat(audience.getMessage()).startsWith("Declared audience '").hasSizeLessThan(200);
        assertThat(scope.getMessage()).startsWith("Scope '").hasSizeLessThan(200);
    }

    @Test
    void a_service_token_request_without_scope_or_audience_is_required() {
        UniformCostPasswordVerifier secrets = mock(UniformCostPasswordVerifier.class);
        when(secrets.matches(any(), any())).thenReturn(true);
        when(repository.findByClientIdAndDeletedAtIsNull(CLIENT_ID)).thenReturn(Optional.of(
                ServiceClient.create(CLIENT_ID, "hash", "test", Set.of("assessment.ingest"), Set.of())));
        ServiceClientService service = new ServiceClientService(repository, secrets, mock(TokenService.class),
                new ScopeCatalog(CATALOG));

        ApiException noScope = catchThrowableOfType(ApiException.class,
                () -> service.issueServiceToken(CLIENT_ID, "s", " ", "ingest-service"));
        ApiException noAudience = catchThrowableOfType(ApiException.class,
                () -> service.issueServiceToken(CLIENT_ID, "s", "assessment.ingest", null));

        assertThat(noScope.getMessage()).isEqualTo("Missing 'scope'.");
        assertThat(noScope.getErrors().get(0)).containsEntry(FIELD, "scope")
                .containsEntry("code", "VALIDATION_REQUIRED");
        assertThat(noAudience.getErrors().get(0)).containsEntry(FIELD, "audience")
                .containsEntry("code", "VALIDATION_REQUIRED");
    }
}
