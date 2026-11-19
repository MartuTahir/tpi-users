package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.support.FakeBackoffice;
import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.TermsVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsAcceptanceEventType;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.TermsVersionStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPack;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsAcceptanceRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.TermsVersionRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.LegalSettingsService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsVersionActivationJob;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsAuditRecorder;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsVersionEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.SemanticVersion;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.TermsVersionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.hamcrest.Matcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.context.WebApplicationContext;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * B6 - every row of the plan's scenario matrix (section 3), against a real
 * MySQL.
 *
 * <p><b>Shared-JVM isolation (B6's own note):</b> every test here that
 * activates, retires or schedules a version mutates the ONE global
 * ACTIVE/SCHEDULED row that every other IT in the suite can see. All such
 * mutation lives in THIS class, nowhere else, and every helper is written to
 * be order-independent: {@link #publishNow} cancels any leftover SCHEDULED
 * row and lets the activation job retire whatever was ACTIVE, regardless of
 * which test (in this class or another) left it there. The class also relaxes
 * the cooldown to 0 days before each test, since the 7-day default would
 * otherwise reject a same-run {@code publishNow} call against a version this
 * same class just activated moments before. No other test in the suite reads
 * {@code legal_settings}, so relaxing it here is safe for the whole JVM.
 * Nothing here ever compares against a hardcoded version string.
 */
@Import({TestRosterStub.Config.class, FakeBackoffice.Config.class})
class TermsOfServiceIT extends AbstractIntegrationTest {

    private static final String PASSWORD = "validpassword1";

    @Autowired TermsVersionRepository termsRepo;
    @Autowired TermsVersionService termsVersions;
    @Autowired LegalSettingsService legalSettings;
    @Autowired UserRepository users;
    @Autowired TermsAcceptanceRepository acceptances;
    @Autowired ObjectMapper mapper;
    @Autowired WebApplicationContext context;
    @Autowired PasswordEncoder encoder;
    @Autowired PlatformTransactionManager txManager;
    @Autowired TermsVersionEventPublisher termsEvents;
    @Autowired TermsAuditRecorder auditRecorder;
    @Autowired KafkaTopicsProperties topics;
    @Autowired TestRosterStub roster;
    @Autowired InitialPackAssignment initialPacks;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        legalSettings.update(0, "es");
        roster.reset();
        // Defensive: a test that asserts 7c and forgets to cancel its own
        // SCHEDULED draft must not make every later test's schedule() calls
        // fail with "already scheduled" too.
        clearAnyScheduled();
    }

    private static String uniqueCode(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }

    private static Map<Role, Map<String, String>> sectionsFor(String code) {
        Map<Role, Map<String, String>> sections = new EnumMap<>(Role.class);
        for (Role role : Role.values()) {
            sections.put(role, Map.of("es", "Texto " + code + " para " + role));
        }
        return sections;
    }

    private static Map<String, String> summaryFor(String code) {
        return Map.of("es", "Resumen de " + code);
    }

    /** Cancels any leftover SCHEDULED row so a fresh schedule() never hits 7c by accident. */
    private void clearAnyScheduled() {
        termsVersions.getScheduledVersion().ifPresent(v -> termsVersions.cancelSchedule(v.getId()));
    }

    /**
     * Creates a DRAFT, schedules it with a small safety margin over "now" (the
     * service re-reads the clock a moment after this method captures it, so
     * an exact "now" occasionally lands in the past) and activates it
     * immediately, retiring whatever was ACTIVE - using a throwaway job
     * instance with its own clock, the same pattern {@code LoginHistoryPurgeIT}
     * uses, instead of the disabled Spring-managed job bean. The margin is
     * also what makes {@code enforcementDelay = Duration.ZERO} land in the
     * past by the time a caller's later HTTP request reads the real clock.
     *
     * @param code the version's public identifier
     * @param enforcementDelay offset from {@code effectiveFrom} for the
     *        enforcement date, or {@code null} for no enforcement date
     * @return the now-ACTIVE version
     */
    private TermsVersion publishNow(String code, Duration enforcementDelay) {
        clearAnyScheduled();
        UUID id = termsVersions.createDraft(code, sectionsFor(code), summaryFor(code));
        Instant effectiveFrom = Instant.now().plusMillis(100);
        Instant enforcementDate = enforcementDelay == null ? null : effectiveFrom.plus(enforcementDelay);
        termsVersions.schedule(id, effectiveFrom, enforcementDate);
        new TermsVersionActivationJob(termsRepo, users, acceptances, termsEvents, auditRecorder, txManager,
                Clock.fixed(effectiveFrom.plusMillis(10), ZoneOffset.UTC)).run();
        return termsRepo.findByIdAndDeletedAtIsNull(id).orElseThrow();
    }

    private User activeUser(String email, String acceptedVersion) {
        return activeUser(email, Role.STUDENT, acceptedVersion);
    }

    /** The security chain resolves roles from the persisted row, not from the header (see WhitelistPaginationIT). */
    private User activeUser(String email, Role role, String acceptedVersion) {
        User u = User.create("Ana", "Perez", email, encoder.encode(PASSWORD), role, acceptedVersion);
        u.forceStatusForTest(AccountStatus.ACTIVE);
        u.completeOnboarding(true);
        u.clearFirstLogin();
        return users.saveAndFlush(u);
    }

    /**
     * A real ADMIN/GESTOR row, accepted up to whatever is currently live so
     * the TERMS gate never blocks it regardless of what another test in this
     * class left ACTIVE.
     */
    private User staffUser(String email, Role role) {
        String current = termsRepo.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE)
                .map(TermsVersion::getVersionCode).orElse(null);
        User user = activeUser(email, role, current);
        if (role == Role.ADMIN) {
            initialPacks.give(user.getId(), FactoryPack.PLATFORM_SUPER_ADMIN);
        }
        return user;
    }

    private static String email(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@frc.utn.edu.ar";
    }

    private static String studentRegistrationBody(String email, String legajo, String termsVersion) {
        return """
                {"first_names":"Ana","last_names":"Perez","legajo":"%s","email":"%s",
                 "password":"%s","invitation_code":"PROG4-2026-A1","terms_version":"%s",
                 "organization_slug":"tup"}
                """.formatted(legajo, email, PASSWORD, termsVersion);
    }

    @Test
    void scenario_1a_registration_is_rejected_without_the_live_version() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v1a"), null);
        String legajo = "L" + UUID.randomUUID().toString().substring(0, 10);
        mvc.perform(post("/api/users/public/registration/student")
                        .contentType("application/json")
                        .content(studentRegistrationBody(email("s1a"), legajo, active.getVersionCode())))
                .andExpect(status().isOk());

        mvc.perform(post("/api/users/public/registration/student")
                        .contentType("application/json")
                        .content(studentRegistrationBody(email("s1a-stale"),
                                "L" + UUID.randomUUID().toString().substring(0, 10), "stale-" + UUID.randomUUID())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(endsWith("validation")));
    }

    @Test
    void scenario_2a_a_never_accepted_account_is_gated_until_it_accepts() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v2a"), null);
        User account = activeUser(email("s2a"), null);

        mvc.perform(get("/api/users/me/access-history")
                        .header("X-Principal-Type", "user").header("X-User-Id", account.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(endsWith("terms-pending")));

        // DEC-T01: never accepted blocks even without an enforcementDate - the
        // frontend gate relies on this flag to redirect proactively, not only
        // on a reactive 403 from some other endpoint.
        mvc.perform(get("/api/users/me")
                        .header("X-Principal-Type", "user").header("X-User-Id", account.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.terms_reacceptance_required").value(true));

        mvc.perform(post("/api/users/me/terms/accept")
                        .header("X-Principal-Type", "user").header("X-User-Id", account.getId().toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json")
                        .content("{\"terms_version\":\"" + active.getVersionCode() + "\"}"))
                .andExpect(status().isNoContent());

        mvc.perform(get("/api/users/me/access-history")
                        .header("X-Principal-Type", "user").header("X-User-Id", account.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk());

        assertThat(acceptances.findByUserIdAndDeletedAtIsNullOrderByOccurredAtDesc(
                account.getId(), PageRequest.of(0, 5)).getContent())
                .anyMatch(a -> a.getEventType() == TermsAcceptanceEventType.ACCEPTED
                        && a.getVersionCode().equals(active.getVersionCode()));
    }

    /**
     * A bootstrap-style ADMIN (DEC-T08) is born with BOTH mustChangePassword
     * and a null acceptedTermsVersion at once. The password-change endpoint
     * is the PASSWORD gate's own exit, so it must stay reachable regardless
     * of TERMS - without that exemption this 403s with terms-pending before
     * ever reaching PasswordService, and the account can never clear its
     * one-time bootstrap password. Found by manually reproducing this exact
     * account shape against a real stack: curl isolated it to this endpoint
     * alone (GET /me and POST /me/terms/accept already worked), ruling out
     * a session/auth problem before looking at the gate annotation.
     */
    @Test
    void bootstrap_admin_can_change_password_before_accepting_terms() throws Exception {
        publishNow(uniqueCode("v-bootstrap"), null);
        User admin = User.createAdmin("Admin", "Inicial", email("bootstrap-admin"),
                encoder.encode(PASSWORD), null);
        admin = users.saveAndFlush(admin);

        mvc.perform(post("/api/users/auth/password/change")
                        .header("X-Principal-Type", "user").header("X-User-Id", admin.getId().toString())
                        .header("X-User-Roles", "ADMIN")
                        .contentType("application/json")
                        .content("{\"current_password\":\"" + PASSWORD + "\","
                                + "\"new_password\":\"a-brand-new-password-1\"}"))
                .andExpect(status().isOk());

        assertThat(users.findById(admin.getId()).orElseThrow().mustChangePassword()).isFalse();
    }

    /**
     * Follow-up of the scenario above: once the gate ORDER puts TERMS before
     * ONBOARDING (gates.guard.ts), the onboarding-completion endpoint no
     * longer needs its own TERMS exemption - a caller can only reach it once
     * terms are already accepted by construction. Confirms the exemption
     * removed from {@code /me/onboarding} still leaves it correctly blocked
     * when terms are pending, instead of silently letting a direct API call
     * skip acceptance (DEC-T01: always blocking, no exception).
     */
    @Test
    void onboarding_stays_blocked_by_terms_once_the_gate_order_resolves_terms_first() throws Exception {
        publishNow(uniqueCode("v-onb-order"), null);
        User user = User.create("Ana", "Perez", email("onb-order"), encoder.encode(PASSWORD),
                Role.STUDENT, null);
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user = users.saveAndFlush(user);

        mvc.perform(patch("/api/users/me/onboarding")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json")
                        .content("{\"tour_ok\":true}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(endsWith("terms-pending")));
    }

    @Test
    void scenario_3_an_account_that_already_accepted_passes_with_no_gate() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v3"), null);
        User user = activeUser(email("s3"), active.getVersionCode());

        mvc.perform(get("/api/users/me")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.terms_reacceptance_required").value(false))
                .andExpect(jsonPath("$.newer_terms_available").value(false));
    }

    @Test
    void scenario_4a_a_newer_version_without_enforcement_date_never_blocks() throws Exception {
        TermsVersion previous = publishNow(uniqueCode("v4a-old"), null);
        User user = activeUser(email("s4a"), previous.getVersionCode());
        publishNow(uniqueCode("v4a-new"), null);

        mvc.perform(get("/api/users/me")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.terms_reacceptance_required").value(false))
                .andExpect(jsonPath("$.newer_terms_available").value(true));

        mvc.perform(get("/api/users/me/access-history")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk());
    }

    @Test
    void dismiss_notice_with_a_specific_version_code_marks_that_one_seen_not_the_active_one() throws Exception {
        TermsVersion active = publishNow(uniqueCode("vdis-a"), null);
        User user = activeUser(email("sdismiss"), active.getVersionCode());
        UUID draftId = termsVersions.createDraft(uniqueCode("vdis-u"), sectionsFor("vdu"), summaryFor("vdu"));
        termsVersions.schedule(draftId, Instant.now().plus(Duration.ofDays(5)), null);
        TermsVersion upcoming = termsRepo.findByIdAndDeletedAtIsNull(draftId).orElseThrow();

        String body = mapper.writeValueAsString(Map.of("version_code", upcoming.getVersionCode()));
        mvc.perform(post("/api/users/me/terms/dismiss-notice")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json").content(body))
                .andExpect(status().isNoContent());

        User reloaded = users.findById(user.getId()).orElseThrow();
        assertThat(reloaded.getTermsLastSeenVersion()).isEqualTo(upcoming.getVersionCode());
    }

    @Test
    void scenario_5a_a_future_enforcement_date_does_not_block_yet() throws Exception {
        TermsVersion previous = publishNow(uniqueCode("v5a-old"), null);
        User user = activeUser(email("s5a"), previous.getVersionCode());
        publishNow(uniqueCode("v5a-new"), Duration.ofDays(10));

        mvc.perform(get("/api/users/me")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.terms_reacceptance_required").value(false));

        mvc.perform(get("/api/users/me/access-history")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk());
    }

    @Test
    void scenario_5b_6_blocks_once_the_enforcement_date_is_reached_even_mid_session() throws Exception {
        TermsVersion previous = publishNow(uniqueCode("v5b-old"), null);
        User user = activeUser(email("s5b"), previous.getVersionCode());
        // enforcementDate = effectiveFrom (scheduling time + the small margin
        // publishNow uses): sleep past it so the real HTTP request below is
        // guaranteed to read a real clock already after it, deterministically
        // rather than hoping the surrounding test code took long enough.
        TermsVersion newVersion = publishNow(uniqueCode("v5b-new"), Duration.ZERO);
        Thread.sleep(300);

        mvc.perform(get("/api/users/me/access-history")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(endsWith("terms-pending")));

        mvc.perform(get("/api/users/me")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.terms_reacceptance_required").value(true))
                .andExpect(jsonPath("$.current_terms_version").value(newVersion.getVersionCode()));
    }

    @Test
    void a_premature_acceptance_of_a_scheduled_version_does_not_block_the_current_one() throws Exception {
        TermsVersion active = publishNow(uniqueCode("vpre-act"), null);
        User user = activeUser(email("spre"), active.getVersionCode());
        UUID upcomingId = termsVersions.createDraft(uniqueCode("vpre-up"), sectionsFor("vpre"), summaryFor("vpre"));
        TermsVersion upcoming = termsVersions.requireLive(upcomingId);
        // A small margin, not seconds: once promoted below, this becomes the real
        // ACTIVE row's effectiveFrom, and anything bigger risks still being in the
        // future by the time a later, much faster test reads a real clock against
        // it, poisoning its own cooldown math (same margin publishNow itself uses).
        Instant upcomingEffectiveFrom = Instant.now().plusMillis(100);
        termsVersions.schedule(upcomingId, upcomingEffectiveFrom, null);

        mvc.perform(post("/api/users/me/terms/accept")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json")
                        .content("{\"terms_version\":\"" + upcoming.getVersionCode() + "\"}"))
                .andExpect(status().isNoContent());

        // Accepting the upcoming version early must not touch acceptedTermsVersion -
        // the gate still has to see the current ACTIVE version as accepted.
        mvc.perform(get("/api/users/me/access-history")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk());
        assertThat(users.findByIdAndDeletedAtIsNull(user.getId())).hasValueSatisfying(u -> {
            assertThat(u.getAcceptedTermsVersion()).isEqualTo(active.getVersionCode());
            assertThat(u.getPreAcceptedTermsVersion()).isEqualTo(upcoming.getVersionCode());
        });

        // Once the activation job promotes the upcoming version to ACTIVE, the
        // pre-acceptance is carried over automatically, no further action needed.
        new TermsVersionActivationJob(termsRepo, users, acceptances, termsEvents, auditRecorder, txManager,
                Clock.fixed(upcomingEffectiveFrom.plusMillis(10), ZoneOffset.UTC)).run();

        assertThat(users.findByIdAndDeletedAtIsNull(user.getId())).hasValueSatisfying(u -> {
            assertThat(u.getAcceptedTermsVersion()).isEqualTo(upcoming.getVersionCode());
            assertThat(u.getPreAcceptedTermsVersion()).isNull();
        });
    }

    @Test
    void withdrawing_a_premature_acceptance_leaves_the_active_version_untouched() throws Exception {
        TermsVersion active = publishNow(uniqueCode("vwd-act"), null);
        User user = activeUser(email("swd"), active.getVersionCode());
        UUID upcomingId = termsVersions.createDraft(uniqueCode("vwd-up"), sectionsFor("vwd"), summaryFor("vwd"));
        TermsVersion upcoming = termsVersions.requireLive(upcomingId);
        termsVersions.schedule(upcomingId, Instant.now().plusMillis(100), null);
        mvc.perform(post("/api/users/me/terms/accept")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json")
                        .content("{\"terms_version\":\"" + upcoming.getVersionCode() + "\"}"))
                .andExpect(status().isNoContent());

        mvc.perform(post("/api/users/me/terms/withdraw-pre-acceptance")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isNoContent());

        // Withdrawing an early acceptance never ends the session - it only ever
        // touched preAcceptedTermsVersion, so the gate was never affected.
        mvc.perform(get("/api/users/me/access-history")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk());
        assertThat(users.findByIdAndDeletedAtIsNull(user.getId())).hasValueSatisfying(u -> {
            assertThat(u.getAcceptedTermsVersion()).isEqualTo(active.getVersionCode());
            assertThat(u.getPreAcceptedTermsVersion()).isNull();
        });

        // Nothing left to withdraw a second time.
        mvc.perform(post("/api/users/me/terms/withdraw-pre-acceptance")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void scenario_7a_publishing_before_the_cooldown_elapsed_is_rejected() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v7a-active"), null);
        legalSettings.update(7, "es");
        UUID draftId = termsVersions.createDraft(uniqueCode("v7a-draft"), sectionsFor("v7a"), summaryFor("v7a"));

        assertThatThrownBy(() ->
                        termsVersions.schedule(draftId, active.getEffectiveFrom().plus(Duration.ofDays(1)), null))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.TERMS_COOLDOWN_NOT_ELAPSED));
    }

    @Test
    void scenario_7b_the_activation_job_promotes_a_due_scheduled_version() {
        publishNow(uniqueCode("v7b-old"), null);
        UUID draftId = termsVersions.createDraft(uniqueCode("v7b-new"), sectionsFor("v7b"), summaryFor("v7b"));
        Instant now = Instant.now();
        // Only a couple of seconds out, not days: once promoted, this becomes
        // the real ACTIVE row's effectiveFrom, and a far-future value would
        // poison every later test's cooldown math against it (minDays is
        // added on top of it). A couple of seconds is already in the past by
        // the time any later test reads it, same as every other publishNow.
        Instant effectiveFrom = now.plusSeconds(2);
        termsVersions.schedule(draftId, effectiveFrom, null);

        // Not due yet with the real clock.
        new TermsVersionActivationJob(termsRepo, users, acceptances, termsEvents, auditRecorder, txManager,
                Clock.fixed(now, ZoneOffset.UTC)).run();
        assertThat(termsRepo.findByIdAndDeletedAtIsNull(draftId).orElseThrow().getStatus())
                .isEqualTo(TermsVersionStatus.SCHEDULED);

        // Due once the job's own clock reaches effectiveFrom.
        new TermsVersionActivationJob(termsRepo, users, acceptances, termsEvents, auditRecorder, txManager,
                Clock.fixed(effectiveFrom.plusSeconds(1), ZoneOffset.UTC)).run();
        assertThat(termsRepo.findByIdAndDeletedAtIsNull(draftId).orElseThrow().getStatus())
                .isEqualTo(TermsVersionStatus.ACTIVE);

        assertThat(termsRepo.findByStatusAndDeletedAtIsNull(TermsVersionStatus.ACTIVE)).hasValueSatisfying(
                v -> assertThat(v.getId()).isEqualTo(draftId));

        OutboxEvent published = findOutboxEvent(draftId, "TERMS_VERSION_PUBLISHED");
        assertThat(published.getDestinationTopic()).isEqualTo(topics.usersEvents());
    }

    @Test
    void scenario_7c_scheduling_while_another_is_already_scheduled_is_rejected() {
        publishNow(uniqueCode("v7c-active"), null);
        UUID firstDraft = termsVersions.createDraft(uniqueCode("v7c-first"), sectionsFor("v7c1"), summaryFor("v7c1"));
        UUID secondDraft = termsVersions.createDraft(uniqueCode("v7c-second"), sectionsFor("v7c2"), summaryFor("v7c2"));
        termsVersions.schedule(firstDraft, Instant.now().plus(Duration.ofDays(1)), null);

        assertThatThrownBy(() ->
                        termsVersions.schedule(secondDraft, Instant.now().plus(Duration.ofDays(2)), null))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ErrorTypes.TERMS_VERSION_ALREADY_SCHEDULED));

        termsVersions.cancelSchedule(firstDraft);
    }

    @Test
    void scenario_24_cancelling_a_pre_accepted_schedule_notifies_and_dismisses_once(
    ) throws Exception {
        TermsVersion active = publishNow(uniqueCode("v24-act"), null);
        User user = activeUser(email("s24"), active.getVersionCode());
        UUID upcomingId = termsVersions.createDraft(uniqueCode("v24-up"), sectionsFor("v24"), summaryFor("v24"));
        TermsVersion upcoming = termsVersions.requireLive(upcomingId);
        termsVersions.schedule(upcomingId, Instant.now().plus(Duration.ofDays(5)), null);

        // Pre-accepted early, same as the scenario in the plan that motivated this.
        mvc.perform(post("/api/users/me/terms/accept")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json")
                        .content("{\"terms_version\":\"" + upcoming.getVersionCode() + "\"}"))
                .andExpect(status().isNoContent());

        termsVersions.cancelSchedule(upcomingId);

        // The dangling pre-acceptance is cleared (DEC-T17, already covered elsewhere)
        // and /me now carries the cancelled version so the profile can explain it.
        mvc.perform(get("/api/users/me")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelled_terms_version").value(upcoming.getVersionCode()))
                .andExpect(jsonPath("$.current_terms_version").value(active.getVersionCode()));

        mvc.perform(post("/api/users/me/terms/dismiss-cancelled-notice")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json")
                        .content("{\"version_code\":\"" + upcoming.getVersionCode() + "\"}"))
                .andExpect(status().isNoContent());

        // Dismissed: does not keep showing for the same cancelled version.
        mvc.perform(get("/api/users/me")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelled_terms_version").value(nullValue()));
    }

    @Test
    void scenario_24b_dismissing_a_cancelled_notice_rejects_malformed_bodies() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v24b-act"), null);
        User user = activeUser(email("s24b"), active.getVersionCode());

        for (String body : new String[] {
                "{}", "{\"version_code\":null}", "{\"version_code\":\"\"}", "{\"version_code\":\"   \"}",
                "{\"version_code\":\"" + "v".repeat(51) + "\"}", "null"}) {
            mvc.perform(post("/api/users/me/terms/dismiss-cancelled-notice")
                            .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                            .header("X-User-Roles", "STUDENT")
                            .contentType("application/json")
                            .content(body))
                    .andExpect(status().isBadRequest());
        }

        mvc.perform(post("/api/users/me/terms/dismiss-cancelled-notice")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void scenario_24c_only_accounts_told_about_the_launch_hear_about_its_cancellation() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v24c-act"), null);
        User reader = activeUser(email("s24c-reader"), active.getVersionCode());
        User bystander = activeUser(email("s24c-by"), active.getVersionCode());
        UUID upcomingId = termsVersions.createDraft(uniqueCode("v24c-up"), sectionsFor("v24c"), summaryFor("v24c"));
        String code = termsVersions.requireLive(upcomingId).getVersionCode();
        termsVersions.schedule(upcomingId, Instant.now().plus(Duration.ofDays(5)), null);
        dismissScheduledNotice(reader, code);

        termsVersions.cancelSchedule(upcomingId);

        assertCancelledNotice(reader, code);
        assertCancelledNotice(bystander, null);

        // Acknowledging some other code is a no-op: it can neither clear this one nor pre-dismiss a future one.
        dismissCancelledNotice(reader, "not-the-pending-one", status().isNoContent());
        assertCancelledNotice(reader, code);
        dismissCancelledNotice(reader, code, status().isNoContent());
        assertCancelledNotice(reader, null);
    }

    @Test
    void scenario_24d_a_reused_version_code_shows_its_second_cancellation_again() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v24d-act"), null);
        User user = activeUser(email("s24d"), active.getVersionCode());
        String code = uniqueCode("v24d-up");
        UUID firstRun = termsVersions.createDraft(code, sectionsFor("v24d1"), summaryFor("v24d1"));
        termsVersions.schedule(firstRun, Instant.now().plus(Duration.ofDays(5)), null);
        dismissScheduledNotice(user, code);
        termsVersions.cancelSchedule(firstRun);
        assertCancelledNotice(user, code);
        dismissCancelledNotice(user, code, status().isNoContent());
        assertCancelledNotice(user, null);

        // The admin withdraws the draft and later reuses the very same code.
        termsVersions.deleteDraft(firstRun);
        UUID secondRun = termsVersions.createDraft(code, sectionsFor("v24d2"), summaryFor("v24d2"));
        termsVersions.schedule(secondRun, Instant.now().plus(Duration.ofDays(5)), null);
        dismissScheduledNotice(user, code);
        termsVersions.cancelSchedule(secondRun);

        assertCancelledNotice(user, code);
    }

    @Test
    void scenario_25_a_scheduled_version_is_news_until_dismissed_and_again_after_a_relaunch() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v25-act"), null);
        User user = activeUser(email("s25"), active.getVersionCode());
        assertNewerTermsAvailable(user, false);

        String code = uniqueCode("v25-up");
        UUID run = termsVersions.createDraft(code, sectionsFor("v25a"), summaryFor("v25a"));
        termsVersions.schedule(run, Instant.now().plus(Duration.ofDays(5)), null);
        assertNewerTermsAvailable(user, true);

        dismissScheduledNotice(user, code);
        assertNewerTermsAvailable(user, false);
        // The dismissal is reported back so the profile can keep "Ignorar" hidden after a reload.
        mvc.perform(get("/api/users/me")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.terms_last_seen_version").value(code));

        // The admin pulls it back, edits it and schedules it again under the very same code.
        termsVersions.cancelSchedule(run);
        // Having heard of the launch, the account now has its cancellation to acknowledge.
        assertNewerTermsAvailable(user, true);
        termsVersions.editDraft(run, sectionsFor("v25b"), summaryFor("v25b"));
        giveCodeBack(run, code);
        termsVersions.schedule(run, Instant.now().plus(Duration.ofDays(6)), null);
        assertNewerTermsAvailable(user, true);
        assertThat(users.findById(user.getId()).orElseThrow().getTermsLastSeenVersion()).isNull();

        termsVersions.cancelSchedule(run);
    }

    @Test
    void scenario_25d_a_cancelled_launch_is_news_until_the_cancellation_is_acknowledged() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v25d-act"), null);
        User user = activeUser(email("s25d"), active.getVersionCode());
        String code = uniqueCode("v25d-up");
        UUID run = termsVersions.createDraft(code, sectionsFor("v25d"), summaryFor("v25d"));
        termsVersions.schedule(run, Instant.now().plus(Duration.ofDays(5)), null);
        dismissScheduledNotice(user, code);
        assertNewerTermsAvailable(user, false);

        termsVersions.cancelSchedule(run);
        assertCancelledNotice(user, code);
        assertNewerTermsAvailable(user, true);

        dismissCancelledNotice(user, code, status().isNoContent());
        assertNewerTermsAvailable(user, false);
    }

    @Test
    void scenario_25e_me_names_the_scheduled_version_so_a_relaunch_is_visible_with_the_flag_unchanged()
            throws Exception {
        TermsVersion active = publishNow(uniqueCode("v25e-act"), null);
        User user = activeUser(email("s25e"), active.getVersionCode());
        mvc.perform(get("/api/users/me")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scheduled_terms_version").value(nullValue()));

        String code = uniqueCode("v25e-up");
        UUID run = termsVersions.createDraft(code, sectionsFor("v25e"), summaryFor("v25e"));
        termsVersions.schedule(run, Instant.now().plus(Duration.ofDays(5)), null);
        mvc.perform(get("/api/users/me")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scheduled_terms_version").value(code))
                .andExpect(jsonPath("$.newer_terms_available").value(true));

        // Pulled back and replaced by another code, the flag never leaves `true` for this account
        // (it never dismissed anything), but the announced version is a different one.
        termsVersions.cancelSchedule(run);
        String other = uniqueCode("v25e-other");
        UUID second = termsVersions.createDraft(other, sectionsFor("v25e2"), summaryFor("v25e2"));
        termsVersions.schedule(second, Instant.now().plus(Duration.ofDays(6)), null);
        mvc.perform(get("/api/users/me")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scheduled_terms_version").value(other))
                .andExpect(jsonPath("$.newer_terms_available").value(true));
        termsVersions.cancelSchedule(second);
    }

    @Test
    void scenario_25f_a_relaunch_under_the_same_code_changes_the_revision_even_if_nobody_dismissed()
            throws Exception {
        TermsVersion active = publishNow(uniqueCode("v25f-act"), null);
        User user = activeUser(email("s25f"), active.getVersionCode());
        String code = uniqueCode("v25f-up");
        UUID run = termsVersions.createDraft(code, sectionsFor("v25f"), summaryFor("v25f"));
        termsVersions.schedule(run, Instant.now().plus(Duration.ofDays(5)), null);
        String first = scheduledRevision(user);
        assertThat(first).isNotBlank();
        assertThat(scheduledRevision(user)).isEqualTo(first);

        // Cancelled, edited and scheduled again under the same code: this account never
        // dismissed anything, so no other field of /me moves.
        Thread.sleep(20);
        termsVersions.cancelSchedule(run);
        termsVersions.editDraft(run, sectionsFor("v25f2"), summaryFor("v25f2"));
        giveCodeBack(run, code);
        termsVersions.schedule(run, Instant.now().plus(Duration.ofDays(6)), null);

        assertNewerTermsAvailable(user, true);
        assertThat(scheduledRevision(user)).isNotEqualTo(first);
        termsVersions.cancelSchedule(run);
    }

    /** The `scheduled_terms_revision` that `GET /me` reports for the account. */
    private String scheduledRevision(User user) throws Exception {
        String body = mvc.perform(get("/api/users/me")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).path("scheduled_terms_revision").asText("");
    }

    @Test
    void scenario_25b_a_relaunch_keeps_the_dismissal_of_a_different_version() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v25b-act"), null);
        User user = activeUser(email("s25b"), active.getVersionCode());
        String otherCode = uniqueCode("v25b-other");
        UUID other = termsVersions.createDraft(otherCode, sectionsFor("v25bo"), summaryFor("v25bo"));
        termsVersions.schedule(other, Instant.now().plus(Duration.ofDays(5)), null);
        dismissScheduledNotice(user, otherCode);
        termsVersions.cancelSchedule(other);

        UUID run = termsVersions.createDraft(uniqueCode("v25b-up"), sectionsFor("v25br"), summaryFor("v25br"));
        termsVersions.schedule(run, Instant.now().plus(Duration.ofDays(5)), null);

        assertThat(users.findById(user.getId()).orElseThrow().getTermsLastSeenVersion()).isEqualTo(otherCode);
        termsVersions.cancelSchedule(run);
    }

    @Test
    void scenario_25c_a_pre_accepted_scheduled_version_is_not_news_any_more() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v25c-act"), null);
        User user = activeUser(email("s25c"), active.getVersionCode());
        String code = uniqueCode("v25c-up");
        UUID run = termsVersions.createDraft(code, sectionsFor("v25c"), summaryFor("v25c"));
        termsVersions.schedule(run, Instant.now().plus(Duration.ofDays(5)), null);
        assertNewerTermsAvailable(user, true);

        mvc.perform(post("/api/users/me/terms/accept")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(Map.of("terms_version", code))))
                .andExpect(status().isNoContent());

        assertNewerTermsAvailable(user, false);
        termsVersions.cancelSchedule(run);
    }

    /** Asserts the {@code newer_terms_available} claim {@code GET /me} reports for the account. */
    private void assertNewerTermsAvailable(User user, boolean expected) throws Exception {
        mvc.perform(get("/api/users/me")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.newer_terms_available").value(expected));
    }

    @Test
    void scenario_24e_a_newer_cancellation_replaces_an_older_one_that_was_never_dismissed() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v24e-act"), null);
        User user = activeUser(email("s24e"), active.getVersionCode());
        UUID first = termsVersions.createDraft(uniqueCode("v24e-a"), sectionsFor("v24ea"), summaryFor("v24ea"));
        String firstCode = termsVersions.requireLive(first).getVersionCode();
        termsVersions.schedule(first, Instant.now().plus(Duration.ofDays(5)), null);
        dismissScheduledNotice(user, firstCode);
        termsVersions.cancelSchedule(first);
        assertCancelledNotice(user, firstCode);

        UUID second = termsVersions.createDraft(uniqueCode("v24e-b"), sectionsFor("v24eb"), summaryFor("v24eb"));
        String secondCode = termsVersions.requireLive(second).getVersionCode();
        termsVersions.schedule(second, Instant.now().plus(Duration.ofDays(5)), null);
        dismissScheduledNotice(user, secondCode);
        termsVersions.cancelSchedule(second);

        assertCancelledNotice(user, secondCode);
        // The stale acknowledgement of the older one must not swallow the newer notice.
        dismissCancelledNotice(user, firstCode, status().isNoContent());
        assertCancelledNotice(user, secondCode);
    }

    @Test
    void scenario_24f_a_cancelled_version_that_is_rescheduled_and_activated_leaves_me() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v24f-act"), null);
        User user = activeUser(email("s24f"), active.getVersionCode());
        UUID id = termsVersions.createDraft(uniqueCode("v24f-up"), sectionsFor("v24f"), summaryFor("v24f"));
        String code = termsVersions.requireLive(id).getVersionCode();
        termsVersions.schedule(id, Instant.now().plus(Duration.ofDays(5)), null);
        dismissScheduledNotice(user, code);
        termsVersions.cancelSchedule(id);
        assertCancelledNotice(user, code);
        assertThat(termsRepo.findByIdAndDeletedAtIsNull(id).orElseThrow().getCancelledAt()).isNotNull();

        Instant effectiveFrom = Instant.now().plusMillis(100);
        giveCodeBack(id, code);
        termsVersions.schedule(id, effectiveFrom, null);

        assertThat(termsRepo.findByIdAndDeletedAtIsNull(id).orElseThrow().getCancelledAt()).isNull();
        assertCancelledNotice(user, null);

        new TermsVersionActivationJob(termsRepo, users, acceptances, termsEvents, auditRecorder, txManager,
                Clock.fixed(effectiveFrom.plusMillis(10), ZoneOffset.UTC)).run();
        assertThat(termsRepo.findByIdAndDeletedAtIsNull(id).orElseThrow().getStatus())
                .isEqualTo(TermsVersionStatus.ACTIVE);
        assertCancelledNotice(user, null);
    }

    @Test
    void scenario_22_23_scheduling_then_cancelling_leaves_two_chained_outbox_rows() {
        publishNow(uniqueCode("v22-act"), null);
        UUID id = termsVersions.createDraft(uniqueCode("v22-up"), sectionsFor("v22"), summaryFor("v22"));
        String code = termsVersions.requireLive(id).getVersionCode();

        termsVersions.schedule(id, Instant.now().plus(Duration.ofDays(5)), null);
        termsVersions.cancelSchedule(id);

        OutboxEvent scheduled = findOutboxEvent(id, "TERMS_VERSION_SCHEDULED");
        OutboxEvent cancelled = findOutboxEvent(id, "TERMS_VERSION_SCHEDULE_CANCELLED");
        assertThat(scheduled.getAggregateId()).isEqualTo(cancelled.getAggregateId()).isEqualTo(id);
        assertThat(scheduled.getMessageKey()).isEqualTo(cancelled.getMessageKey());
        assertThat(scheduled.getDestinationTopic()).isEqualTo(cancelled.getDestinationTopic())
                .isEqualTo(topics.usersEvents());
        assertThat(scheduled.getCreatedAt()).isBeforeOrEqualTo(cancelled.getCreatedAt());
        assertThat(scheduled.getPayload()).contains(code);
        assertThat(cancelled.getPayload()).contains(code);
    }

    @Test
    void scenario_22_23_a_rejected_schedule_or_cancel_writes_no_outbox_row() {
        TermsVersion active = publishNow(uniqueCode("v22r-act"), null);
        UUID id = termsVersions.createDraft(uniqueCode("v22r-up"), sectionsFor("v22r"), summaryFor("v22r"));
        legalSettings.update(7, "es");

        assertThatThrownBy(() -> termsVersions.schedule(id, active.getEffectiveFrom().plus(Duration.ofDays(1)), null))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> termsVersions.cancelSchedule(id)).isInstanceOf(ApiException.class);

        assertThat(countOutboxEvents(id, "TERMS_VERSION_SCHEDULED")).isZero();
        assertThat(countOutboxEvents(id, "TERMS_VERSION_SCHEDULE_CANCELLED")).isZero();
    }

    private void dismissScheduledNotice(User user, String code) throws Exception {
        mvc.perform(post("/api/users/me/terms/dismiss-notice")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(Map.of("version_code", code))))
                .andExpect(status().isNoContent());
    }

    private void dismissCancelledNotice(User user, String code, ResultMatcher expected) throws Exception {
        mvc.perform(post("/api/users/me/terms/dismiss-cancelled-notice")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json")
                        .content(mapper.writeValueAsString(Map.of("version_code", code))))
                .andExpect(expected);
    }

    /** Asserts what {@code GET /me} reports as the pending cancellation notice; {@code null} means none. */
    private void assertCancelledNotice(User user, String expected) throws Exception {
        Matcher<Object> matcher = expected == null ? nullValue() : equalTo((Object) expected);
        mvc.perform(get("/api/users/me")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelled_terms_version").value(matcher));
    }

    @Test
    void scenario_8_the_seed_version_is_live_and_assigns_no_acceptance() {
        // V115 seeded "v1"; V118 later normalized it to the vX.Y.Z format ("v1.0.0").
        Optional<TermsVersion> seed = termsRepo.findByVersionCodeAndDeletedAtIsNull("v1.0.0");
        assertThat(seed).isPresent();
        assertThat(seed.get().getDeletedAt()).isNull();
    }

    @Test
    void the_seed_version_ships_the_final_text_for_every_role_in_es_en_and_pt() throws Exception {
        // V130 loads the final v1.0.0 text; pt is stored even though the frontend does not offer it yet.
        String[][] expected = {
                {"es", "Versión 1.0.0", "Términos y Condiciones de Uso"},
                {"en", "Version 1.0.0", "Terms and Conditions of Use"},
                {"pt", "Versão 1.0.0", "Termos e Condições de Uso"}};
        for (String[] locale : expected) {
            mvc.perform(get("/api/users/public/legal/terms/v1.0.0").param("locale", locale[0]))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.change_summary").value(containsString(locale[1])))
                    .andExpect(jsonPath("$.sections.STUDENT").value(containsString(locale[2])))
                    .andExpect(jsonPath("$.sections.PROFESSOR").value(containsString(locale[2])))
                    .andExpect(jsonPath("$.sections.GESTOR").value(containsString(locale[2])))
                    .andExpect(jsonPath("$.sections.ADMIN").value(containsString(locale[2])));
        }
    }

    @Test
    void scenario_9_a_voluntary_revoke_ends_the_session_and_loops_on_next_login() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v9"), null);
        User user = activeUser(email("s9"), active.getVersionCode());

        mvc.perform(post("/api/users/me/terms/revoke")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isNoContent());

        User reloaded = users.findByIdAndDeletedAtIsNull(user.getId()).orElseThrow();
        assertThat(reloaded.getAcceptedTermsVersion()).isNull();
        assertThat(acceptances.findByUserIdAndDeletedAtIsNullOrderByOccurredAtDesc(
                        user.getId(), PageRequest.of(0, 5)).getContent())
                .anyMatch(a -> a.getEventType() == TermsAcceptanceEventType.REVOKED
                        && a.getVersionCode().equals(active.getVersionCode()));

        mvc.perform(get("/api/users/me/access-history")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(endsWith("terms-pending")));
    }

    @Test
    void revoking_with_a_pending_pre_acceptance_is_not_undone_by_a_later_promotion() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v9rv-act"), null);
        User user = activeUser(email("s9rv"), active.getVersionCode());
        UUID upcomingId = termsVersions.createDraft(uniqueCode("v9rv-up"), sectionsFor("v9rv"), summaryFor("v9rv"));
        TermsVersion upcoming = termsVersions.requireLive(upcomingId);
        Instant upcomingEffectiveFrom = Instant.now().plusMillis(100);
        termsVersions.schedule(upcomingId, upcomingEffectiveFrom, null);
        mvc.perform(post("/api/users/me/terms/accept")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json")
                        .content("{\"terms_version\":\"" + upcoming.getVersionCode() + "\"}"))
                .andExpect(status().isNoContent());

        mvc.perform(post("/api/users/me/terms/revoke")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isNoContent());
        assertThat(users.findByIdAndDeletedAtIsNull(user.getId())).hasValueSatisfying(u -> {
            assertThat(u.getAcceptedTermsVersion()).isNull();
            assertThat(u.getPreAcceptedTermsVersion()).isNull();
        });

        // Once the upcoming version activates, the revoked pre-acceptance must
        // NOT be promoted back into acceptedTermsVersion - the gate must still
        // see this account as never having accepted it.
        new TermsVersionActivationJob(termsRepo, users, acceptances, termsEvents, auditRecorder, txManager,
                Clock.fixed(upcomingEffectiveFrom.plusMillis(10), ZoneOffset.UTC)).run();

        assertThat(users.findByIdAndDeletedAtIsNull(user.getId())).hasValueSatisfying(u ->
                assertThat(u.getAcceptedTermsVersion()).isNull());
        mvc.perform(get("/api/users/me/access-history")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(endsWith("terms-pending")));
    }

    @Test
    void revoking_with_only_a_pre_acceptance_and_no_real_acceptance_succeeds() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v9rv2-act"), null);
        User user = activeUser(email("s9rv2"), null);
        UUID upcomingId = termsVersions.createDraft(uniqueCode("v9rv2-up"), sectionsFor("v9rv2"), summaryFor("v9rv2"));
        TermsVersion upcoming = termsVersions.requireLive(upcomingId);
        termsVersions.schedule(upcomingId, Instant.now().plus(Duration.ofDays(5)), null);
        mvc.perform(post("/api/users/me/terms/accept")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json")
                        .content("{\"terms_version\":\"" + upcoming.getVersionCode() + "\"}"))
                .andExpect(status().isNoContent());
        assertThat(users.findByIdAndDeletedAtIsNull(user.getId())).hasValueSatisfying(u ->
                assertThat(u.getAcceptedTermsVersion()).isNull());

        mvc.perform(post("/api/users/me/terms/revoke")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isNoContent());

        assertThat(users.findByIdAndDeletedAtIsNull(user.getId())).hasValueSatisfying(u ->
                assertThat(u.getPreAcceptedTermsVersion()).isNull());
        assertThat(active.getVersionCode()).isNotBlank();
        termsVersions.cancelSchedule(upcomingId);
    }

    @Test
    void accept_and_dismiss_notice_404_on_a_draft_code_instead_of_leaking_its_existence() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v3-drf"), null);
        User user = activeUser(email("s3drf"), active.getVersionCode());
        UUID draftId = termsVersions.createDraft(uniqueCode("v3-draft"), sectionsFor("v3d"), summaryFor("v3d"));
        TermsVersion draft = termsVersions.requireLive(draftId);

        mvc.perform(post("/api/users/me/terms/accept")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json")
                        .content("{\"terms_version\":\"" + draft.getVersionCode() + "\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value(endsWith("terms-version-not-found")));

        String body = mapper.writeValueAsString(Map.of("version_code", draft.getVersionCode()));
        mvc.perform(post("/api/users/me/terms/dismiss-notice")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json").content(body))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value(endsWith("terms-version-not-found")));
    }

    @Test
    void accept_and_dismiss_notice_404_on_a_retired_code_too() throws Exception {
        TermsVersion retired = publishNow(uniqueCode("v3-ret-old"), null);
        TermsVersion active = publishNow(uniqueCode("v3-ret-new"), null);
        User user = activeUser(email("s3ret"), active.getVersionCode());

        mvc.perform(post("/api/users/me/terms/accept")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json")
                        .content("{\"terms_version\":\"" + retired.getVersionCode() + "\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value(endsWith("terms-version-not-found")));

        String body = mapper.writeValueAsString(Map.of("version_code", retired.getVersionCode()));
        mvc.perform(post("/api/users/me/terms/dismiss-notice")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json").content(body))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value(endsWith("terms-version-not-found")));
    }

    @Test
    void the_public_specific_version_endpoint_404s_on_a_draft_but_still_serves_a_retired_one() throws Exception {
        TermsVersion retired = publishNow(uniqueCode("v-read-ret"), null);
        publishNow(uniqueCode("v-read-new"), null);
        UUID draftId = termsVersions.createDraft(uniqueCode("v-read-draft"), sectionsFor("vrd"), summaryFor("vrd"));
        TermsVersion draft = termsVersions.requireLive(draftId);

        mvc.perform(get("/api/users/public/legal/terms/" + draft.getVersionCode()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value(endsWith("terms-version-not-found")));

        mvc.perform(get("/api/users/public/legal/terms/" + retired.getVersionCode()).param("locale", "es"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.change_summary").value(containsString("Resumen de")));
    }

    @Test
    void scenario_10_the_profile_sees_the_live_and_upcoming_version() throws Exception {
        publishNow(uniqueCode("v10-active"), null);
        UUID upcomingId = termsVersions.createDraft(uniqueCode("v10-upcoming"), sectionsFor("v10"), summaryFor("v10"));
        TermsVersion upcoming = termsVersions.requireLive(upcomingId);
        termsVersions.schedule(upcomingId, Instant.now().plus(Duration.ofDays(1)), null);

        mvc.perform(get("/api/users/public/legal/terms").param("locale", "es"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.upcoming.version_code").value(upcoming.getVersionCode()));

        termsVersions.cancelSchedule(upcomingId);
    }

    @Test
    void scenario_11_retired_versions_stay_in_the_public_history_forever() throws Exception {
        TermsVersion retired = publishNow(uniqueCode("v11-first"), null);
        publishNow(uniqueCode("v11-second"), null);

        mvc.perform(get("/api/users/public/legal/terms/history").param("locale", "es").param("size", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[?(@.version_code=='" + retired.getVersionCode() + "')]").exists());

        assertThat(termsRepo.findByVersionCodeAndDeletedAtIsNull(retired.getVersionCode()))
                .hasValueSatisfying(v -> assertThat(v.getStatus()).isEqualTo(TermsVersionStatus.RETIRED));
    }

    @Test
    void scenario_12_my_history_lists_accept_and_revoke_events_in_order() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v12"), null);
        User user = activeUser(email("s12"), null);

        mvc.perform(post("/api/users/me/terms/accept")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json")
                        .content("{\"terms_version\":\"" + active.getVersionCode() + "\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(post("/api/users/me/terms/revoke")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isNoContent());

        mvc.perform(get("/api/users/me/terms/history")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].event_type").value("REVOKED"))
                .andExpect(jsonPath("$.content[1].event_type").value("ACCEPTED"));
    }

    @Test
    void admin_can_create_edit_schedule_cancel_and_delete_a_draft() throws Exception {
        User admin = staffUser(email("admin"), Role.ADMIN);
        String adminId = admin.getId().toString();
        String code = uniqueCode("v-admin");
        // The create endpoint now enforces the vX.Y.Z shape (DEC-T18); uniqueCode's
        // own "<prefix>-<uuid>" shape is only valid as free-text content below.
        java.util.concurrent.ThreadLocalRandom random = java.util.concurrent.ThreadLocalRandom.current();
        String versionCode = "v0." + random.nextInt(10) + "." + random.nextInt(100);
        String createBody = mapper.writeValueAsString(Map.of(
                "version_code", versionCode,
                "sections", sectionsFor(code),
                "change_summary", summaryFor(code)));

        String createResponse = mvc.perform(post("/api/users/admin/legal/terms-versions")
                        .header("X-Principal-Type", "user").header("X-User-Id", adminId)
                        .header("X-User-Roles", "ADMIN")
                        .contentType("application/json").content(createBody))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String id = mapper.readTree(createResponse).get("id").asText();

        String editBody = mapper.writeValueAsString(Map.of(
                "sections", sectionsFor(code + "-edited"),
                "change_summary", summaryFor(code + "-edited")));
        mvc.perform(patch("/api/users/admin/legal/terms-versions/" + id)
                        .header("X-Principal-Type", "user").header("X-User-Id", adminId)
                        .header("X-User-Roles", "ADMIN")
                        .contentType("application/json").content(editBody))
                .andExpect(status().isNoContent());

        String scheduleBody = mapper.writeValueAsString(Map.of(
                "effective_from", Instant.now().plus(Duration.ofDays(1)).toString()));
        mvc.perform(post("/api/users/admin/legal/terms-versions/" + id + "/schedule")
                        .header("X-Principal-Type", "user").header("X-User-Id", adminId)
                        .header("X-User-Roles", "ADMIN")
                        .contentType("application/json").content(scheduleBody))
                .andExpect(status().isOk());

        mvc.perform(delete("/api/users/admin/legal/terms-versions/" + id)
                        .header("X-Principal-Type", "user").header("X-User-Id", adminId)
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isConflict());

        mvc.perform(post("/api/users/admin/legal/terms-versions/" + id + "/cancel")
                        .header("X-Principal-Type", "user").header("X-User-Id", adminId)
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isOk());

        mvc.perform(delete("/api/users/admin/legal/terms-versions/" + id)
                        .header("X-Principal-Type", "user").header("X-User-Id", adminId)
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isNoContent());
    }

    /**
     * A cancelled launch gives its draft's code back; these scenarios relaunch "under the same code"
     * with free-text codes, so the code is put back on the draft the way typing it again would.
     */
    private void giveCodeBack(UUID id, String code) {
        TermsVersion draft = termsRepo.findById(id).orElseThrow();
        draft.assignVersionCode(code);
        termsRepo.save(draft);
    }

    /** The highest vX.Y.Z among the versions that went out, as the schedule rule reads it. */
    private SemanticVersion highestPublished() {
        return termsRepo.findByStatusInAndDeletedAtIsNull(EnumSet.of(
                        TermsVersionStatus.ACTIVE, TermsVersionStatus.SCHEDULED, TermsVersionStatus.RETIRED))
                .stream()
                .map(v -> SemanticVersion.parse(v.getVersionCode()))
                .flatMap(Optional::stream)
                .max(Comparator.naturalOrder())
                .orElse(new SemanticVersion(0, 0, 0));
    }

    private static final AtomicInteger NEXT_MINOR = new AtomicInteger();

    private String nextMajorCode(int ahead) {
        // The minor is unique per call: a cancelled draft keeps its code, so a repeated one is "in use".
        return "v" + (highestPublished().major() + ahead) + "." + NEXT_MINOR.incrementAndGet() + ".0";
    }

    private UUID draftWithoutCode(String adminId) throws Exception {
        String body = mapper.writeValueAsString(Map.of(
                "sections", sectionsFor("no-code"),
                "change_summary", summaryFor("no-code")));
        String response = mvc.perform(post("/api/users/admin/legal/terms-versions")
                        .header("X-Principal-Type", "user").header("X-User-Id", adminId)
                        .header("X-User-Roles", "ADMIN")
                        .contentType("application/json").content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(mapper.readTree(response).get("id").asText());
    }

    private org.springframework.test.web.servlet.ResultActions scheduleWith(
            String adminId, UUID id, Map<String, Object> body) throws Exception {
        return mvc.perform(post("/api/users/admin/legal/terms-versions/" + id + "/schedule")
                .header("X-Principal-Type", "user").header("X-User-Id", adminId)
                .header("X-User-Roles", "ADMIN")
                .contentType("application/json").content(mapper.writeValueAsString(body)));
    }

    private static String tomorrow() {
        return Instant.now().plus(Duration.ofDays(1)).toString();
    }

    @Test
    void a_draft_can_be_created_without_a_version_code() throws Exception {
        User admin = staffUser(email("admin-nocode"), Role.ADMIN);

        UUID id = draftWithoutCode(admin.getId().toString());

        assertThat(termsRepo.findById(id).orElseThrow().getVersionCode()).isNull();
    }

    @Test
    void scheduling_gives_the_draft_the_code_the_admin_chose() throws Exception {
        User admin = staffUser(email("admin-gives-code"), Role.ADMIN);
        publishNow(uniqueCode("v-gives-act"), null);
        UUID id = draftWithoutCode(admin.getId().toString());
        String code = nextMajorCode(1);

        scheduleWith(admin.getId().toString(), id, Map.of("effective_from", tomorrow(), "version_code", code))
                .andExpect(status().isOk());

        TermsVersion scheduled = termsRepo.findById(id).orElseThrow();
        assertThat(scheduled.getVersionCode()).isEqualTo(code);
        assertThat(scheduled.getStatus()).isEqualTo(TermsVersionStatus.SCHEDULED);
        // Cancelling sends it back to a draft with no code: it only holds one while it is scheduled.
        termsVersions.cancelSchedule(id);
        TermsVersion cancelled = termsRepo.findById(id).orElseThrow();
        assertThat(cancelled.getStatus()).isEqualTo(TermsVersionStatus.DRAFT);
        assertThat(cancelled.getVersionCode()).isNull();
    }

    @Test
    void a_code_given_back_by_a_cancelled_launch_can_go_to_any_other_draft() throws Exception {
        User admin = staffUser(email("admin-code-back"), Role.ADMIN);
        publishNow(uniqueCode("v-back-active"), null);
        String adminId = admin.getId().toString();
        String code = nextMajorCode(1);
        UUID first = draftWithoutCode(adminId);
        scheduleWith(adminId, first, Map.of("effective_from", tomorrow(), "version_code", code))
                .andExpect(status().isOk());
        termsVersions.cancelSchedule(first);
        UUID second = draftWithoutCode(adminId);

        scheduleWith(adminId, second, Map.of("effective_from", tomorrow(), "version_code", code))
                .andExpect(status().isOk());

        assertThat(termsRepo.findById(second).orElseThrow().getVersionCode()).isEqualTo(code);
        assertThat(termsRepo.findById(first).orElseThrow().getVersionCode()).isNull();
        termsVersions.cancelSchedule(second);
    }

    @Test
    void scheduling_a_draft_that_has_no_code_without_giving_one_is_rejected() throws Exception {
        User admin = staffUser(email("admin-needs-code"), Role.ADMIN);
        UUID id = draftWithoutCode(admin.getId().toString());

        scheduleWith(admin.getId().toString(), id, Map.of("effective_from", tomorrow()))
                .andExpect(status().isBadRequest());

        assertThat(termsRepo.findById(id).orElseThrow().getStatus()).isEqualTo(TermsVersionStatus.DRAFT);
    }

    @Test
    void scheduling_rejects_a_code_lower_than_what_went_out() throws Exception {
        User admin = staffUser(email("admin-regressive"), Role.ADMIN);
        publishNow(uniqueCode("v-regr-active"), null);
        UUID id = draftWithoutCode(admin.getId().toString());
        // Lower than anything that went out (and not a code anyone uses).
        String belowEverything = "v0.0.1";

        scheduleWith(admin.getId().toString(), id, Map.of("effective_from", tomorrow(), "version_code", belowEverything))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value(org.hamcrest.Matchers.endsWith("terms-version-code-regressive")));
    }

    @Test
    void scheduling_rejects_a_code_that_skips_a_major_version() throws Exception {
        User admin = staffUser(email("admin-skip"), Role.ADMIN);
        publishNow(uniqueCode("v-skip-active"), null);
        UUID id = draftWithoutCode(admin.getId().toString());

        scheduleWith(admin.getId().toString(), id,
                Map.of("effective_from", tomorrow(), "version_code", nextMajorCode(2)))
                .andExpect(status().isBadRequest());

        assertThat(termsRepo.findById(id).orElseThrow().getStatus()).isEqualTo(TermsVersionStatus.DRAFT);
    }

    @Test
    void scheduling_rejects_a_code_another_version_already_uses() throws Exception {
        User admin = staffUser(email("admin-dup"), Role.ADMIN);
        publishNow(uniqueCode("v-dup-active"), null);
        String taken = nextMajorCode(1);
        String adminId = admin.getId().toString();
        // A draft created with a code of its own (the API still allows it) holds that code.
        termsVersions.createDraft(taken, sectionsFor("dup-holder"), summaryFor("dup-holder"));
        UUID second = draftWithoutCode(adminId);

        scheduleWith(adminId, second, Map.of("effective_from", tomorrow(), "version_code", taken))
                .andExpect(status().isBadRequest());
    }

    @Test
    void scheduling_rejects_a_code_with_a_two_digit_minor_or_a_three_digit_patch() throws Exception {
        User admin = staffUser(email("admin-wide-code"), Role.ADMIN);
        UUID id = draftWithoutCode(admin.getId().toString());

        for (String tooWide : new String[] {"v1.10.0", "v10.0.0", "v1.0.100"}) {
            scheduleWith(admin.getId().toString(), id,
                    Map.of("effective_from", tomorrow(), "version_code", tooWide))
                    .andExpect(status().isBadRequest());
        }
        assertThat(termsRepo.findById(id).orElseThrow().getStatus()).isEqualTo(TermsVersionStatus.DRAFT);
    }

    @Test
    void scheduling_accepts_a_two_digit_patch() throws Exception {
        User admin = staffUser(email("admin-two-digit-patch"), Role.ADMIN);
        publishNow(uniqueCode("v-2dp-active"), null);
        UUID id = draftWithoutCode(admin.getId().toString());
        // Same major as what is out, so the major-skip rule does not apply; the patch has two digits.
        SemanticVersion top = highestPublished();
        String code = "v" + top.major() + "." + (top.minor() + 1) + ".42";

        scheduleWith(admin.getId().toString(), id, Map.of("effective_from", tomorrow(), "version_code", code))
                .andExpect(status().isOk());

        assertThat(termsRepo.findById(id).orElseThrow().getVersionCode()).isEqualTo(code);
        // Leaves nothing scheduled for the tests that come after.
        termsVersions.cancelSchedule(id);
    }

    private org.springframework.test.web.servlet.ResultActions editContent(String adminId, UUID id, String label)
            throws Exception {
        return mvc.perform(patch("/api/users/admin/legal/terms-versions/" + id)
                .header("X-Principal-Type", "user").header("X-User-Id", adminId)
                .header("X-User-Roles", "ADMIN")
                .contentType("application/json").content(mapper.writeValueAsString(Map.of(
                        "sections", sectionsFor(label),
                        "change_summary", summaryFor(label)))));
    }

    @Test
    void editing_a_draft_moves_its_last_edit_only_when_something_changed() throws Exception {
        User admin = staffUser(email("admin-edit-stamp"), Role.ADMIN);
        String adminId = admin.getId().toString();
        UUID id = draftWithoutCode(adminId);
        Instant created = termsRepo.findById(id).orElseThrow().getUpdatedAt();
        // The timestamps are stored to the second at worst: let one pass so a change shows.
        Thread.sleep(1100);

        editContent(adminId, id, "no-code").andExpect(status().isNoContent());
        assertThat(termsRepo.findById(id).orElseThrow().getUpdatedAt()).isEqualTo(created);

        editContent(adminId, id, "no-code-edited").andExpect(status().isNoContent());
        assertThat(termsRepo.findById(id).orElseThrow().getUpdatedAt()).isAfter(created);
    }

    @Test
    void the_admin_list_tells_when_a_version_was_created_and_last_changed() throws Exception {
        User admin = staffUser(email("admin-list-stamps"), Role.ADMIN);
        UUID id = draftWithoutCode(admin.getId().toString());

        mvc.perform(get("/api/users/admin/legal/terms-versions")
                        .header("X-Principal-Type", "user").header("X-User-Id", admin.getId().toString())
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '" + id + "')].created_at").isNotEmpty())
                .andExpect(jsonPath("$[?(@.id == '" + id + "')].updated_at").isNotEmpty());
    }

    private org.springframework.test.web.servlet.ResultActions auditAs(User admin, String query)
            throws Exception {
        return mvc.perform(get("/api/users/admin/legal/terms-audit" + query)
                .header("X-Principal-Type", "user").header("X-User-Id", admin.getId().toString())
                .header("X-User-Roles", "ADMIN"));
    }

    @Test
    void the_audit_records_what_an_admin_does_with_a_draft_and_who_did_it() throws Exception {
        User admin = staffUser(email("admin-audit"), Role.ADMIN);
        String adminId = admin.getId().toString();
        publishNow(uniqueCode("v-aud-act"), null);
        UUID id = draftWithoutCode(adminId);
        // Saving what is already there is not an edit, so it leaves nothing behind.
        editContent(adminId, id, "no-code").andExpect(status().isNoContent());
        editContent(adminId, id, "no-code-edited").andExpect(status().isNoContent());
        String code = nextMajorCode(1);
        scheduleWith(adminId, id, Map.of("effective_from", tomorrow(), "version_code", code))
                .andExpect(status().isOk());
        mvc.perform(post("/api/users/admin/legal/terms-versions/" + id + "/cancel")
                        .header("X-Principal-Type", "user").header("X-User-Id", adminId)
                        .header("X-User-Roles", "ADMIN"))
                .andExpect(status().isOk());

        auditAs(admin, "?user=" + admin.getEmail())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total_elements").value(4))
                .andExpect(jsonPath("$.content[*].action").value(org.hamcrest.Matchers.contains(
                        "VERSION_SCHEDULE_CANCELLED", "VERSION_SCHEDULED", "VERSION_DRAFT_EDITED",
                        "VERSION_DRAFT_CREATED")))
                .andExpect(jsonPath("$.content[0].actor_type").value("ADMIN"))
                .andExpect(jsonPath("$.content[0].actor.email").value(admin.getEmail()))
                // The cancellation names the launch it cancelled, though the draft gave its code back.
                .andExpect(jsonPath("$.content[0].version_code").value(code))
                .andExpect(jsonPath("$.content[1].version_code").value(code))
                .andExpect(jsonPath("$.content[3].version_code").doesNotExist());
    }

    @Test
    void an_early_acceptance_voided_by_a_cancelled_launch_is_told_in_both_histories() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v-void-act"), null);
        User user = activeUser(email("svoid"), active.getVersionCode());
        User admin = staffUser(email("admin-void"), Role.ADMIN);
        UUID upcomingId = termsVersions.createDraft(uniqueCode("vvoid-up"), sectionsFor("vvoid"), summaryFor("vvoid"));
        String upcomingCode = termsVersions.requireLive(upcomingId).getVersionCode();
        termsVersions.schedule(upcomingId, Instant.now().plus(Duration.ofDays(5)), null);
        mvc.perform(post("/api/users/me/terms/accept")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT")
                        .contentType("application/json")
                        .content("{\"terms_version\":\"" + upcomingCode + "\"}"))
                .andExpect(status().isNoContent());

        termsVersions.cancelSchedule(upcomingId);

        // Their own history says the early acceptance stopped counting, so a later acceptance of the
        // same version does not read as accepting it twice.
        mvc.perform(get("/api/users/me/terms/history")
                        .header("X-Principal-Type", "user").header("X-User-Id", user.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].event_type")
                        .value(org.hamcrest.Matchers.contains("CANCELLED", "ACCEPTED")))
                .andExpect(jsonPath("$.content[0].version_code").value(upcomingCode));
        auditAs(admin, "?user=" + user.getEmail())
                .andExpect(jsonPath("$.content[*].action").value(org.hamcrest.Matchers.contains(
                        "EARLY_ACCEPTANCE_VOIDED", "ACCEPTED_EARLY")))
                .andExpect(jsonPath("$.content[0].actor_type").value("SYSTEM"))
                .andExpect(jsonPath("$.content[0].user.email").value(user.getEmail()));
    }

    @Test
    void a_person_who_declines_the_terms_at_the_gate_is_in_the_audit() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v-rej-act"), null);
        User gated = activeUser(email("srej"), null);
        User admin = staffUser(email("admin-rej"), Role.ADMIN);

        mvc.perform(post("/api/users/me/terms/reject")
                        .header("X-Principal-Type", "user").header("X-User-Id", gated.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isNoContent());

        auditAs(admin, "?action=REJECTED&user=" + gated.getEmail())
                .andExpect(jsonPath("$.total_elements").value(1))
                .andExpect(jsonPath("$.content[0].action").value("REJECTED"))
                .andExpect(jsonPath("$.content[0].actor_type").value("USER"))
                .andExpect(jsonPath("$.content[0].version_code").value(active.getVersionCode()));
    }

    @Test
    void the_audit_can_be_filtered_by_the_role_of_the_people_it_concerns() throws Exception {
        publishNow(uniqueCode("v-role-act"), null);
        User student = activeUser(email("srole"), null);
        User admin = staffUser(email("admin-role"), Role.ADMIN);
        mvc.perform(post("/api/users/me/terms/reject")
                        .header("X-Principal-Type", "user").header("X-User-Id", student.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isNoContent());
        draftWithoutCode(admin.getId().toString());

        auditAs(admin, "?role=STUDENT&user=" + student.getEmail())
                .andExpect(jsonPath("$.total_elements").value(1))
                .andExpect(jsonPath("$.content[0].action").value("REJECTED"));
        auditAs(admin, "?role=ADMIN&user=" + student.getEmail())
                .andExpect(jsonPath("$.total_elements").value(0));
        auditAs(admin, "?role=ADMIN&user=" + admin.getEmail())
                .andExpect(jsonPath("$.content[0].action").value("VERSION_DRAFT_CREATED"));
        auditAs(admin, "?role=GESTOR,STUDENT&user=" + student.getEmail())
                .andExpect(jsonPath("$.total_elements").value(1));
        auditAs(admin, "?role=NOT_A_ROLE").andExpect(status().isBadRequest());
    }

    @Test
    void the_audit_can_be_filtered_and_is_read_only_and_only_for_admins() throws Exception {
        User admin = staffUser(email("admin-filter"), Role.ADMIN);
        User student = activeUser(email("sfilter"), null);
        publishNow(uniqueCode("v-flt-act"), null);
        UUID id = draftWithoutCode(admin.getId().toString());
        String code = nextMajorCode(1);
        scheduleWith(admin.getId().toString(), id, Map.of("effective_from", tomorrow(), "version_code", code))
                .andExpect(status().isOk());

        auditAs(admin, "?version=" + code)
                .andExpect(jsonPath("$.total_elements").value(1))
                .andExpect(jsonPath("$.content[0].action").value("VERSION_SCHEDULED"));
        auditAs(admin, "?action=VERSION_SCHEDULED,VERSION_DRAFT_CREATED&user=" + admin.getEmail())
                .andExpect(jsonPath("$.total_elements").value(2));
        auditAs(admin, "?from=2999-01-01T00:00:00Z")
                .andExpect(jsonPath("$.total_elements").value(0))
                .andExpect(jsonPath("$.content").isEmpty());
        auditAs(admin, "?user=" + "nobody-" + UUID.randomUUID())
                .andExpect(jsonPath("$.total_elements").value(0));
        auditAs(admin, "?size=51").andExpect(status().isBadRequest());
        auditAs(admin, "?action=NOT_AN_ACTION").andExpect(status().isBadRequest());
        auditAs(admin, "?sort=occurredAt").andExpect(status().isBadRequest());

        mvc.perform(get("/api/users/admin/legal/terms-audit")
                        .header("X-Principal-Type", "user").header("X-User-Id", student.getId().toString())
                        .header("X-User-Roles", "STUDENT"))
                .andExpect(status().isForbidden());
        // Read-only: no verb other than GET exists on the log.
        for (var request : List.of(
                post("/api/users/admin/legal/terms-audit"), put("/api/users/admin/legal/terms-audit"),
                patch("/api/users/admin/legal/terms-audit"), delete("/api/users/admin/legal/terms-audit"),
                delete("/api/users/admin/legal/terms-audit/" + UUID.randomUUID()))) {
            mvc.perform(request
                            .header("X-Principal-Type", "user").header("X-User-Id", admin.getId().toString())
                            .header("X-User-Roles", "ADMIN"))
                    .andExpect(status().is4xxClientError());
        }
    }

    @Test
    void scheduling_rejects_a_malformed_code() throws Exception {
        User admin = staffUser(email("admin-malformed"), Role.ADMIN);
        UUID id = draftWithoutCode(admin.getId().toString());

        scheduleWith(admin.getId().toString(), id,
                Map.of("effective_from", tomorrow(), "version_code", "1.0"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void creating_a_draft_rejects_a_version_code_that_is_not_v_x_y_z() throws Exception {
        User admin = staffUser(email("admin-badcode"), Role.ADMIN);
        String createBody = mapper.writeValueAsString(Map.of(
                "version_code", "not-a-semver",
                "sections", sectionsFor("badcode"),
                "change_summary", summaryFor("badcode")));

        mvc.perform(post("/api/users/admin/legal/terms-versions")
                        .header("X-Principal-Type", "user").header("X-User-Id", admin.getId().toString())
                        .header("X-User-Roles", "ADMIN")
                        .contentType("application/json").content(createBody))
                .andExpect(status().isBadRequest());
    }

    @Test
    void a_gestor_has_no_access_to_the_admin_slice() throws Exception {
        User gestor = staffUser(email("gestor"), Role.GESTOR);
        mvc.perform(get("/api/users/admin/legal/terms-versions")
                        .header("X-Principal-Type", "user").header("X-User-Id", gestor.getId().toString())
                        .header("X-User-Roles", "GESTOR"))
                .andExpect(status().isForbidden());
    }

    @Test
    void locale_without_content_falls_back_to_the_configured_fallback_locale() throws Exception {
        TermsVersion active = publishNow(uniqueCode("v-fallback"), null);

        mvc.perform(get("/api/users/public/legal/terms").param("locale", "en"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.change_summary").value(containsString("Resumen de")))
                .andExpect(jsonPath("$.sections.STUDENT").value(containsString("Texto")));
        assertThat(active.getVersionCode()).isNotBlank();
    }
}
