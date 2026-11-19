package ar.edu.utn.frc.tup.p4.usersservice.auth.services;

import ar.edu.utn.frc.tup.p4.usersservice.auth.dto.TrustedDeviceListResponse;
import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TrustedDeviceAudit.RemovalReason;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TrustedDeviceData;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TrustedDeviceStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TrustedDeviceStore.Rotation;
import ar.edu.utn.frc.tup.p4.usersservice.config.CookieProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.TrustedDeviceProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.IntegerParameterValue;
import ar.edu.utn.frc.tup.p4.usersservice.shared.parameters.TrustedDeviceLimitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ClientContext;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocation;
import ar.edu.utn.frc.tup.p4.usersservice.users.geo.GeoLocator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DEC-56: every branch of the login decision, the registration and the management of trusted
 * devices, against a mocked store. The atomic parts live in {@code RedisTrustedDeviceStoreIT}.
 */
class TrustedDeviceServiceTest {

    private static final String WINDOWS = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/126.0 Safari/537";

    private final UUID user = UUID.randomUUID();
    private final TrustedDeviceProperties props = new TrustedDeviceProperties(Duration.ofDays(10), 5, 10,
            Duration.ofHours(48), Duration.ofSeconds(10), "PAR-99");
    private final TrustedDeviceCookieService cookies = new TrustedDeviceCookieService(new CookieProperties(true), props);
    private final TrustedDeviceLimitProvider limit = new TrustedDeviceLimitProvider(props);
    private final ClientContext client = new ClientContext("10.0.0.1", WINDOWS, "dev");

    private TrustedDeviceStore store;
    private TrustedDeviceAudit audit;
    private CredentialService credentials;
    private PlatformTransactionManager transactions;
    private TrustedDeviceService service;
    private FakeTransport transport;

    @BeforeEach
    void setUp() {
        store = mock(TrustedDeviceStore.class);
        audit = mock(TrustedDeviceAudit.class);
        credentials = mock(CredentialService.class);
        when(credentials.organizationTrustedDevicesLimit(user)).thenReturn(OptionalInt.empty());
        transactions = mock(PlatformTransactionManager.class);
        GeoLocator geo = mock(GeoLocator.class);
        when(geo.locate(anyString())).thenReturn(new GeoLocation("AR", "Cordoba"));
        service = new TrustedDeviceService(store, cookies, new TrustedDeviceLimits(credentials, limit), audit, geo,
                Clock.fixed(Instant.parse("2026-10-19T12:00:00Z"), ZoneOffset.UTC), transactions);
        transport = new FakeTransport();
    }

    private static TrustedDeviceData device(String id, String hash) {
        return new TrustedDeviceData(id, hash, 1L, "Windows", "Chrome", "Windows", "10.0.0.1", "AR", "Cordoba", 1L, 1L, null);
    }

    private String presentValidCookie() {
        String token = cookies.newToken();
        transport.cookie = token;
        return token;
    }

    // ---- login with the cookie ----

    @Test
    void without_a_cookie_the_second_factor_is_asked_and_redis_is_not_touched() {
        assertThat(service.tryConsume(user, transport, client)).isFalse();

        verify(store, never()).rotate(any(), anyString(), anyString(), anyString(), anyInt());
    }

    @Test
    void a_malformed_cookie_is_cleared_without_consulting_redis() {
        transport.cookie = "not-a-token";

        assertThat(service.tryConsume(user, transport, client)).isFalse();

        assertThat(transport.cleared).isTrue();
        verify(store, never()).rotate(any(), anyString(), anyString(), anyString(), anyInt());
    }

    @Test
    void a_valid_cookie_is_rotated_and_the_new_token_is_handed_to_the_browser() {
        String token = presentValidCookie();
        TrustedDeviceData previous = device("d1", cookies.hash(token));
        when(store.rotate(eq(user), eq(cookies.hash(token)), anyString(), eq("Windows"), eq(5)))
                .thenReturn(new Rotation.Rotated(previous, previous));
        when(store.trim(user, 5)).thenReturn(List.of());

        assertThat(service.tryConsume(user, transport, client)).isTrue();

        assertThat(transport.written).isNotNull().isNotEqualTo(token);
        assertThat(TrustedDeviceCookieService.wellFormed(transport.written)).isTrue();
        assertThat(transport.cleared).isFalse();
    }

    @Test
    void an_organization_at_zero_turns_the_feature_off_for_its_users_even_if_the_platform_allows_it() {
        when(credentials.organizationTrustedDevicesLimit(user)).thenReturn(OptionalInt.of(0));
        presentValidCookie();
        when(store.trim(user, 0)).thenReturn(List.of("d1"));

        assertThat(service.allowed(user)).isFalse();
        assertThat(service.tryConsume(user, transport, client)).isFalse();
        assertThat(service.remember(user, transport, client)).isFalse();

        verify(audit).removed(user, "d1", RemovalReason.LIMIT_REDUCED);
        verify(store, never()).rotate(any(), anyString(), anyString(), anyString(), anyInt());
    }

    @Test
    void an_organization_value_wins_over_the_platform_one_in_both_directions() {
        when(credentials.organizationTrustedDevicesLimit(user)).thenReturn(OptionalInt.of(7));
        limit.reconcile(new IntegerParameterValue(0, 1));

        assertThat(service.allowed(user)).isTrue();
        assertThat(service.list(user, transport).maxDevices()).isEqualTo(7);

        limit.reconcile(new IntegerParameterValue(5, 2));
    }

    @Test
    void an_organization_without_a_value_follows_the_platform_one() {
        assertThat(service.allowed(user)).isTrue();
        assertThat(service.list(user, transport).maxDevices()).isEqualTo(5);
    }

    @Test
    void a_failed_read_of_the_limit_asks_for_the_code_and_discards_no_device() {
        when(credentials.organizationTrustedDevicesLimit(user)).thenThrow(new IllegalStateException("db down"));
        presentValidCookie();

        assertThat(service.tryConsume(user, transport, client)).isFalse();

        verify(store, never()).trim(any(), anyInt());
        assertThat(transport.read(user)).isNotNull();
    }

    @Test
    void a_failed_read_of_the_limit_at_the_password_step_does_not_offer_to_remember_and_does_not_throw() {
        when(credentials.organizationTrustedDevicesLimit(user)).thenThrow(new IllegalStateException("db down"));

        assertThat(service.allowed(user)).isFalse();
    }

    @Test
    void a_failed_read_of_the_limit_while_listing_fails_the_list_and_discards_no_device() {
        when(credentials.organizationTrustedDevicesLimit(user)).thenThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> service.list(user, transport)).isInstanceOf(IllegalStateException.class);

        verify(store, never()).trim(any(), anyInt());
        verify(store, never()).revokeAll(any());
    }

    @Test
    void lowering_the_limit_discards_the_rest_when_the_device_in_use_comes_back() {
        presentValidCookie();
        limit.reconcile(new IntegerParameterValue(2, 1));
        TrustedDeviceData previous = device("d1", "h");
        when(store.rotate(eq(user), anyString(), anyString(), anyString(), eq(2)))
                .thenReturn(new Rotation.Rotated(previous, previous));
        when(store.trim(user, 2)).thenReturn(List.of("old1", "old2"));

        assertThat(service.tryConsume(user, transport, client)).isTrue();

        verify(audit).removed(user, "old1", RemovalReason.LIMIT_REDUCED);
        verify(audit).removed(user, "old2", RemovalReason.LIMIT_REDUCED);
    }

    @Test
    void a_reused_token_revokes_every_device_audits_the_theft_and_asks_for_the_code() {
        presentValidCookie();
        when(store.rotate(eq(user), anyString(), anyString(), anyString(), anyInt()))
                .thenReturn(new Rotation.Reused("d1"));
        when(store.revokeAll(user)).thenReturn(List.of("d1", "d2"));

        assertThat(service.tryConsume(user, transport, client)).isFalse();

        verify(audit).theftDetected(user, "d1", 2);
        verify(audit).removed(user, "d1", RemovalReason.SECURITY);
        verify(audit).removed(user, "d2", RemovalReason.SECURITY);
        assertThat(transport.cleared).isTrue();
    }

    @Test
    void a_replay_inside_the_grace_window_asks_for_the_code_without_revoking_or_clearing() {
        presentValidCookie();
        when(store.rotate(eq(user), anyString(), anyString(), anyString(), anyInt()))
                .thenReturn(new Rotation.GraceReplay());

        assertThat(service.tryConsume(user, transport, client)).isFalse();

        verify(store, never()).revokeAll(any());
        assertThat(transport.cleared).isFalse();
    }

    @Test
    void an_unknown_token_is_cleared_and_revokes_nothing() {
        presentValidCookie();
        when(store.rotate(eq(user), anyString(), anyString(), anyString(), anyInt()))
                .thenReturn(new Rotation.Unknown());

        assertThat(service.tryConsume(user, transport, client)).isFalse();

        assertThat(transport.cleared).isTrue();
        verify(store, never()).revokeAll(any());
    }

    @Test
    void a_device_that_fell_out_of_the_ranking_is_audited_and_the_code_is_asked() {
        presentValidCookie();
        when(store.rotate(eq(user), anyString(), anyString(), anyString(), anyInt()))
                .thenReturn(new Rotation.Dropped("d9"));

        assertThat(service.tryConsume(user, transport, client)).isFalse();

        verify(audit).removed(user, "d9", RemovalReason.LIMIT_REDUCED);
        assertThat(transport.cleared).isTrue();
    }

    @Test
    void with_the_feature_off_the_cookie_is_not_honoured_and_what_exists_is_purged() {
        presentValidCookie();
        limit.reconcile(new IntegerParameterValue(0, 1));
        when(store.trim(user, 0)).thenReturn(List.of("d1"));

        assertThat(service.tryConsume(user, transport, client)).isFalse();

        verify(store, never()).rotate(any(), anyString(), anyString(), anyString(), anyInt());
        verify(audit).removed(user, "d1", RemovalReason.LIMIT_REDUCED);
        assertThat(transport.cleared).isTrue();
    }

    @Test
    void a_redis_failure_is_fail_closed() {
        presentValidCookie();
        when(store.rotate(eq(user), anyString(), anyString(), anyString(), anyInt()))
                .thenThrow(new IllegalStateException("redis down"));

        assertThat(service.tryConsume(user, transport, client)).isFalse();
    }

    @Test
    void an_audit_that_fails_does_not_break_the_login_and_the_theft_is_still_handled() {
        presentValidCookie();
        when(store.rotate(eq(user), anyString(), anyString(), anyString(), anyInt()))
                .thenReturn(new Rotation.Reused("d1"));
        when(store.revokeAll(user)).thenReturn(List.of("d1"));
        doThrow(new IllegalStateException("outbox down")).when(audit).theftDetected(user, "d1", 1);
        doThrow(new IllegalStateException("outbox down")).when(audit).removed(user, "d1", RemovalReason.SECURITY);

        assertThat(service.tryConsume(user, transport, client)).isFalse();

        verify(store).revokeAll(user);
        assertThat(transport.cleared).isTrue();
    }

    @Test
    void an_audit_that_fails_does_not_stop_a_rotated_device_from_logging_in() {
        presentValidCookie();
        TrustedDeviceData previous = device("d1", "h");
        when(store.rotate(eq(user), anyString(), anyString(), anyString(), anyInt()))
                .thenReturn(new Rotation.Rotated(previous, previous));
        when(store.trim(user, 5)).thenReturn(List.of("old"));
        doThrow(new IllegalStateException("outbox down")).when(audit).removed(user, "old", RemovalReason.LIMIT_REDUCED);

        assertThat(service.tryConsume(user, transport, client)).isTrue();

        assertThat(transport.written).isNotNull();
    }

    @Test
    void the_audit_of_the_login_path_is_written_in_a_transaction_of_its_own() {
        presentValidCookie();
        when(store.rotate(eq(user), anyString(), anyString(), anyString(), anyInt()))
                .thenReturn(new Rotation.Dropped("d9"));

        service.tryConsume(user, transport, client);

        ArgumentCaptor<TransactionDefinition> definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactions).getTransaction(definition.capture());
        assertThat(definition.getValue().getPropagationBehavior())
                .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        verify(audit).removed(user, "d9", RemovalReason.LIMIT_REDUCED);
    }

    @Test
    void a_failure_that_is_not_the_stores_is_not_hidden_as_a_redis_failure() {
        presentValidCookie();
        TrustedDeviceData previous = device("d1", "h");
        when(store.rotate(eq(user), anyString(), anyString(), anyString(), anyInt()))
                .thenReturn(new Rotation.Rotated(previous, previous));
        transport.failOnWrite = true;

        assertThatThrownBy(() -> service.tryConsume(user, transport, client))
                .isInstanceOf(IllegalStateException.class).hasMessage("cookie write failed");
    }

    // ---- remembering after the second factor ----

    @Test
    void remember_does_nothing_when_the_feature_is_off() {
        limit.reconcile(new IntegerParameterValue(0, 1));

        assertThat(service.remember(user, transport, client)).isFalse();

        verify(store, never()).register(any(), any(), anyInt());
    }

    @Test
    void remember_registers_a_new_device_audits_it_and_sets_the_cookie() {
        when(store.register(eq(user), any(), eq(5))).thenReturn(List.of("old"));

        assertThat(service.remember(user, transport, client)).isTrue();

        assertThat(TrustedDeviceCookieService.wellFormed(transport.written)).isTrue();
        verify(audit).added(eq(user), any(TrustedDeviceData.class));
        verify(audit).removed(user, "old", RemovalReason.EVICTED);
    }

    @Test
    void remember_stores_only_the_hash_and_the_labels_never_the_raw_user_agent() {
        service.remember(user, transport, client);

        var captured = org.mockito.ArgumentCaptor.forClass(TrustedDeviceData.class);
        verify(store).register(eq(user), captured.capture(), eq(5));
        TrustedDeviceData saved = captured.getValue();
        assertThat(saved.tokenHash()).isEqualTo(cookies.hash(transport.written)).isNotEqualTo(transport.written);
        assertThat(saved.device()).isEqualTo("Windows");
        assertThat(saved.browser()).isEqualTo("Chrome");
        assertThat(saved.toString()).doesNotContain("Mozilla");
    }

    @Test
    void remember_with_a_valid_own_cookie_rotates_in_place_without_duplicating() {
        presentValidCookie();
        TrustedDeviceData previous = device("d1", "h");
        when(store.rotate(eq(user), anyString(), anyString(), anyString(), eq(5)))
                .thenReturn(new Rotation.Rotated(previous, previous));

        assertThat(service.remember(user, transport, client)).isTrue();

        verify(store, never()).register(any(), any(), anyInt());
    }

    @Test
    void remember_never_breaks_the_login_when_redis_fails() {
        when(store.register(any(), any(), anyInt())).thenThrow(new IllegalStateException("redis down"));

        assertThat(service.remember(user, transport, client)).isFalse();
    }

    @Test
    void remember_still_trusts_the_device_when_its_audit_fails() {
        doThrow(new IllegalStateException("outbox down")).when(audit).added(eq(user), any(TrustedDeviceData.class));

        assertThat(service.remember(user, transport, client)).isTrue();

        assertThat(TrustedDeviceCookieService.wellFormed(transport.written)).isTrue();
    }

    // ---- list / revoke ----

    @Test
    void the_list_marks_the_current_device_and_reports_how_many_it_trimmed() {
        String token = presentValidCookie();
        when(store.trim(user, 5)).thenReturn(List.of("gone"));
        when(store.list(user)).thenReturn(List.of(device("d1", cookies.hash(token)), device("d2", "other")));

        TrustedDeviceListResponse response = service.list(user, transport);

        assertThat(response.maxDevices()).isEqualTo(5);
        assertThat(response.trimmed()).isEqualTo(1);
        assertThat(response.items()).extracting("id", "current").containsExactly(
                org.assertj.core.groups.Tuple.tuple("d1", true), org.assertj.core.groups.Tuple.tuple("d2", false));
        verify(audit).removed(user, "gone", RemovalReason.LIMIT_REDUCED);
    }

    @Test
    void renaming_answers_with_the_device_the_store_returned_without_a_second_read() {
        String id = UUID.randomUUID().toString();
        when(store.rename(eq(user), eq(id), any())).thenReturn(java.util.Optional.of(device(id, "h")));

        assertThat(service.rename(user, id, "Casa", transport).id()).isEqualTo(id);

        verify(store, never()).find(any(), anyString());
    }

    @Test
    void listing_does_not_depend_on_the_audit_of_what_it_trimmed() {
        when(store.trim(user, 5)).thenReturn(List.of("gone"));
        when(store.list(user)).thenReturn(List.of());
        doThrow(new IllegalStateException("outbox down")).when(audit).removed(user, "gone", RemovalReason.LIMIT_REDUCED);

        TrustedDeviceListResponse response = service.list(user, transport);

        assertThat(response.trimmed()).isEqualTo(1);
    }

    @Test
    void revoking_a_malformed_unknown_or_foreign_id_answers_the_same_404() {
        String foreign = UUID.randomUUID().toString();
        when(store.find(user, foreign)).thenReturn(java.util.Optional.empty());

        for (String id : new String[] {"not-a-uuid", "", null, foreign}) {
            assertThatThrownBy(() -> service.revoke(user, id, transport))
                    .isInstanceOfSatisfying(ApiException.class,
                            e -> assertThat(e.getCode()).isEqualTo(UsersErrorCode.USERS_TRUSTED_DEVICE_NOT_FOUND));
        }
        verify(store, never()).delete(any(), anyString());
    }

    @Test
    void revoking_the_current_device_deletes_its_cookie() {
        String token = presentValidCookie();
        String id = UUID.randomUUID().toString();
        when(store.find(user, id)).thenReturn(java.util.Optional.of(device(id, cookies.hash(token))));
        when(store.delete(user, id)).thenReturn(true);

        service.revoke(user, id, transport);

        assertThat(transport.cleared).isTrue();
        verify(audit).removed(user, id, RemovalReason.USER);
    }

    @Test
    void revoking_another_device_keeps_the_cookie() {
        presentValidCookie();
        String id = UUID.randomUUID().toString();
        when(store.find(user, id)).thenReturn(java.util.Optional.of(device(id, "someone-else")));
        when(store.delete(user, id)).thenReturn(true);

        service.revoke(user, id, transport);

        assertThat(transport.cleared).isFalse();
    }

    @Test
    void revoke_all_is_idempotent_and_always_clears_the_cookie() {
        when(store.revokeAll(user)).thenReturn(List.of());

        service.revokeAll(user, transport);

        assertThat(transport.cleared).isTrue();
        verify(audit, never()).removed(any(), anyString(), any());
    }

    @Test
    void revoke_all_audits_every_device_removed() {
        when(store.revokeAll(user)).thenReturn(List.of("a", "b", "c"));

        service.revokeAll(user, transport);

        verify(audit).removed(user, "a", RemovalReason.USER);
        verify(audit).removed(user, "b", RemovalReason.USER);
        verify(audit).removed(user, "c", RemovalReason.USER);
    }

    // ---- rename ----

    private String renameTo(String id, String name) {
        var captor = org.mockito.ArgumentCaptor.forClass(String.class);
        when(store.rename(eq(user), eq(id), any())).thenReturn(java.util.Optional.of(device(id, "h")));
        service.rename(user, id, name, transport);
        verify(store).rename(eq(user), eq(id), captor.capture());
        return captor.getValue();
    }

    @Test
    void a_label_is_trimmed_and_a_blank_one_clears_it() {
        String id = UUID.randomUUID().toString();
        assertThat(renameTo(id, "  Notebook de casa  ")).isEqualTo("Notebook de casa");
    }

    @Test
    void null_empty_or_blank_removes_the_label() {
        String id = UUID.randomUUID().toString();
        for (String blank : new String[] {null, "", "   "}) {
            when(store.rename(eq(user), eq(id), any())).thenReturn(java.util.Optional.of(device(id, "h")));
            service.rename(user, id, blank, transport);
        }
        verify(store, org.mockito.Mockito.times(3)).rename(user, id, null);
    }

    @Test
    void forty_characters_are_fine_and_forty_one_are_a_validation_error() {
        String id = UUID.randomUUID().toString();
        assertThat(renameTo(id, "a".repeat(40))).hasSize(40);
        assertThatThrownBy(() -> service.rename(user, id, "a".repeat(41), transport))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(UsersErrorCode.VALIDATION_ERROR));
    }

    @Test
    void control_characters_are_a_validation_error() {
        String id = UUID.randomUUID().toString();
        for (String bad : new String[] {"a" + '\t' + "b", "a" + '\n' + "b", "a" + (char) 0 + "b"}) {
            assertThatThrownBy(() -> service.rename(user, id, bad, transport))
                    .isInstanceOf(ApiException.class);
        }
        verify(store, never()).rename(any(), anyString(), any());
    }

    @Test
    void renaming_a_malformed_missing_or_vanished_device_answers_the_same_404() {
        String id = UUID.randomUUID().toString();
        when(store.rename(user, id, "x")).thenReturn(java.util.Optional.empty());

        for (String target : new String[] {"nope", id}) {
            assertThatThrownBy(() -> service.rename(user, target, "x", transport))
                    .isInstanceOfSatisfying(ApiException.class,
                            e -> assertThat(e.getCode()).isEqualTo(UsersErrorCode.USERS_TRUSTED_DEVICE_NOT_FOUND));
        }
    }

    @Test
    void a_rename_is_not_audited() {
        renameTo(UUID.randomUUID().toString(), "x");
        org.mockito.Mockito.verifyNoInteractions(audit);
    }

    /** The cookie of one exchange. */
    private static final class FakeTransport implements TrustedDeviceTransport {
        private String cookie;
        private String written;
        private boolean cleared;
        private boolean failOnWrite;
        private final List<UUID> askedFor = new ArrayList<>();

        @Override
        public String read(UUID userId) {
            askedFor.add(userId);
            return cookie;
        }

        @Override
        public void write(UUID userId, String token) {
            if (failOnWrite) {
                throw new IllegalStateException("cookie write failed");
            }
            written = token;
        }

        @Override
        public void clear(UUID userId) {
            cleared = true;
        }
    }
}
