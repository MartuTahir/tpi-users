package ar.edu.utn.frc.tup.p4.usersservice.auth;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.DeviceSignalsRequest;
import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.DeviceSignalsResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.DeviceHistoryService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.DeviceHistoryStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.config.DeviceHistoryProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ParameterCatalog;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.DynamicParameters;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.DynamicParametersFixture;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.IntegerParameterValue;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.OrganizationResourcePolicy;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The answers the attendance service gets about a device, with no Redis. */
class DeviceHistoryServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-15T15:00:00Z");
    private static final Instant SESSION_START = NOW.minusSeconds(120);
    private static final String SID = "sid-1";
    private static final String DEVICE = "11111111-1111-1111-1111-111111111111";
    private static final String OTHER_DEVICE = "22222222-2222-2222-2222-222222222222";

    /** In-memory pairs: user to device to first seen, as the Redis store keeps them. */
    static class FakeStore implements DeviceHistoryStore {
        final Map<UUID, Map<String, Instant>> byUser = new HashMap<>();
        Duration lastRetention;

        @Override
        public void record(UUID userId, String deviceId, Instant now, Duration retention) {
            lastRetention = retention;
            byUser.computeIfAbsent(userId, id -> new HashMap<>()).putIfAbsent(deviceId, now);
        }

        @Override
        public Map<String, Instant> devicesOf(UUID userId, Instant now) {
            return byUser.getOrDefault(userId, Map.of());
        }

        @Override
        public Map<UUID, Instant> usersOf(String deviceId, Instant now) {
            Map<UUID, Instant> users = new HashMap<>();
            byUser.forEach((user, devices) -> {
                if (devices.containsKey(deviceId)) {
                    users.put(user, devices.get(deviceId));
                }
            });
            return users;
        }
    }

    FakeStore store = new FakeStore();
    TokenStore sessions = mock(TokenStore.class);
    DeviceHistoryProperties props = new DeviceHistoryProperties(Duration.ofDays(730), Duration.ofDays(730), 2);
    DynamicParameters parameters = DynamicParametersFixture.of(Duration.ofDays(7), Duration.ofDays(7),
            Duration.ofHours(168), Duration.ofDays(730), Duration.ofDays(7));
    DeviceHistoryService service = new DeviceHistoryService(store, sessions, props,
            Clock.fixed(NOW, ZoneOffset.UTC), parameters);

    UUID student = UUID.randomUUID();

    private void sessionStartedAt(Instant startedAt) {
        when(sessions.findSession(eq(student), eq(SID))).thenReturn(Optional.of(
                new TokenStore.SessionData(SID, "family", "ua", "ip", null, null, startedAt, startedAt, 0L)));
    }

    private DeviceSignalsResponse ask(String device, List<UUID> inClass) {
        return service.signals(new DeviceSignalsRequest(student, device, SID, inClass, null));
    }

    private DeviceSignalsResponse askWithCohort(String device, List<UUID> cohort) {
        return service.signals(new DeviceSignalsRequest(student, device, SID, List.of(), cohort));
    }

    @Test
    void the_very_first_device_is_not_known_and_there_are_no_known_devices() {
        sessionStartedAt(SESSION_START);
        store.byUser.put(student, new HashMap<>(Map.of(DEVICE, SESSION_START.plusSeconds(1))));

        DeviceSignalsResponse response = ask(DEVICE, List.of());

        assertThat(response.knownDevicesCount()).isZero();
        assertThat(response.deviceKnownForStudent()).isFalse();
        assertThat(response.sessionStartedAt()).isEqualTo(SESSION_START);
    }

    @Test
    void a_device_introduced_by_this_login_is_new_when_the_student_had_another() {
        sessionStartedAt(SESSION_START);
        store.byUser.put(student, new HashMap<>(Map.of(
                OTHER_DEVICE, NOW.minus(Duration.ofDays(20)),
                DEVICE, SESSION_START.plusSeconds(1))));

        DeviceSignalsResponse response = ask(DEVICE, List.of());

        assertThat(response.knownDevicesCount()).isEqualTo(1);
        assertThat(response.deviceKnownForStudent()).isFalse();
    }

    @Test
    void a_device_seen_before_this_session_is_known() {
        sessionStartedAt(SESSION_START);
        store.byUser.put(student, new HashMap<>(Map.of(DEVICE, NOW.minus(Duration.ofDays(3)))));

        DeviceSignalsResponse response = ask(DEVICE, List.of());

        assertThat(response.knownDevicesCount()).isEqualTo(1);
        assertThat(response.deviceKnownForStudent()).isTrue();
    }

    @Test
    void other_users_of_the_device_are_listed_and_the_student_is_not() {
        sessionStartedAt(SESSION_START);
        UUID other = UUID.randomUUID();
        store.byUser.put(student, new HashMap<>(Map.of(DEVICE, SESSION_START.plusSeconds(1))));
        store.byUser.put(other, new HashMap<>(Map.of(DEVICE, NOW.minus(Duration.ofDays(1)))));

        DeviceSignalsResponse response = ask(DEVICE, List.of());

        assertThat(response.deviceUsedByOtherStudentIds()).containsExactly(other);
        assertThat(response.deviceSharedInClassWith()).isEmpty();
    }

    @Test
    void the_device_is_shared_in_class_only_with_students_of_the_class_list() {
        sessionStartedAt(SESSION_START);
        UUID inClass = UUID.randomUUID();
        UUID notInClass = UUID.randomUUID();
        store.byUser.put(student, new HashMap<>(Map.of(DEVICE, SESSION_START.plusSeconds(1))));
        store.byUser.put(inClass, new HashMap<>(Map.of(DEVICE, NOW.minus(Duration.ofDays(1)))));
        store.byUser.put(notInClass, new HashMap<>(Map.of(DEVICE, NOW.minus(Duration.ofDays(2)))));

        DeviceSignalsResponse response = ask(DEVICE, List.of(inClass, UUID.randomUUID()));

        assertThat(response.deviceSharedInClassWith()).containsExactly(inClass);
        assertThat(response.deviceUsedByOtherStudentIds()).containsExactlyInAnyOrder(inClass, notInClass);
    }

    @Test
    void the_limit_on_listed_users_never_hides_a_student_of_the_class() {
        sessionStartedAt(SESSION_START);
        UUID inClass = UUID.randomUUID();
        store.byUser.put(student, new HashMap<>(Map.of(DEVICE, SESSION_START.plusSeconds(1))));
        for (int i = 0; i < 5; i++) {
            store.byUser.put(UUID.randomUUID(), new HashMap<>(Map.of(DEVICE, NOW.minus(Duration.ofDays(1)))));
        }
        store.byUser.put(inClass, new HashMap<>(Map.of(DEVICE, NOW.minus(Duration.ofDays(1)))));

        DeviceSignalsResponse response = ask(DEVICE, List.of(inClass));

        assertThat(response.deviceUsedByOtherStudentIds()).hasSize(2);
        assertThat(response.deviceSharedInClassWith()).containsExactly(inClass);
    }

    @Test
    void a_cohort_student_beyond_the_limit_is_still_reported() {
        sessionStartedAt(SESSION_START);
        UUID cohortStudent = UUID.randomUUID();
        store.byUser.put(student, new HashMap<>(Map.of(DEVICE, SESSION_START.plusSeconds(1))));
        for (int i = 0; i < 5; i++) {
            store.byUser.put(UUID.randomUUID(), new HashMap<>(Map.of(DEVICE, NOW.minus(Duration.ofDays(1)))));
        }
        store.byUser.put(cohortStudent, new HashMap<>(Map.of(DEVICE, NOW.minus(Duration.ofDays(400)))));

        DeviceSignalsResponse response = askWithCohort(DEVICE, List.of(cohortStudent));

        assertThat(response.deviceUsedByOtherStudentIds()).hasSize(2).doesNotContain(cohortStudent);
        assertThat(response.deviceUsedByCohortStudent()).isTrue();
    }

    @Test
    void the_device_is_not_used_by_the_cohort_when_none_of_its_users_belongs_to_it() {
        sessionStartedAt(SESSION_START);
        store.byUser.put(student, new HashMap<>(Map.of(DEVICE, SESSION_START.plusSeconds(1))));
        store.byUser.put(UUID.randomUUID(), new HashMap<>(Map.of(DEVICE, NOW.minus(Duration.ofDays(1)))));

        assertThat(askWithCohort(DEVICE, List.of(UUID.randomUUID())).deviceUsedByCohortStudent()).isFalse();
        assertThat(ask(DEVICE, List.of()).deviceUsedByCohortStudent()).isFalse();
    }

    @Test
    void the_users_kept_by_the_limit_are_always_the_most_recent_ones() {
        sessionStartedAt(SESSION_START);
        UUID newest = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        store.byUser.put(student, new HashMap<>(Map.of(DEVICE, SESSION_START.plusSeconds(1))));
        store.byUser.put(newest, new HashMap<>(Map.of(DEVICE, NOW.minus(Duration.ofDays(1)))));
        store.byUser.put(second, new HashMap<>(Map.of(DEVICE, NOW.minus(Duration.ofDays(2)))));
        for (int i = 0; i < 5; i++) {
            store.byUser.put(UUID.randomUUID(), new HashMap<>(Map.of(DEVICE, NOW.minus(Duration.ofDays(50)))));
        }

        assertThat(ask(DEVICE, List.of()).deviceUsedByOtherStudentIds()).containsExactly(newest, second);
    }

    @Test
    void third_party_device_history_and_class_inputs_are_limited_to_the_organization() {
        UUID organizationId = UUID.randomUUID();
        User current = account(organizationId, "current@example.test");
        User classmate = account(organizationId, "classmate@example.test");
        User cohortStudent = account(organizationId, "cohort@example.test");
        User otherOrganizationStudent = account(UUID.randomUUID(), "other@example.test");
        OrganizationResourcePolicy resourcePolicy = mock(OrganizationResourcePolicy.class);
        when(sessions.findSession(current.getId(), SID)).thenReturn(Optional.empty());
        when(resourcePolicy.existingUserIds(eq(organizationId), any()))
                .thenAnswer(invocation -> {
                    @SuppressWarnings("unchecked")
                    java.util.Collection<UUID> requested = invocation.getArgument(1);
                    return List.of(current, classmate, cohortStudent).stream()
                            .map(User::getId).filter(requested::contains).toList();
                });
        store.byUser.put(current.getId(), new HashMap<>(Map.of(DEVICE, NOW.minusSeconds(1))));
        store.byUser.put(classmate.getId(), new HashMap<>(Map.of(DEVICE, NOW.minusSeconds(2))));
        store.byUser.put(cohortStudent.getId(), new HashMap<>(Map.of(DEVICE, NOW.minusSeconds(3))));
        store.byUser.put(otherOrganizationStudent.getId(),
                new HashMap<>(Map.of(DEVICE, NOW.minusSeconds(4))));
        DeviceHistoryService scoped = new DeviceHistoryService(store, sessions, props,
                Clock.fixed(NOW, ZoneOffset.UTC), resourcePolicy, parameters);
        DeviceSignalsRequest request = new DeviceSignalsRequest(current.getId(), DEVICE, SID,
                List.of(classmate.getId(), otherOrganizationStudent.getId()),
                List.of(cohortStudent.getId(), otherOrganizationStudent.getId()));

        DeviceSignalsResponse response = scoped.signals(request, organizationId);

        assertThat(response.deviceUsedByOtherStudentIds())
                .containsExactlyInAnyOrder(classmate.getId(), cohortStudent.getId())
                .doesNotContain(otherOrganizationStudent.getId());
        assertThat(response.deviceSharedInClassWith()).containsExactly(classmate.getId());
        assertThat(response.deviceUsedByCohortStudent()).isTrue();
    }

    @Test
    void without_a_device_only_the_known_devices_are_answered() {
        sessionStartedAt(SESSION_START);
        store.byUser.put(student, new HashMap<>(Map.of(OTHER_DEVICE, NOW.minus(Duration.ofDays(9)))));

        DeviceSignalsResponse response = ask(null, List.of(UUID.randomUUID()));

        assertThat(response.knownDevicesCount()).isEqualTo(1);
        assertThat(response.deviceKnownForStudent()).isFalse();
        assertThat(response.deviceUsedByOtherStudentIds()).isEmpty();
        assertThat(response.deviceSharedInClassWith()).isEmpty();
    }

    @Test
    void an_unknown_session_counts_every_pair_as_known_so_no_false_alert_is_possible() {
        when(sessions.findSession(any(), any())).thenReturn(Optional.empty());
        store.byUser.put(student, new HashMap<>(Map.of(DEVICE, NOW.minusSeconds(1))));

        DeviceSignalsResponse response = ask(DEVICE, List.of());

        assertThat(response.sessionStartedAt()).isNull();
        assertThat(response.deviceKnownForStudent()).isTrue();
    }

    @Test
    void a_login_is_recorded_and_a_missing_device_is_ignored() {
        service.recordLogin(student, DEVICE);
        service.recordLogin(student, null);

        assertThat(store.byUser.get(student)).containsOnlyKeys(DEVICE);
    }

    @Test
    void a_failing_store_never_fails_a_login() {
        DeviceHistoryStore broken = mock(DeviceHistoryStore.class);
        doThrow(new IllegalStateException("redis down")).when(broken).record(any(), any(), any(), any());
        DeviceHistoryService fragile = new DeviceHistoryService(broken, sessions, props,
                Clock.fixed(NOW, ZoneOffset.UTC), parameters);

        assertThatCode(() -> fragile.recordLogin(student, DEVICE)).doesNotThrowAnyException();
    }

    @Test
    void a_login_is_kept_for_the_retention_backoffice_sets() {
        parameters.reconcile(ParameterCatalog.DEVICE_HISTORY_RETENTION_DAYS, new IntegerParameterValue(100, 2));

        service.recordLogin(student, DEVICE);

        assertThat(store.lastRetention).isEqualTo(Duration.ofDays(100));
    }

    private User account(UUID organizationId, String email) {
        return User.createForOrganization(organizationId, "Device", "Student", email,
                "$2a$12$h", Role.STUDENT, "v1");
    }
}
