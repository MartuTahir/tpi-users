package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

import ar.edu.utn.frc.tup.p4.usersservice.auth.store.EphemeralTokenService;
import ar.edu.utn.frc.tup.p4.usersservice.config.InvitationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.TokenHashing;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Keys, TTL clamping and the keep-vs-rotate decision of the invitation token
 * service (contract rule 1). The Redis round-trip and the atomicity live in
 * {@code InvitationTokenServiceIT}.
 */
class InvitationTokenServiceTest {

    private static final UUID COHORT = UUID.fromString("0b6f3c2e-1d4a-4c8e-9f51-7a2d3e4b5c60");
    private static final UUID ENTRY = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final String EMAIL = "ana@utn.edu.ar";
    private static final UUID MAIL_EVENT_ID = UUID.fromString("6d0f7a51-2c3b-4e8d-9a70-1f2e3d4c5b6a");
    private static final InvitationProperties PROPS =
            new InvitationProperties(5, 500, 500, Duration.ofDays(30), Duration.ofDays(30),
                    new InvitationProperties.Rate(10, Duration.ofHours(1), 10, Duration.ofHours(1),
                            3, Duration.ofMinutes(15), 10, Duration.ofMinutes(15),
                            120, Duration.ofMinutes(15),
                            30, Duration.ofMinutes(15)));

    private final ObjectMapper mapper = JsonMapper.builder().addModule(new JavaTimeModule()).build();

    private EphemeralTokenService ephemeral;
    private InvitationTokenService tokens;

    @BeforeEach
    void setUp() {
        ephemeral = mock(EphemeralTokenService.class);
        tokens = new InvitationTokenService(ephemeral, mapper, PROPS);
    }

    @Test
    void issuing_without_a_live_token_saves_token_index_and_cohort_set() {
        when(ephemeral.find(startsWith("invit:index:"))).thenReturn(Optional.empty());

        InvitationTokenIssue issue = tokens.issueOrReuse(new InvitationTokenSpec(COHORT, EMAIL, ENTRY, InvitationKind.NEW,
                "Programacion IV", Duration.ofHours(72), false, TUP_ID));

        assertThat(issue.secret()).isNotBlank();
        assertThat(issue.ttl()).isEqualTo(Duration.ofHours(72));
        assertThat(issue.state().email()).isEqualTo(EMAIL);
        assertThat(issue.state().courseName()).isEqualTo("Programacion IV");
        assertThat(issue.state().organizationId()).isEqualTo(TUP_ID);
        assertThat(issue.mailRequired()).isTrue();

        ArgumentCaptor<String> tokenJson = ArgumentCaptor.forClass(String.class);
        verify(ephemeral).save(startsWith("invit:token:"), tokenJson.capture(), eq(Duration.ofHours(72)));
        verify(ephemeral).save(startsWith("invit:index:"),
                eq(TokenHashing.sha256Base64Url(issue.secret())), eq(Duration.ofHours(72)));
        verify(ephemeral).addToSet(eq("invit:cohort:" + COHORT),
                eq(TokenHashing.sha256Base64Url(issue.secret())), eq(PROPS.maxLinkTtl()));
        assertThat(tokenJson.getValue()).contains("\"v\":1").contains(EMAIL);
    }

    @Test
    void the_cohort_revocation_set_outlives_every_link_not_the_attempt_counter() {
        InvitationProperties distinct = new InvitationProperties(5, 500, 500,
                Duration.ofDays(30), Duration.ofDays(45), PROPS.rate());
        InvitationTokenService service = new InvitationTokenService(
                ephemeral, mapper, distinct);
        when(ephemeral.find(startsWith("invit:index:"))).thenReturn(Optional.empty());

        service.issueOrReuse(new InvitationTokenSpec(COHORT, EMAIL, ENTRY, InvitationKind.NEW,
                "Programacion IV", Duration.ofDays(7), false, TUP_ID));

        // The set must live as long as the longest possible link (30 days),
        // not as long as the counter happens to live (45 days).
        verify(ephemeral).addToSet(eq("invit:cohort:" + COHORT), anyString(), eq(Duration.ofDays(30)));
    }

    @Test
    void resend_false_over_a_live_token_reuses_it_and_sends_no_mail() throws Exception {
        String live = tokens.issueOrReuse(new InvitationTokenSpec(COHORT, EMAIL, ENTRY, InvitationKind.EXISTING,
                "Programacion IV", Duration.ofDays(3), false, TUP_ID)).secret();
        String hash = TokenHashing.sha256Base64Url(live);
        InvitationTokenState state = new InvitationTokenState(1, InvitationKind.EXISTING, ENTRY,
                COHORT, EMAIL, "Programacion IV", Instant.now().plus(Duration.ofDays(3)), TUP_ID);
        when(ephemeral.find(startsWith("invit:index:"))).thenReturn(Optional.of(hash));
        when(ephemeral.find(startsWith("invit:token:"))).thenReturn(Optional.of(mapper.writeValueAsString(state)));
        when(ephemeral.find("invit:cohort-origin:" + COHORT)).thenReturn(Optional.of(TUP_ID.toString()));
        org.mockito.Mockito.clearInvocations(ephemeral);

        InvitationTokenIssue issue = tokens.issueOrReuse(new InvitationTokenSpec(COHORT, EMAIL, ENTRY, InvitationKind.EXISTING,
                "Programacion IV", Duration.ofDays(3), false, TUP_ID));

        assertThat(issue.secret()).isNull();
        assertThat(issue.ttl()).isNull();
        assertThat(issue.mailRequired()).isFalse();
        assertThat(issue.state().expiresAt()).isEqualTo(state.expiresAt());
        verify(ephemeral, never()).save(anyString(), anyString(), any());
    }

    @Test
    void resend_true_invalidates_the_index_and_issues_a_new_token() {
        String oldHash = TokenHashing.sha256Base64Url("old-token");
        when(ephemeral.consume("invit:index:" + COHORT + ":" + EMAIL)).thenReturn(Optional.of(oldHash));
        when(ephemeral.consume("invit:token:" + oldHash)).thenReturn(Optional.empty());

        InvitationTokenIssue issue = tokens.issueOrReuse(new InvitationTokenSpec(COHORT, EMAIL, ENTRY, InvitationKind.NEW,
                "Programacion IV", Duration.ofHours(72), true, TUP_ID));

        verify(ephemeral).consume("invit:token:" + oldHash);
        verify(ephemeral).removeFromSet("invit:cohort:" + COHORT, oldHash);
        // Contract rule 2: the wrong-code budget belongs to the pair and must
        // survive a resend.
        verify(ephemeral, never()).delete("invit:attempts:" + COHORT + ":" + EMAIL);
        assertThat(issue.mailRequired()).isTrue();
    }

    @Test
    void a_resend_never_resets_the_wrong_code_counter() {
        when(ephemeral.consume("invit:index:" + COHORT + ":" + EMAIL)).thenReturn(Optional.empty());
        tokens.recordCodeAttempt(COHORT, EMAIL);
        tokens.recordCodeAttempt(COHORT, EMAIL);

        tokens.issueOrReuse(new InvitationTokenSpec(COHORT, EMAIL, ENTRY, InvitationKind.NEW,
                "Programacion IV", Duration.ofHours(72), true, TUP_ID));

        verify(ephemeral, never()).delete("invit:attempts:" + COHORT + ":" + EMAIL);
    }

    @Test
    void a_token_superseded_by_a_concurrent_rotation_is_discarded_and_the_live_one_returned() throws Exception {
        String foreignHash = TokenHashing.sha256Base64Url("foreign-token");
        InvitationTokenState foreign = new InvitationTokenState(1, InvitationKind.NEW, ENTRY,
                COHORT, "otra@utn.edu.ar", "Programacion IV", Instant.now().plus(Duration.ofDays(2)), TUP_ID);
        when(ephemeral.find("invit:index:" + COHORT + ":" + EMAIL))
                .thenReturn(Optional.empty(), Optional.of(foreignHash));
        when(ephemeral.find("invit:token:" + foreignHash))
                .thenReturn(Optional.of(mapper.writeValueAsString(foreign)));
        when(ephemeral.consume(startsWith("invit:token:"))).thenReturn(Optional.empty());

        InvitationTokenIssue issue = tokens.issueOrReuse(new InvitationTokenSpec(COHORT, EMAIL, ENTRY, InvitationKind.NEW,
                "Programacion IV", Duration.ofHours(72), false, TUP_ID));

        assertThat(issue.secret()).isNull();
        assertThat(issue.mailRequired()).isFalse();
        assertThat(issue.state()).isEqualTo(foreign);
        ArgumentCaptor<String> indexWrite = ArgumentCaptor.forClass(String.class);
        verify(ephemeral).save(startsWith("invit:index:"), indexWrite.capture(), any());
        String lostHash = indexWrite.getValue();
        verify(ephemeral).consume("invit:token:" + lostHash);
        verify(ephemeral).removeFromSet("invit:cohort:" + COHORT, lostHash);
        // The re-read showed the winner's hash, so its index must be untouched.
        verify(ephemeral, never()).delete("invit:index:" + COHORT + ":" + EMAIL);
    }

    @Test
    void a_ttl_below_the_floor_is_clamped_up_and_logged() {
        when(ephemeral.find(startsWith("invit:index:"))).thenReturn(Optional.empty());

        InvitationTokenIssue issue = tokens.issueOrReuse(new InvitationTokenSpec(COHORT, EMAIL, ENTRY, InvitationKind.NEW,
                "Programacion IV", Duration.ofMinutes(10), false, TUP_ID));

        assertThat(issue.ttl()).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void a_ttl_above_the_ceiling_is_clamped_down() {
        when(ephemeral.find(startsWith("invit:index:"))).thenReturn(Optional.empty());

        InvitationTokenIssue issue = tokens.issueOrReuse(new InvitationTokenSpec(COHORT, EMAIL, ENTRY, InvitationKind.NEW,
                "Programacion IV", Duration.ofDays(90), false, TUP_ID));

        assertThat(issue.ttl()).isEqualTo(PROPS.maxLinkTtl());
    }

    @Test
    void peek_reads_without_consuming_and_consume_removes() throws Exception {
        String token = "a-token";
        String hash = TokenHashing.sha256Base64Url(token);
        InvitationTokenState state = new InvitationTokenState(1, InvitationKind.NEW, ENTRY,
                COHORT, EMAIL, "Programacion IV", Instant.now().plus(Duration.ofDays(1)), TUP_ID);
        when(ephemeral.find("invit:token:" + hash)).thenReturn(Optional.of(mapper.writeValueAsString(state)));
        when(ephemeral.consume("invit:token:" + hash)).thenReturn(Optional.of(mapper.writeValueAsString(state)));

        assertThat(tokens.peek(token)).contains(state);
        verify(ephemeral, never()).consume(anyString());
        assertThat(tokens.consume(token)).contains(state);
        verify(ephemeral).consume("invit:token:" + hash);
    }

    @Test
    void a_stored_token_without_an_organization_is_rejected() throws Exception {
        String token = "legacy-unscoped-token";
        String hash = TokenHashing.sha256Base64Url(token);
        InvitationTokenState state = new InvitationTokenState(1, InvitationKind.NEW, ENTRY,
                COHORT, EMAIL, "Programacion IV", Instant.now().plus(Duration.ofHours(1)), TUP_ID);
        ObjectNode json = (ObjectNode) mapper.valueToTree(state);
        json.remove("organization_id");
        when(ephemeral.find("invit:token:" + hash)).thenReturn(Optional.of(mapper.writeValueAsString(json)));

        assertThat(tokens.peek(token)).isEmpty();
    }

    @Test
    void the_wrong_code_counter_uses_the_atomic_increment_with_the_configured_ttl() {
        when(ephemeral.increment("invit:attempts:" + COHORT + ":" + EMAIL, PROPS.attemptsTtl()))
                .thenReturn(3L);

        assertThat(tokens.recordCodeAttempt(COHORT, EMAIL)).isEqualTo(3);
        verify(ephemeral).increment("invit:attempts:" + COHORT + ":" + EMAIL, PROPS.attemptsTtl());
    }

    @Test
    void revoking_a_cohort_deletes_every_live_token_from_the_set() throws Exception {
        String hash = TokenHashing.sha256Base64Url("live");
        InvitationTokenState state = new InvitationTokenState(1, InvitationKind.NEW, ENTRY,
                COHORT, EMAIL, "Programacion IV", Instant.now().plus(Duration.ofDays(1)), TUP_ID);
        when(ephemeral.members("invit:cohort:" + COHORT)).thenReturn(Set.of(hash));
        when(ephemeral.consume("invit:token:" + hash))
                .thenReturn(Optional.of(mapper.writeValueAsString(state)));

        assertThat(tokens.revokeCohort(COHORT)).isEqualTo(1);

        verify(ephemeral).consume("invit:token:" + hash);
        verify(ephemeral).delete("invit:index:" + COHORT + ":" + EMAIL);
        verify(ephemeral).removeFromSet("invit:cohort:" + COHORT, hash);
        // Rule 2: a revocation, like a resend, never returns the budget.
        verify(ephemeral, never()).delete("invit:attempts:" + COHORT + ":" + EMAIL);
    }

    @Test
    void restoring_only_resurrects_a_token_that_is_still_valid() {
        InvitationTokenState expired = new InvitationTokenState(1, InvitationKind.NEW, ENTRY,
                COHORT, EMAIL, "Programacion IV", Instant.now().minus(Duration.ofMinutes(1)), TUP_ID);
        InvitationTokenState live = new InvitationTokenState(1, InvitationKind.NEW, ENTRY,
                COHORT, EMAIL, "Programacion IV", Instant.now().plus(Duration.ofHours(1)), TUP_ID);

        tokens.restore("expired-token", expired);
        verify(ephemeral, never()).save(anyString(), anyString(), any());

        tokens.restore("live-token", live);
        verify(ephemeral).save(eq("invit:token:" + TokenHashing.sha256Base64Url("live-token")),
                anyString(), any(Duration.class));
        verify(ephemeral).save(eq("invit:index:" + COHORT + ":" + EMAIL),
                eq(TokenHashing.sha256Base64Url("live-token")), any(Duration.class));
    }

    @Test
    void remembering_a_mail_indexes_the_token_hash_under_the_mail_event_id() throws Exception {
        String hash = TokenHashing.sha256Base64Url("the-secret");
        InvitationTokenState queued = new InvitationTokenState(InvitationTokenState.CURRENT_VERSION,
                InvitationKind.NEW, ENTRY, COHORT, EMAIL, "Programacion IV",
                Instant.now().plus(Duration.ofDays(7)), TUP_ID);
        String stored = mapper.writeValueAsString(queued);
        when(ephemeral.find("invit:token:" + hash)).thenReturn(Optional.of(stored));
        when(ephemeral.replaceIfUnchanged(eq("invit:token:" + hash), eq(stored), anyString()))
                .thenReturn(true);

        tokens.rememberMail("the-secret", MAIL_EVENT_ID, Duration.ofDays(7));

        verify(ephemeral).save("invit:mail:" + MAIL_EVENT_ID, hash, Duration.ofDays(7));
        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(ephemeral).replaceIfUnchanged(eq("invit:token:" + hash), eq(stored), json.capture());
        assertThat(json.getValue()).contains(MAIL_EVENT_ID.toString());
    }

    @Test
    void a_mail_whose_link_died_while_it_was_queued_leaves_no_index() {
        when(ephemeral.find(startsWith("invit:token:"))).thenReturn(Optional.empty());

        tokens.rememberMail("revoked", MAIL_EVENT_ID, Duration.ofDays(7));

        verify(ephemeral, never()).save(eq("invit:mail:" + MAIL_EVENT_ID), anyString(), any());
    }

    @Test
    void a_second_mail_for_the_same_link_drops_the_previous_index() throws Exception {
        String hash = TokenHashing.sha256Base64Url("twice");
        UUID previous = UUID.randomUUID();
        InvitationTokenState first = new InvitationTokenState(InvitationTokenState.CURRENT_VERSION,
                InvitationKind.NEW, ENTRY, COHORT, EMAIL, "Programacion IV",
                Instant.now().plus(Duration.ofDays(7)), InvitationDeliveryStatus.QUEUED, null, null,
                previous, TUP_ID);
        String stored = mapper.writeValueAsString(first);
        when(ephemeral.find("invit:token:" + hash)).thenReturn(Optional.of(stored));
        when(ephemeral.replaceIfUnchanged(eq("invit:token:" + hash), eq(stored), anyString()))
                .thenReturn(true);

        tokens.rememberMail("twice", MAIL_EVENT_ID, Duration.ofDays(7));

        verify(ephemeral).delete("invit:mail:" + previous);
        verify(ephemeral).save("invit:mail:" + MAIL_EVENT_ID, hash, Duration.ofDays(7));
    }

    @Test
    void a_result_for_another_mail_of_the_same_link_is_ignored() throws Exception {
        String hash = TokenHashing.sha256Base64Url("resent");
        InvitationTokenState sent = new InvitationTokenState(InvitationTokenState.CURRENT_VERSION,
                InvitationKind.NEW, ENTRY, COHORT, EMAIL, "Programacion IV",
                Instant.now().plus(Duration.ofDays(7)), InvitationDeliveryStatus.QUEUED, null, null,
                UUID.randomUUID(), TUP_ID);
        when(ephemeral.find("invit:mail:" + MAIL_EVENT_ID)).thenReturn(Optional.of(hash));
        when(ephemeral.find("invit:token:" + hash))
                .thenReturn(Optional.of(mapper.writeValueAsString(sent)));

        assertThat(tokens.applyDelivery(MAIL_EVENT_ID, InvitationDeliveryStatus.BOUNCED,
                Instant.now(), "old mail", EMAIL)).isEqualTo(InvitationDeliveryOutcome.IGNORED);
        verify(ephemeral, never()).replaceIfUnchanged(anyString(), anyString(), anyString());
        verify(ephemeral).delete("invit:mail:" + MAIL_EVENT_ID);
    }

    @Test
    void a_result_for_a_mail_this_service_never_queued_is_UNKNOWN() {
        when(ephemeral.find("invit:mail:" + MAIL_EVENT_ID)).thenReturn(Optional.empty());

        assertThat(tokens.applyDelivery(MAIL_EVENT_ID, InvitationDeliveryStatus.SENT,
                Instant.now(), null, EMAIL)).isEqualTo(InvitationDeliveryOutcome.UNKNOWN);
        verify(ephemeral, never()).save(anyString(), anyString(), any());
    }

    @Test
    void a_result_for_a_revoked_or_rotated_token_discards_the_index() throws Exception {
        String hash = TokenHashing.sha256Base64Url("gone");
        when(ephemeral.find("invit:mail:" + MAIL_EVENT_ID)).thenReturn(Optional.of(hash));
        when(ephemeral.find("invit:token:" + hash)).thenReturn(Optional.empty());

        assertThat(tokens.applyDelivery(MAIL_EVENT_ID, InvitationDeliveryStatus.SENT,
                Instant.now(), null, EMAIL)).isEqualTo(InvitationDeliveryOutcome.UNKNOWN);
        verify(ephemeral).delete("invit:mail:" + MAIL_EVENT_ID);
        verify(ephemeral, never()).save(anyString(), anyString(), any());
    }

    @Test
    void a_result_arriving_after_the_link_expired_is_EXPIRED_and_discarded() throws Exception {
        String hash = TokenHashing.sha256Base64Url("late");
        InvitationTokenState expired = new InvitationTokenState(InvitationTokenState.CURRENT_VERSION,
                InvitationKind.NEW, ENTRY, COHORT, EMAIL, "Programacion IV",
                Instant.now().minus(Duration.ofMinutes(1)), TUP_ID);
        when(ephemeral.find("invit:mail:" + MAIL_EVENT_ID)).thenReturn(Optional.of(hash));
        when(ephemeral.find("invit:token:" + hash))
                .thenReturn(Optional.of(mapper.writeValueAsString(expired)));

        assertThat(tokens.applyDelivery(MAIL_EVENT_ID, InvitationDeliveryStatus.SENT,
                Instant.now(), null, EMAIL)).isEqualTo(InvitationDeliveryOutcome.EXPIRED);
        verify(ephemeral).delete("invit:mail:" + MAIL_EVENT_ID);
        verify(ephemeral, never()).save(anyString(), anyString(), any());
    }

    @Test
    void a_result_addressed_to_another_recipient_is_IGNORED_and_keeps_the_index() throws Exception {
        String hash = TokenHashing.sha256Base64Url("rotated");
        InvitationTokenState current = new InvitationTokenState(InvitationTokenState.CURRENT_VERSION,
                InvitationKind.NEW, ENTRY, COHORT, EMAIL, "Programacion IV",
                Instant.now().plus(Duration.ofDays(1)), TUP_ID);
        when(ephemeral.find("invit:mail:" + MAIL_EVENT_ID)).thenReturn(Optional.of(hash));
        when(ephemeral.find("invit:token:" + hash))
                .thenReturn(Optional.of(mapper.writeValueAsString(current)));

        assertThat(tokens.applyDelivery(MAIL_EVENT_ID, InvitationDeliveryStatus.SENT,
                Instant.now(), null, "otra@utn.edu.ar")).isEqualTo(InvitationDeliveryOutcome.IGNORED);
        verify(ephemeral, never()).delete(anyString());
        verify(ephemeral, never()).save(anyString(), anyString(), any());
    }

    @Test
    void an_applied_result_replaces_the_state_without_touching_its_lifetime() throws Exception {
        String hash = TokenHashing.sha256Base64Url("live");
        Instant expiresAt = Instant.now().plus(Duration.ofDays(2));
        InvitationTokenState queued = new InvitationTokenState(InvitationTokenState.CURRENT_VERSION,
                InvitationKind.NEW, ENTRY, COHORT, EMAIL, "Programacion IV", expiresAt, TUP_ID);
        String stored = mapper.writeValueAsString(queued);
        when(ephemeral.find("invit:mail:" + MAIL_EVENT_ID)).thenReturn(Optional.of(hash));
        when(ephemeral.find("invit:token:" + hash)).thenReturn(Optional.of(stored));
        when(ephemeral.replaceIfUnchanged(eq("invit:token:" + hash), eq(stored), anyString()))
                .thenReturn(true);
        Instant occurredAt = Instant.now();

        assertThat(tokens.applyDelivery(MAIL_EVENT_ID, InvitationDeliveryStatus.SENT,
                occurredAt, null, EMAIL)).isEqualTo(InvitationDeliveryOutcome.APPLIED);

        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(ephemeral).replaceIfUnchanged(eq("invit:token:" + hash), eq(stored), json.capture());
        assertThat(json.getValue()).contains("\"v\":1").contains("\"deliveryStatus\":\"SENT\"");
        // The TTL is never re-applied: KEEPTTL keeps the one already stored.
        verify(ephemeral, never()).save(anyString(), anyString(), any());
        verify(ephemeral, never()).delete("invit:mail:" + MAIL_EVENT_ID);
    }

    @Test
    void a_token_consumed_between_the_read_and_the_write_is_never_recreated() throws Exception {
        String hash = TokenHashing.sha256Base64Url("redeemed");
        InvitationTokenState queued = new InvitationTokenState(InvitationTokenState.CURRENT_VERSION,
                InvitationKind.NEW, ENTRY, COHORT, EMAIL, "Programacion IV",
                Instant.now().plus(Duration.ofDays(1)), TUP_ID);
        String stored = mapper.writeValueAsString(queued);
        when(ephemeral.find("invit:mail:" + MAIL_EVENT_ID)).thenReturn(Optional.of(hash));
        // First read sees the link; by the second one it was redeemed or revoked.
        when(ephemeral.find("invit:token:" + hash))
                .thenReturn(Optional.of(stored))
                .thenReturn(Optional.empty());

        assertThat(tokens.applyDelivery(MAIL_EVENT_ID, InvitationDeliveryStatus.SENT,
                Instant.now(), null, EMAIL)).isEqualTo(InvitationDeliveryOutcome.UNKNOWN);

        // The write was attempted against the value it read and rejected; it
        // never recreated the key with a plain save.
        verify(ephemeral).replaceIfUnchanged(eq("invit:token:" + hash), eq(stored), anyString());
        verify(ephemeral, never()).save(anyString(), anyString(), any());
        verify(ephemeral).delete("invit:mail:" + MAIL_EVENT_ID);
    }

    @Test
    void a_lost_compare_and_set_is_retried_against_the_fresh_state() throws Exception {
        String hash = TokenHashing.sha256Base64Url("contended");
        Instant expiresAt = Instant.now().plus(Duration.ofDays(1));
        InvitationTokenState queued = new InvitationTokenState(InvitationTokenState.CURRENT_VERSION,
                InvitationKind.NEW, ENTRY, COHORT, EMAIL, "Programacion IV", expiresAt, TUP_ID);
        InvitationTokenState sent = queued.withDelivery(InvitationDeliveryStatus.SENT,
                Instant.parse("2026-10-20T12:00:00Z"), null);
        String first = mapper.writeValueAsString(queued);
        String second = mapper.writeValueAsString(sent);
        when(ephemeral.find("invit:mail:" + MAIL_EVENT_ID)).thenReturn(Optional.of(hash));
        when(ephemeral.find("invit:token:" + hash))
                .thenReturn(Optional.of(first))
                .thenReturn(Optional.of(second));
        when(ephemeral.replaceIfUnchanged(eq("invit:token:" + hash), eq(first), anyString()))
                .thenReturn(false);
        when(ephemeral.replaceIfUnchanged(eq("invit:token:" + hash), eq(second), anyString()))
                .thenReturn(true);

        assertThat(tokens.applyDelivery(MAIL_EVENT_ID, InvitationDeliveryStatus.BOUNCED,
                Instant.parse("2026-10-20T12:05:00Z"), "relay", EMAIL))
                .isEqualTo(InvitationDeliveryOutcome.APPLIED);
    }

    @Test
    void a_result_whose_provider_clock_is_behind_still_applies() throws Exception {
        String hash = TokenHashing.sha256Base64Url("skewed");
        Instant sentAt = Instant.parse("2026-10-20T12:00:00Z");
        InvitationTokenState sent = new InvitationTokenState(InvitationTokenState.CURRENT_VERSION,
                InvitationKind.NEW, ENTRY, COHORT, EMAIL, "Programacion IV",
                Instant.now().plus(Duration.ofDays(1)), InvitationDeliveryStatus.SENT, sentAt, null, null, TUP_ID);
        String stored = mapper.writeValueAsString(sent);
        when(ephemeral.find("invit:mail:" + MAIL_EVENT_ID)).thenReturn(Optional.of(hash));
        when(ephemeral.find("invit:token:" + hash)).thenReturn(Optional.of(stored));
        when(ephemeral.replaceIfUnchanged(eq("invit:token:" + hash), eq(stored), anyString()))
                .thenReturn(true);

        assertThat(tokens.applyDelivery(MAIL_EVENT_ID, InvitationDeliveryStatus.BOUNCED,
                sentAt.minusSeconds(30), "stale relay clock", EMAIL))
                .isEqualTo(InvitationDeliveryOutcome.APPLIED);
    }
}
