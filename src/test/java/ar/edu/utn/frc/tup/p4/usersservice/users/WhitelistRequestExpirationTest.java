package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.WhitelistRequestProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ParameterCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.DynamicParameters;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.DynamicParametersFixture;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.IntegerParameterValue;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.RequestStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.WhitelistRequestRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.WhitelistRequestExpirationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Domain deadline boundaries are deterministic and independent of scheduling delay. */
class WhitelistRequestExpirationTest {

    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");

    private WhitelistRequest pending() {
        return WhitelistRequest.create("PERSON@utn.edu.ar", UUID.randomUUID(), "Reason", NOW, NOW.plusSeconds(60));
    }

    @Test
    void deadlineFollowsTheLifetimeBackofficeSets() {
        DynamicParameters parameters = DynamicParametersFixture.defaults();
        parameters.reconcile(ParameterCatalog.WHITELIST_REQUEST_EXPIRATION_DAYS, new IntegerParameterValue(3, 2));
        WhitelistRequestProperties properties = new WhitelistRequestProperties(
                Duration.ofHours(2), Duration.ofMinutes(5), Duration.ofMinutes(4), 100, false);
        var service = new WhitelistRequestExpirationService(mock(WhitelistRequestRepository.class), properties,
                Clock.fixed(NOW, ZoneOffset.UTC), parameters);

        WhitelistRequest request = service.newRequest("PERSON@utn.edu.ar", UUID.randomUUID(), "Reason");

        assertThat(request.getExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(3)));
    }

    @Test
    void deadlineIsCalculatedOnceFromTheConfiguredClockAndTtl() {
        WhitelistRequestProperties properties = new WhitelistRequestProperties(
                Duration.ofHours(2), Duration.ofMinutes(5), Duration.ofMinutes(4), 100, false);
        var service = new WhitelistRequestExpirationService(mock(WhitelistRequestRepository.class), properties,
                Clock.fixed(NOW, ZoneOffset.UTC), DynamicParametersFixture.of(Duration.ofDays(7), Duration.ofDays(7),
                        Duration.ofHours(168), Duration.ofDays(365), Duration.ofHours(2)));
        WhitelistRequest request = service.newRequest("PERSON@utn.edu.ar", UUID.randomUUID(), "Reason");
        assertThat(request.getExpiresAt()).isEqualTo(NOW.plus(Duration.ofHours(2)));
        assertThat(request.getRequestedEmail()).isEqualTo("person@utn.edu.ar");
        assertThat(request.getStatus()).isEqualTo(RequestStatus.PENDING);
    }

    @Test
    void exactlyAtDeadlineIsDueAndCanExpire() {
        WhitelistRequest request = pending();
        assertThat(request.isDue(NOW.plusSeconds(59))).isFalse();
        assertThat(request.isDue(NOW.plusSeconds(60))).isTrue();
        request.expire(NOW.plusSeconds(60));
        assertThat(request.getStatus()).isEqualTo(RequestStatus.EXPIRED);
        assertThatThrownBy(() -> request.approve(UUID.randomUUID())).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> request.reject(UUID.randomUUID(), "Reason")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void futurePendingCannotExpire() {
        WhitelistRequest request = pending();
        assertThatThrownBy(() -> request.expire(NOW)).isInstanceOf(IllegalStateException.class);
        assertThat(request.getStatus()).isEqualTo(RequestStatus.PENDING);
    }

    @ParameterizedTest
    @EnumSource(value = RequestStatus.class, names = {"APPROVED", "REJECTED", "EXPIRED"})
    void terminalStatesCannotExpireAgain(RequestStatus status) {
        WhitelistRequest request = pending();
        switch (status) {
            case APPROVED -> request.approve(UUID.randomUUID());
            case REJECTED -> request.reject(UUID.randomUUID(), "Reason");
            case EXPIRED -> request.expire(request.getExpiresAt());
            default -> throw new AssertionError("Unexpected test state");
        }
        assertThatThrownBy(() -> request.expire(NOW.plusSeconds(120))).isInstanceOf(IllegalStateException.class);
        assertThat(request.getStatus()).isEqualTo(status);
    }
}
