package ar.edu.utn.frc.tup.p4.usersservice.shared.parameters;

import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ParameterCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ParameterCatalogDeclaredPayload.ParameterCatalogEntry;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class DynamicParametersTest {

    private final DynamicParameters parameters = DynamicParametersFixture.defaults();

    private static int factoryDefault(String key) {
        return ParameterCatalog.ENTRIES.stream()
                .filter(entry -> entry.paramKey().equals(key))
                .map(ParameterCatalogEntry::defaultValue)
                .map(Integer.class::cast)
                .findFirst()
                .orElseThrow();
    }

    @Test
    void theDeclaredFactoryDefaultsAreTheValuesTheServiceUsesUntilBackofficeAnswers() {
        assertThat(parameters.refreshTtl())
                .isEqualTo(Duration.ofDays(factoryDefault(ParameterCatalog.JWT_REFRESH_TTL_DAYS)));
        assertThat(parameters.invitationTtl())
                .isEqualTo(Duration.ofDays(factoryDefault(ParameterCatalog.REGISTRATION_INVITATION_TTL_DAYS)));
        assertThat(parameters.staffInvitationTtl())
                .isEqualTo(Duration.ofHours(factoryDefault(ParameterCatalog.STAFF_INVITATION_TTL_HOURS)));
        assertThat(parameters.deviceHistoryRetention())
                .isEqualTo(Duration.ofDays(factoryDefault(ParameterCatalog.DEVICE_HISTORY_RETENTION_DAYS)));
        assertThat(parameters.whitelistRequestExpiration())
                .isEqualTo(Duration.ofDays(factoryDefault(ParameterCatalog.WHITELIST_REQUEST_EXPIRATION_DAYS)));
    }

    @Test
    void everyDeclaredDefaultIsInsideItsOwnRange() {
        for (String key : parameters.keys()) {
            assertThat(parameters.reconcile(key, new IntegerParameterValue(factoryDefault(key), 1))).isFalse();
        }
    }

    @Test
    void aBackofficeValueReplacesTheLaunchValueInTheUnitOfItsKey() {
        parameters.reconcile(ParameterCatalog.JWT_REFRESH_TTL_DAYS, new IntegerParameterValue(10, 2));
        parameters.reconcile(ParameterCatalog.STAFF_INVITATION_TTL_HOURS, new IntegerParameterValue(48, 2));

        assertThat(parameters.refreshTtl()).isEqualTo(Duration.ofDays(10));
        assertThat(parameters.staffInvitationTtl()).isEqualTo(Duration.ofHours(48));
        assertThat(parameters.invitationTtl()).isEqualTo(Duration.ofDays(7));
    }

    @Test
    void aValueOutsideTheDeclaredRangeIsIgnored() {
        parameters.reconcile(ParameterCatalog.JWT_REFRESH_TTL_DAYS, new IntegerParameterValue(10, 2));

        parameters.reconcile(ParameterCatalog.JWT_REFRESH_TTL_DAYS, new IntegerParameterValue(31, 3));
        parameters.reconcile(ParameterCatalog.JWT_REFRESH_TTL_DAYS, new IntegerParameterValue(0, 4));

        assertThat(parameters.refreshTtl()).isEqualTo(Duration.ofDays(10));
    }

    @Test
    void anOutOfRangeFirstValueLeavesTheLaunchValue() {
        parameters.reconcile(ParameterCatalog.DEVICE_HISTORY_RETENTION_DAYS, new IntegerParameterValue(5, 1));

        assertThat(parameters.deviceHistoryRetention()).isEqualTo(Duration.ofDays(365));
    }

    @Test
    void aLowerVersionWaitsForAConfirmingReadBeforeItApplies() {
        parameters.reconcile(ParameterCatalog.JWT_REFRESH_TTL_DAYS, new IntegerParameterValue(10, 5));
        IntegerParameterValue lower = new IntegerParameterValue(3, 2);

        assertThat(parameters.reconcile(ParameterCatalog.JWT_REFRESH_TTL_DAYS, lower)).isTrue();
        assertThat(parameters.refreshTtl()).isEqualTo(Duration.ofDays(10));

        assertThat(parameters.reconcile(ParameterCatalog.JWT_REFRESH_TTL_DAYS, lower)).isFalse();
        assertThat(parameters.refreshTtl()).isEqualTo(Duration.ofDays(3));
    }

    @Test
    void anotherLowerVersionReplacesTheOneWaitingForConfirmation() {
        parameters.reconcile(ParameterCatalog.JWT_REFRESH_TTL_DAYS, new IntegerParameterValue(10, 5));
        IntegerParameterValue first = new IntegerParameterValue(3, 2);
        IntegerParameterValue second = new IntegerParameterValue(4, 3);
        parameters.reconcile(ParameterCatalog.JWT_REFRESH_TTL_DAYS, first);

        assertThat(parameters.reconcile(ParameterCatalog.JWT_REFRESH_TTL_DAYS, second)).isTrue();
        assertThat(parameters.refreshTtl()).isEqualTo(Duration.ofDays(10));

        // The first one no longer confirms anything: only the second is waiting.
        assertThat(parameters.reconcile(ParameterCatalog.JWT_REFRESH_TTL_DAYS, second)).isFalse();
        assertThat(parameters.refreshTtl()).isEqualTo(Duration.ofDays(4));
    }

    @Test
    void aNewerReadClearsTheLowerOneWaitingForConfirmation() {
        parameters.reconcile(ParameterCatalog.JWT_REFRESH_TTL_DAYS, new IntegerParameterValue(10, 5));
        IntegerParameterValue lower = new IntegerParameterValue(3, 2);
        parameters.reconcile(ParameterCatalog.JWT_REFRESH_TTL_DAYS, lower);

        parameters.reconcile(ParameterCatalog.JWT_REFRESH_TTL_DAYS, new IntegerParameterValue(12, 6));

        assertThat(parameters.refreshTtl()).isEqualTo(Duration.ofDays(12));
        // The old lower read must be confirmed again, not applied straight away.
        assertThat(parameters.reconcile(ParameterCatalog.JWT_REFRESH_TTL_DAYS, lower)).isTrue();
        assertThat(parameters.refreshTtl()).isEqualTo(Duration.ofDays(12));
    }

    @Test
    void anOutOfRangeReadLeavesTheLowerOneWaiting() {
        parameters.reconcile(ParameterCatalog.JWT_REFRESH_TTL_DAYS, new IntegerParameterValue(10, 5));
        IntegerParameterValue lower = new IntegerParameterValue(3, 2);
        parameters.reconcile(ParameterCatalog.JWT_REFRESH_TTL_DAYS, lower);

        parameters.reconcile(ParameterCatalog.JWT_REFRESH_TTL_DAYS, new IntegerParameterValue(99, 2));

        assertThat(parameters.refreshTtl()).isEqualTo(Duration.ofDays(10));
        assertThat(parameters.reconcile(ParameterCatalog.JWT_REFRESH_TTL_DAYS, lower)).isFalse();
        assertThat(parameters.refreshTtl()).isEqualTo(Duration.ofDays(3));
    }

    @Test
    void aKeyTheServiceDoesNotReadChangesNothing() {
        assertThat(parameters.tracks("t01.unknown.key")).isFalse();
        assertThat(parameters.tracks(null)).isFalse();
        assertThat(parameters.reconcile("PAR-12", new IntegerParameterValue(4, 1))).isFalse();

        assertThat(parameters.refreshTtl()).isEqualTo(Duration.ofDays(7));
    }
}
