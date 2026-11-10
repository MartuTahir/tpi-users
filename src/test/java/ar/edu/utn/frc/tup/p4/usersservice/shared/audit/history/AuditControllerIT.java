package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LegalSettings;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.GitProviderLink;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.GitProviderLinkRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.StaffInvitationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.WhitelistRequestRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.LegalSettingsService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * GET /api/users/admin/audit: only an ADMIN reads the log, the filters narrow
 * it, and every snapshot key travels in snake_case. RANDOM_PORT and a real
 * socket because {@code @PreAuthorize} needs the whole filter chain.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuditControllerIT extends AbstractIntegrationTest {

    private static final UUID ORGANIZATION_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static final String AUDIT_PATH = "/api/users/admin/audit";

    /** The columns an entry of a user shows, current or archived. */
    private static final String[] USER_KEYS = {
            "first_names", "last_names", "organization_id", "legajo", "email", "secondary_email",
            "secondary_email_verified", "google_email", "role", "account_status",
            "email_verified", "must_change_password", "password_changed_at",
            "github_username", "deleted_at"};

    @LocalServerPort int port;
    @Autowired FactoryPackSeeder packSeeder;
    @Autowired InitialPackAssignment initialPacks;
    @Autowired UserRepository users;
    @Autowired EmailWhitelistRepository whitelist;
    @Autowired WhitelistRequestRepository whitelistRequests;
    @Autowired GitProviderLinkRepository gitLinks;
    @Autowired StaffInvitationRepository staffInvitations;
    @Autowired LegalSettingsService legalSettings;
    @Autowired TransactionTemplate transactions;
    @Autowired ObjectMapper json;
    @Autowired AuditQueryService auditQuery;
    @Autowired JdbcTemplate jdbc;

    private UUID admin;
    private UUID professor;
    private UUID target;
    private UUID platformAdmin;

    @BeforeEach
    void seed() {
        admin = persistActive(Role.ADMIN);
        professor = persistActive(Role.PROFESSOR);
        target = persistActive(Role.STUDENT);
        platformAdmin = persistPlatformActive(Role.ADMIN);
        // Two updates of the same user leave two snapshots in users_audit.
        changeRole(target, Role.PROFESSOR);
        changeRole(target, Role.STUDENT);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void an_admin_lists_the_history_of_a_user() throws Exception {
        HttpResponse<String> response = get("?entityId=" + target, admin, "ADMIN");

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        // Two states archived before the two updates, plus the state the row has now.
        assertThat(body.get("total").asLong()).isEqualTo(3);
        assertThat(body.get("items")).hasSize(3);
        JsonNode current = body.get("items").get(0);
        JsonNode newest = body.get("items").get(1);
        JsonNode oldest = body.get("items").get(2);
        assertThat(current.get("entity_type").asText()).isEqualTo("USER");
        assertThat(current.get("entity_id").asText()).isEqualTo(target.toString());
        // The newest entry is the row as it is now: STUDENT again, not in history yet.
        assertThat(current.get("current").asBoolean()).isTrue();
        assertThat(current.hasNonNull("version")).isFalse();
        assertThat(current.get("snapshot").get("role").asText()).isEqualTo("STUDENT");
        // Every other entry is the state BEFORE an update: STUDENT before the first
        // change, PROFESSOR before the second.
        assertThat(newest.get("current").asBoolean()).isFalse();
        assertThat(newest.get("snapshot").get("role").asText()).isEqualTo("PROFESSOR");
        // Multi-word snapshot keys travel in snake_case like every other body field.
        assertThat(newest.get("snapshot").get("first_names").asText()).isEqualTo("Audit");
        // Every key of the snapshot is pinned, not just one: the map is built at
        // read time from string literals that no compile-time guard can see. The
        // current state and the archived ones show the same columns.
        assertThat(keys(newest.get("snapshot"))).containsExactlyInAnyOrder(USER_KEYS);
        assertThat(keys(current.get("snapshot"))).containsExactlyInAnyOrder(USER_KEYS);
        assertThat(keys(newest.get("snapshot"))).doesNotContain(
                "firstNames", "lastNames", "accountStatus", "emailVerified",
                "githubUsername", "deletedAt", "secondaryEmail", "googleEmail",
                "mustChangePassword", "passwordChangedAt");
        assertThat(newest.get("snapshot").get("account_status").asText()).isEqualTo("ACTIVE");
        assertThat(newest.get("snapshot").get("email_verified").asBoolean()).isFalse();
        assertThat(newest.get("snapshot").get("secondary_email").isNull()).isTrue();
        assertThat(newest.get("snapshot").get("secondary_email_verified").asBoolean()).isFalse();
        assertThat(newest.get("snapshot").get("google_email").isNull()).isTrue();
        assertThat(newest.get("snapshot").get("github_username").isNull()).isTrue();
        assertThat(newest.get("snapshot").get("deleted_at").isNull()).isTrue();
        assertThat(oldest.get("snapshot").get("role").asText()).isEqualTo("STUDENT");
        // What each state changed with respect to the one before it; the first
        // state of a row has nothing before it.
        assertThat(strings(current.get("changed_fields"))).containsExactly("role");
        assertThat(strings(newest.get("changed_fields"))).containsExactly("role");
        assertThat(oldest.hasNonNull("changed_fields")).isFalse();
        assertThat(Instant.parse(current.get("changed_at").asText()))
                .isAfterOrEqualTo(Instant.parse(newest.get("changed_at").asText()));
        assertThat(Instant.parse(newest.get("changed_at").asText()))
                .isAfterOrEqualTo(Instant.parse(oldest.get("changed_at").asText()));
    }

    @Test
    void snake_case_entity_id_filters_legacy_alias_remains_and_snake_case_wins() throws Exception {
        JsonNode snakeCase = json.readTree(get("?entity_id=" + target, admin, "ADMIN").body());
        JsonNode legacy = json.readTree(get("?entityId=" + target, admin, "ADMIN").body());
        JsonNode both = json.readTree(get("?entity_id=" + target + "&entityId="
                + UUID.randomUUID(), admin, "ADMIN").body());
        JsonNode unfiltered = json.readTree(get("", admin, "ADMIN").body());

        assertThat(snakeCase.get("total").asLong()).isEqualTo(3);
        assertThat(legacy.get("total").asLong()).isEqualTo(3);
        assertThat(both.get("total").asLong()).isEqualTo(3);
        assertThat(unfiltered.get("total").asLong()).isGreaterThan(3);
    }

    @Test
    void a_non_admin_gets_403() throws Exception {
        HttpResponse<String> response = get("", professor, "PROFESSOR");

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.body()).contains("access-denied");
    }

    @Test
    void the_entity_filter_excludes_other_kinds_of_entity() throws Exception {
        JsonNode body = json.readTree(
                get("?entityId=" + target + "&entity=SERVICE_CLIENT", admin, "ADMIN").body());

        assertThat(body.get("total").asLong()).isZero();
        assertThat(body.get("items")).isEmpty();
    }

    @Test
    void a_repeated_entity_parameter_keeps_entries_of_any_listed_kind() throws Exception {
        UUID platformTarget = persistPlatformActive(Role.STUDENT);
        changeRole(platformTarget, Role.PROFESSOR);
        changeRole(platformTarget, Role.STUDENT);
        UUID client = insertServiceClientHistory();

        JsonNode users = json.readTree(getPlatform("?entityId=" + platformTarget
                + "&entity=USER&entity=SERVICE_CLIENT").body());
        JsonNode clients = json.readTree(getPlatform("?entityId=" + client
                + "&entity=USER&entity=SERVICE_CLIENT").body());
        JsonNode neither = json.readTree(getPlatform("?entityId=" + platformTarget
                + "&entity=SERVICE_CLIENT&entity=WHITELIST_ENTRY").body());

        assertThat(users.get("total").asLong()).isEqualTo(3);
        assertThat(clients.get("total").asLong()).isEqualTo(1);
        assertThat(clients.get("items").get(0).get("entity_type").asText())
                .isEqualTo("SERVICE_CLIENT");
        assertThat(neither.get("total").asLong()).isZero();
    }

    @Test
    void a_comma_separated_entity_parameter_behaves_like_a_repeated_one() throws Exception {
        UUID platformTarget = persistPlatformActive(Role.STUDENT);
        changeRole(platformTarget, Role.PROFESSOR);
        changeRole(platformTarget, Role.STUDENT);
        UUID client = insertServiceClientHistory();

        JsonNode users = json.readTree(getPlatform("?entityId=" + platformTarget
                + "&entity=USER,SERVICE_CLIENT").body());
        JsonNode clients = json.readTree(getPlatform("?entityId=" + client
                + "&entity=USER,SERVICE_CLIENT").body());

        assertThat(users.get("total").asLong()).isEqualTo(3);
        assertThat(clients.get("total").asLong()).isEqualTo(1);
    }

    @Test
    void an_unknown_entity_kind_is_rejected() throws Exception {
        HttpResponse<String> response = get("?entity=USER&entity=NOPE", admin, "ADMIN");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(json.readTree(response.body()).get("type").asText()).contains("validation");
    }

    @Test
    void an_empty_element_in_the_entity_list_is_a_validation_error_not_a_500() throws Exception {
        for (String query : new String[] {"?entity=USER,", "?entity=,USER", "?entity=USER&entity="}) {
            HttpResponse<String> response = get(query, admin, "ADMIN");

            assertThat(response.statusCode()).as(query).isEqualTo(400);
            assertThat(json.readTree(response.body()).get("type").asText())
                    .as(query).contains("validation");
        }
    }

    @Test
    void a_blank_entity_parameter_means_every_kind() throws Exception {
        JsonNode body = json.readTree(get("?entityId=" + target + "&entity=", admin, "ADMIN").body());

        assertThat(body.get("total").asLong()).isEqualTo(3);
    }

    @Test
    void a_duplicated_entity_kind_does_not_double_count() throws Exception {
        JsonNode repeated = json.readTree(get("?entityId=" + target
                + "&entity=USER&entity=USER", admin, "ADMIN").body());
        JsonNode commaSeparated = json.readTree(get("?entityId=" + target
                + "&entity=USER,USER", admin, "ADMIN").body());

        assertThat(repeated.get("total").asLong()).isEqualTo(3);
        assertThat(repeated.get("items")).hasSize(3);
        assertThat(commaSeparated.get("total").asLong()).isEqualTo(3);
        assertThat(commaSeparated.get("items")).hasSize(3);
    }

    @Test
    void the_date_range_filter_applies() throws Exception {
        Instant future = Instant.now().plusSeconds(3600);

        JsonNode body = json.readTree(
                get("?entityId=" + target + "&from=" + future, admin, "ADMIN").body());

        assertThat(body.get("total").asLong()).isZero();
    }

    @Test
    void the_to_filter_is_an_exclusive_upper_bound() throws Exception {
        Instant past = Instant.now().minusSeconds(3600);
        Instant future = Instant.now().plusSeconds(3600);

        JsonNode beforeAnyEntry = json.readTree(
                get("?entity_id=" + target + "&to=" + past, admin, "ADMIN").body());
        assertThat(beforeAnyEntry.get("total").asLong()).isZero();

        String window = "?entity_id=" + target + "&from=" + past + "&to=" + future;
        JsonNode wholeLog = json.readTree(get(window, admin, "ADMIN").body());
        assertThat(wholeLog.get("total").asLong()).isEqualTo(3);

        Instant newest = Instant.parse(wholeLog.get("items").get(0).get("changed_at").asText());
        JsonNode upToNewest = json.readTree(
                get("?entity_id=" + target + "&to=" + newest, admin, "ADMIN").body());
        // `to` is exclusive, so the newest entry (the current state) is dropped and
        // the two archived ones remain, the newer of them first.
        assertThat(upToNewest.get("total").asLong()).isEqualTo(2);
        JsonNode remaining = upToNewest.get("items").get(0);
        assertThat(remaining.get("snapshot").get("role").asText()).isEqualTo("PROFESSOR");
        assertThat(Instant.parse(remaining.get("changed_at").asText())).isBefore(newest);
    }

    @Test
    void a_to_not_after_from_is_a_validation_error() throws Exception {
        for (String query : new String[] {
                "?from=2030-01-01T00:00:00Z&to=2029-01-01T00:00:00Z",
                "?from=2030-01-01T00:00:00Z&to=2030-01-01T00:00:00Z"}) {
            HttpResponse<String> response = get(query, admin, "ADMIN");

            assertThat(response.statusCode()).as(query).isEqualTo(400);
            assertThat(response.headers().firstValue("Content-Type").orElse(""))
                    .as(query)
                    .startsWith("application/problem+json");
            JsonNode problem = json.readTree(response.body());
            assertThat(problem.get("type").asText())
                    .as(query)
                    .isEqualTo(ErrorTypes.VALIDATION.toString());
        }
    }

    @Test
    void the_actor_filter_keeps_only_entries_that_user_produced() throws Exception {
        UUID producer = persistActive(Role.STUDENT);
        authenticate(new GatewayPrincipal("user", producer, null));
        // The listener archives the row state before each update, so each snapshot's
        // actor is the lastUpdatedUser of the change that wrote that state. The
        // insert ran unauthenticated (no actor), and the states written by changes
        // 1 and 2 carry the producer, and so does the current state, which change 3
        // wrote: 4 total, 3 by the producer.
        changeRole(producer, Role.PROFESSOR);
        changeRole(producer, Role.STUDENT);
        changeRole(producer, Role.PROFESSOR);

        JsonNode all = json.readTree(get("?entity_id=" + producer, admin, "ADMIN").body());
        assertThat(all.get("total").asLong()).isEqualTo(4);

        JsonNode produced = json.readTree(
                get("?entity_id=" + producer + "&actor=" + producer, admin, "ADMIN").body());
        assertThat(produced.get("total").asLong()).isEqualTo(3);
        for (JsonNode item : produced.get("items")) {
            assertThat(item.get("actor_user").asText()).isEqualTo(producer.toString());
        }

        JsonNode notProduced = json.readTree(
                get("?entity_id=" + producer + "&actor=" + professor, admin, "ADMIN").body());
        assertThat(notProduced.get("total").asLong()).isZero();
    }

    @Test
    void the_entity_id_filter_never_returns_another_users_entries() throws Exception {
        UUID other = persistActive(Role.STUDENT);
        changeRole(other, Role.PROFESSOR);
        changeRole(other, Role.STUDENT);

        JsonNode body = json.readTree(get("?entity_id=" + target, admin, "ADMIN").body());
        assertThat(body.get("total").asLong()).isEqualTo(3);
        for (JsonNode item : body.get("items")) {
            assertThat(item.get("entity_id").asText()).isEqualTo(target.toString());
        }

        JsonNode otherBody = json.readTree(get("?entity_id=" + other, admin, "ADMIN").body());
        assertThat(otherBody.get("total").asLong()).isEqualTo(3);
    }

    @Test
    void paging_cuts_the_page_out_of_the_merged_log() throws Exception {
        JsonNode body = json.readTree(
                get("?entityId=" + target + "&size=1&page=1", admin, "ADMIN").body());

        assertThat(body.get("total").asLong()).isEqualTo(3);
        assertThat(body.get("items")).hasSize(1);
        // Page 0 is the current state, page 1 the state archived before the second change.
        assertThat(body.get("items").get(0).get("snapshot").get("role").asText()).isEqualTo("PROFESSOR");
    }

    @Test
    void a_bad_page_size_is_a_validation_error() throws Exception {
        HttpResponse<String> response = get("?size=0", admin, "ADMIN");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("validation");
    }

    @Test
    void a_page_beyond_the_read_window_is_a_validation_error() throws Exception {
        for (String query : new String[] {"?page=2147483647&size=100", "?page=100&size=100"}) {
            HttpResponse<String> response = get(query, admin, "ADMIN");

            assertThat(response.statusCode()).as(query).isEqualTo(400);
            assertThat(response.body()).contains("validation");
        }
    }

    @Test
    void the_last_page_inside_the_read_window_is_served() throws Exception {
        HttpResponse<String> response = get("?page=99&size=100", admin, "ADMIN");

        assertThat(response.statusCode()).isEqualTo(200);
    }

    @Test
    void a_whitelist_entry_snapshot_pins_the_snake_case_keys() throws Exception {
        UUID entry = whitelist.saveAndFlush(EmailWhitelist.createForOrganization(
                ORGANIZATION_ID, uniqueEmail("whitelist"), Role.PROFESSOR, admin)).getId();
        transactions.executeWithoutResult(status -> {
            EmailWhitelist managed = whitelist.findById(entry).orElseThrow();
            managed.remove();
            whitelist.saveAndFlush(managed);
        });

        JsonNode snapshot = snapshotOf("?entity=WHITELIST_ENTRY&entityId=" + entry);

        assertThat(keys(snapshot)).containsExactlyInAnyOrder(
                "organization_id", "email", "role", "added_by", "deleted_at");
        assertThat(keys(snapshot)).doesNotContain("addedBy", "deletedAt");
        assertThat(snapshot.get("added_by").asText()).isEqualTo(admin.toString());
        // The archived state is the entry BEFORE its logical deletion.
        assertThat(snapshot.get("deleted_at").isNull()).isTrue();
    }

    @Test
    void a_whitelist_request_snapshot_pins_the_snake_case_keys() throws Exception {
        UUID request = whitelistRequests.saveAndFlush(
                WhitelistRequest.createForOrganization(ORGANIZATION_ID, uniqueEmail("request"), admin, "Course access",
                        Instant.parse("2030-01-01T00:00:00Z"), Instant.parse("2030-01-08T00:00:00Z"))).getId();
        transactions.executeWithoutResult(status -> {
            WhitelistRequest managed = whitelistRequests.findById(request).orElseThrow();
            managed.approve(admin);
            whitelistRequests.saveAndFlush(managed);
        });

        JsonNode snapshot = snapshotOf("?entity=WHITELIST_REQUEST&entityId=" + request);

        assertThat(keys(snapshot)).containsExactlyInAnyOrder(
                "organization_id", "requested_email", "requested_by", "reason", "status",
                "resolved_by", "rejection_reason", "resolved_at");
        assertThat(keys(snapshot)).doesNotContain(
                "requestedEmail", "requestedBy", "resolvedBy",
                "rejectionReason", "resolvedAt");
        assertThat(snapshot.get("status").asText()).isEqualTo("PENDING");
        assertThat(snapshot.get("requested_by").asText()).isEqualTo(admin.toString());
        assertThat(snapshot.get("resolved_by").isNull()).isTrue();
        assertThat(snapshot.get("resolved_at").isNull()).isTrue();
    }

    @Test
    void a_service_client_snapshot_pins_the_snake_case_keys() throws Exception {
        UUID client = UUID.randomUUID();
        // No production path updates a service client today, so the read path
        // only gets a history row if the fixture writes it; the keys it maps
        // are still part of the wire contract and pinned here.
        jdbc.update("INSERT INTO service_clients_audit "
                        + "(id, client_id, description, created_at, updated_at, lock_version) "
                        + "VALUES (?, ?, ?, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), 0)",
                client.toString(), "client-" + UUID.randomUUID(), "Snapshot keys test");

        JsonNode snapshot = globalSnapshotOf(new AuditFilter(AuditEntityType.SERVICE_CLIENT, client,
                null, null, null));

        assertThat(keys(snapshot)).containsExactlyInAnyOrder(
                "client_id", "description", "deleted_at");
        assertThat(keys(snapshot)).doesNotContain("clientId", "deletedAt");
        assertThat(snapshot.get("deleted_at").isNull()).isTrue();
    }

    @Test
    void a_git_provider_link_snapshot_pins_the_snake_case_keys() throws Exception {
        GitProviderLink link = gitLinks.saveAndFlush(GitProviderLink.createForOrganization(
                ORGANIZATION_ID, target, GitProvider.GITHUB, "ext-" + UUID.randomUUID(), "octocat", null));
        transactions.executeWithoutResult(status -> {
            GitProviderLink managed = gitLinks.findById(link.getId()).orElseThrow();
            managed.softDelete();
            gitLinks.saveAndFlush(managed);
        });

        JsonNode snapshot = snapshotOf("?entity=GIT_PROVIDER_LINK&entityId=" + link.getId());

        assertThat(keys(snapshot)).containsExactlyInAnyOrder(
                "organization_id", "user_id", "provider", "external_user_id", "username", "deleted_at");
        assertThat(keys(snapshot)).doesNotContain(
                "userId", "externalUserId", "deletedAt");
        assertThat(snapshot.get("provider").asText()).isEqualTo("GITHUB");
        assertThat(snapshot.get("user_id").asText()).isEqualTo(target.toString());
        // The archived state is the link BEFORE its logical deletion.
        assertThat(snapshot.get("deleted_at").isNull()).isTrue();
    }

    @Test
    void the_newest_entry_says_who_wrote_the_current_state_and_what_it_changed() throws Exception {
        UUID subject = persistActive(Role.STUDENT);
        authenticate(new GatewayPrincipal("user", professor, null));
        changeRole(subject, Role.PROFESSOR);

        JsonNode current = currentOf("?entity=USER&entity_id=" + subject);

        assertThat(current.get("actor_user").asText()).isEqualTo(professor.toString());
        assertThat(current.get("snapshot").get("role").asText()).isEqualTo("PROFESSOR");
        assertThat(strings(current.get("changed_fields"))).containsExactly("role");
        // The state before the change was written by the insert, which ran unauthenticated.
        JsonNode archived = entries("?entity=USER&entity_id=" + subject).stream()
                .filter(entry -> !entry.get("current").asBoolean())
                .findFirst().orElseThrow();
        assertThat(archived.get("snapshot").get("role").asText()).isEqualTo("STUDENT");
        assertThat(archived.hasNonNull("actor_user")).isFalse();
        assertThat(archived.hasNonNull("changed_fields")).isFalse();
    }

    @Test
    void a_row_that_was_never_updated_shows_only_its_current_state() throws Exception {
        UUID fresh = persistActive(Role.STUDENT);

        List<JsonNode> entries = entries("?entity_id=" + fresh);

        assertThat(entries).hasSize(1);
        JsonNode only = entries.get(0);
        assertThat(only.get("current").asBoolean()).isTrue();
        assertThat(only.hasNonNull("version")).isFalse();
        assertThat(only.hasNonNull("changed_fields")).isFalse();
        assertThat(keys(only.get("snapshot"))).containsExactlyInAnyOrder(USER_KEYS);
    }

    @Test
    void a_deactivated_account_shows_who_deactivated_it() throws Exception {
        UUID subject = persistActive(Role.STUDENT);
        authenticate(new GatewayPrincipal("user", admin, null));
        transactions.executeWithoutResult(status -> {
            User managed = users.findById(subject).orElseThrow();
            managed.deactivate();
            users.saveAndFlush(managed);
        });

        JsonNode current = currentOf("?entity=USER&entity_id=" + subject);

        assertThat(current.get("actor_user").asText()).isEqualTo(admin.toString());
        assertThat(current.get("snapshot").get("deleted_at").isNull()).isFalse();
        assertThat(strings(current.get("changed_fields"))).contains("deleted_at");
    }

    @Test
    void the_legal_settings_are_a_kind_of_entity_of_the_log() throws Exception {
        LegalSettings before = legalSettings.current();
        int days = before.getMinDaysBetweenVersions();
        String locale = before.getFallbackLocale();
        authenticate(new GatewayPrincipal("user", admin, null));
        try {
            legalSettings.update(days + 1, locale);

            JsonNode current = currentOfPlatform("?entity=LEGAL_SETTINGS");

            // The legal settings belong to no organization: an organization administrator never sees them.
            assertThat(entries("?entity=LEGAL_SETTINGS")).isEmpty();
            assertThat(keys(current.get("snapshot"))).containsExactlyInAnyOrder(
                    "min_days_between_versions", "fallback_locale");
            assertThat(current.get("snapshot").get("min_days_between_versions").asInt()).isEqualTo(days + 1);
            assertThat(current.get("actor_user").asText()).isEqualTo(admin.toString());
            assertThat(strings(current.get("changed_fields"))).containsExactly("min_days_between_versions");
        } finally {
            legalSettings.update(days, locale);
        }
    }

    @Test
    void a_staff_invitation_shows_its_columns_but_never_the_token_hash() throws Exception {
        EmailWhitelist entry = whitelist.saveAndFlush(EmailWhitelist.createForOrganization(
                ORGANIZATION_ID, uniqueEmail("staff"), Role.PROFESSOR, admin));
        StaffInvitation invitation = staffInvitations.saveAndFlush(StaffInvitation.create(
                entry, admin, "h".repeat(43), Instant.now().plusSeconds(3600)));
        transactions.executeWithoutResult(status -> {
            StaffInvitation managed = staffInvitations.findById(invitation.getId()).orElseThrow();
            managed.markRevoked(Instant.now());
            staffInvitations.saveAndFlush(managed);
        });
        String query = "?entity=STAFF_INVITATION&entity_id=" + invitation.getId();

        JsonNode archived = snapshotOf(query);
        JsonNode current = currentOf(query);

        assertThat(keys(archived)).containsExactlyInAnyOrder(
                "organization_id", "whitelist_entry_id", "email", "role", "inviter_id", "state", "generation",
                "expires_at", "accepted_at", "revoked_at");
        assertThat(keys(current.get("snapshot"))).containsExactlyElementsOf(keys(archived));
        assertThat(keys(archived)).doesNotContain("token_hash", "tokenHash");
        assertThat(archived.get("state").asText()).isEqualTo("ISSUED");
        assertThat(current.get("snapshot").get("state").asText()).isEqualTo("REVOKED");
        assertThat(strings(current.get("changed_fields"))).containsExactlyInAnyOrder("state", "revoked_at");
    }

    @Test
    void sort_by_changed_at_ascending_returns_the_oldest_change_first() throws Exception {
        List<String> newestFirst = versions(entries("?entity_id=" + target));
        List<String> oldestFirst = versions(entries("?entity_id=" + target + "&sort=changed_at,asc"));

        assertThat(newestFirst).hasSize(3);
        assertThat(oldestFirst).containsExactlyElementsOf(newestFirst.reversed());
        // The state the row has now is the last one written.
        assertThat(oldestFirst.get(2)).isEqualTo("null");
        // An explicit default is the default.
        assertThat(versions(entries("?entity_id=" + target + "&sort=changed_at,desc")))
                .containsExactlyElementsOf(newestFirst);
    }

    @Test
    void sort_by_actor_orders_the_whole_log_by_name_not_only_the_page() throws Exception {
        // Names, not ids: an accent sorts with its letter, as the screen reads it.
        UUID zulema = persistNamed("Zulema", "Actor");
        UUID alvaro = persistNamed("Álvaro", "Actor");
        UUID subject = persistActive(Role.STUDENT);
        authenticate(new GatewayPrincipal("user", zulema, null));
        changeRole(subject, Role.PROFESSOR);
        authenticate(new GatewayPrincipal("user", alvaro, null));
        changeRole(subject, Role.STUDENT);
        String log = "?entity_id=" + subject;

        // Zulema wrote the archived PROFESSOR state, Alvaro the current one, nobody the first.
        assertThat(actors(entries(log + "&sort=actor,asc")))
                .containsExactly(alvaro.toString(), zulema.toString(), "null");
        // An entry without an actor goes last in either direction.
        assertThat(actors(entries(log + "&sort=actor,desc")))
                .containsExactly(zulema.toString(), alvaro.toString(), "null");

        // The order is applied before paging: each page continues the previous one.
        JsonNode second = json.readTree(get(log + "&sort=actor,asc&size=1&page=1", admin, "ADMIN").body());
        assertThat(second.get("total").asLong()).isEqualTo(3);
        assertThat(actors(List.of(second.get("items").get(0)))).containsExactly(zulema.toString());
        // The entry still says what it changed, as in the default order.
        assertThat(strings(second.get("items").get(0).get("changed_fields"))).containsExactly("role");
    }

    @Test
    void sort_by_subject_orders_by_the_readable_field_of_the_record() throws Exception {
        UUID writer = persistActive(Role.ADMIN);
        UUID bruno = persistNamed("Bruno", "Subject");
        UUID abaco = persistNamed("ábaco", "Subject");
        authenticate(new GatewayPrincipal("user", writer, null));
        changeRole(bruno, Role.PROFESSOR);
        changeRole(abaco, Role.PROFESSOR);
        // The writer filter combines with the order: only the two states the writer wrote.
        String log = "?actor=" + writer;

        assertThat(entityIds(entries(log + "&sort=subject,asc")))
                .containsExactly(abaco.toString(), bruno.toString());
        assertThat(entityIds(entries(log + "&sort=subject,desc")))
                .containsExactly(bruno.toString(), abaco.toString());
    }

    @Test
    void sort_by_entity_orders_by_kind() throws Exception {
        insertServiceClientHistory();
        String kinds = "?entity=USER,SERVICE_CLIENT&size=1&sort=entity,";

        JsonNode first = json.readTree(getPlatform(kinds + "asc").body());
        JsonNode last = json.readTree(getPlatform(kinds + "desc").body());

        assertThat(first.get("items").get(0).get("entity_type").asText()).isEqualTo("SERVICE_CLIENT");
        assertThat(last.get("items").get(0).get("entity_type").asText()).isEqualTo("USER");
        assertThat(first.get("total").asLong()).isEqualTo(last.get("total").asLong()).isGreaterThan(1);
    }

    @Test
    void every_sort_reads_every_kind_of_entity() throws Exception {
        insertServiceClientHistory();
        long total = json.readTree(getPlatform("?size=100").body()).get("total").asLong();

        for (String sort : new String[] {"changed_at,asc", "actor,asc", "actor,desc", "entity,asc",
            "subject,asc", "subject,desc", "action,asc", "action,desc"}) {
            HttpResponse<String> response = getPlatform("?size=100&sort=" + sort);

            assertThat(response.statusCode()).as(sort).isEqualTo(200);
            // The order never changes what matches.
            assertThat(json.readTree(response.body()).get("total").asLong()).as(sort).isEqualTo(total);
        }
    }

    @Test
    void every_entry_names_its_action() throws Exception {
        // Newest first: the two role changes, then the state the row was created with.
        assertThat(actions(entries("?entity_id=" + target)))
                .containsExactly("ROLE_CHANGED", "ROLE_CHANGED", "CREATED");
    }

    @Test
    void sort_by_action_orders_the_whole_log_by_what_each_entry_did() throws Exception {
        String log = "?entity_id=" + target + "&sort=action,";

        assertThat(actions(entries(log + "asc"))).containsExactly("CREATED", "ROLE_CHANGED", "ROLE_CHANGED");
        List<JsonNode> descending = entries(log + "desc");
        assertThat(actions(descending)).containsExactly("ROLE_CHANGED", "ROLE_CHANGED", "CREATED");
        // Equal actions keep the newest first: the current state before the archived one.
        assertThat(descending.get(0).get("current").asBoolean()).isTrue();
    }

    @Test
    void sort_by_action_compares_an_entry_with_a_previous_state_the_filters_leave_out() throws Exception {
        UUID writer = persistActive(Role.ADMIN);
        UUID promoted = persistActive(Role.STUDENT);
        UUID removed = persistActive(Role.STUDENT);
        authenticate(new GatewayPrincipal("user", writer, null));
        changeRole(promoted, Role.PROFESSOR);
        transactions.executeWithoutResult(status -> {
            User managed = users.findById(removed).orElseThrow();
            managed.deactivate();
            users.saveAndFlush(managed);
        });
        // Only the two states the writer wrote match; the states they are compared with, which
        // nobody wrote, do not. Left out of the comparison too, both would read as creations.
        String log = "?actor=" + writer + "&sort=action,";

        List<JsonNode> ascending = entries(log + "asc");
        assertThat(actions(ascending)).containsExactly("REMOVED", "ROLE_CHANGED");
        assertThat(entityIds(ascending)).containsExactly(removed.toString(), promoted.toString());
        assertThat(entityIds(entries(log + "desc"))).containsExactly(promoted.toString(), removed.toString());
    }

    @Test
    void the_action_reads_the_same_change_as_changed_fields() throws Exception {
        insertServiceClientHistory();
        // The action is named in SQL and changed_fields by the service: over every entry the log
        // holds, in both scopes and whatever the order, they must tell the same change.
        for (String query : new String[] {"?size=100", "?size=100&sort=action,asc"}) {
            for (HttpResponse<String> response : List.of(get(query, admin, "ADMIN"), getPlatform(query))) {
                assertThat(response.statusCode()).as(query).isEqualTo(200);
                JsonNode items = json.readTree(response.body()).get("items");
                assertThat(items).as(query).isNotEmpty();
                for (JsonNode item : items) {
                    assertThat(item.get("action").asText()).as(item.toString()).isEqualTo(actionOf(item));
                }
            }
        }
    }

    @Test
    void the_order_by_action_agrees_with_the_action_every_entry_names() throws Exception {
        insertServiceClientHistory();
        // Over every kind of entity the log holds, in both scopes, the names must come out in order.
        for (String direction : new String[] {"asc", "desc"}) {
            String query = "?size=100&sort=action," + direction;
            for (HttpResponse<String> response : List.of(get(query, admin, "ADMIN"), getPlatform(query))) {
                assertThat(response.statusCode()).as(query).isEqualTo(200);
                List<JsonNode> page = new ArrayList<>();
                json.readTree(response.body()).get("items").forEach(page::add);
                List<String> named = actions(page);

                assertThat(named).as(query).isNotEmpty();
                assertThat(named).as(query).isSortedAccordingTo("asc".equals(direction)
                        ? Comparator.naturalOrder() : Comparator.reverseOrder());
            }
        }
    }

    @Test
    void a_sorted_search_keeps_the_filters_and_the_organization_scope() throws Exception {
        String log = "?entity_id=" + target + "&sort=subject,asc";

        assertThat(json.readTree(get(log + "&from=2000-01-01T00:00:00Z", admin, "ADMIN").body())
                .get("total").asLong()).isEqualTo(3);
        assertThat(json.readTree(get(log + "&from=2999-01-01T00:00:00Z", admin, "ADMIN").body())
                .get("total").asLong()).isZero();
        assertThat(json.readTree(get(log + "&to=2000-01-01T00:00:00Z", admin, "ADMIN").body())
                .get("total").asLong()).isZero();
        assertThat(json.readTree(get(log + "&entity=WHITELIST_ENTRY", admin, "ADMIN").body())
                .get("total").asLong()).isZero();
        // A platform-only kind stays invisible to an organization, and so does another scope's row.
        insertServiceClientHistory();
        assertThat(json.readTree(get("?entity=SERVICE_CLIENT&sort=subject,asc", admin, "ADMIN").body())
                .get("total").asLong()).isZero();
        assertThat(json.readTree(getPlatform(log).body()).get("total").asLong()).isZero();
    }

    @Test
    void an_unknown_sort_field_or_direction_is_a_validation_error_never_ignored() throws Exception {
        for (String sort : new String[] {"nope,desc", "actor,sideways", "actor,asc,entity"}) {
            HttpResponse<String> response = get("?sort=" + sort, admin, "ADMIN");

            assertThat(response.statusCode()).as(sort).isEqualTo(400);
            assertThat(response.body()).as(sort).contains("validation").contains("sort");
        }
    }

    @Test
    void a_repeated_sort_is_a_validation_error_even_when_its_parts_would_read_as_one_order() throws Exception {
        for (String query : new String[] {"?sort=actor&sort=desc", "?sort=changed_at&sort=asc",
            "?sort=actor,asc&sort=actor,asc"}) {
            HttpResponse<String> response = get(query, admin, "ADMIN");

            assertThat(response.statusCode()).as(query).isEqualTo(400);
            assertThat(response.body()).as(query).contains("validation").contains("sort");
        }
    }

    @Test
    void an_empty_sort_is_the_default_order_like_an_empty_entity_is_every_kind() throws Exception {
        assertThat(versions(entries("?entity_id=" + target + "&sort=")))
                .containsExactlyElementsOf(versions(entries("?entity_id=" + target)));
    }

    @Test
    void a_full_sorted_page_brings_every_entry_it_counts() throws Exception {
        for (int change = 0; change < 6; change++) {
            changeRole(target, change % 2 == 0 ? Role.PROFESSOR : Role.STUDENT);
        }
        // 9 states of one row: the page is read in two queries, and none may be lost on the way.
        for (String sort : new String[] {"actor,asc", "action,desc", "subject,asc", "changed_at,asc"}) {
            JsonNode body = json.readTree(get("?entity_id=" + target + "&sort=" + sort, admin, "ADMIN").body());

            assertThat(body.get("total").asLong()).as(sort).isEqualTo(9);
            assertThat(body.get("items")).as(sort).hasSize(9);
            Set<String> states = new LinkedHashSet<>();
            body.get("items").forEach(item -> states.add(item.get("version").asText()));
            assertThat(states).as(sort).hasSize(9);
        }
    }

    @Test
    void a_sorted_search_keeps_the_read_window() throws Exception {
        assertThat(get("?sort=actor,asc&page=100&size=100", admin, "ADMIN").statusCode()).isEqualTo(400);
        assertThat(get("?sort=actor,asc&page=99&size=100", admin, "ADMIN").statusCode()).isEqualTo(200);
    }

    private List<String> versions(List<JsonNode> entries) {
        return entries.stream().map(entry -> entry.get("version").asText()).toList();
    }

    /** The action an entry should name, worked out here from what the entry says it changed. */
    private String actionOf(JsonNode item) {
        if (item.get("changed_fields").isNull()) {
            return "CREATED";
        }
        List<String> changed = strings(item.get("changed_fields"));
        String kind = item.get("entity_type").asText();
        if (changed.contains("deleted_at")) {
            return item.get("snapshot").get("deleted_at").isNull() ? "RESTORED" : "REMOVED";
        }
        if ("USER".equals(kind) && changed.contains("role")) {
            return "ROLE_CHANGED";
        }
        String status = switch (kind) {
            case "USER" -> "account_status";
            case "STAFF_INVITATION" -> "state";
            case "WHITELIST_REQUEST" -> "status";
            default -> "";
        };
        if (changed.contains(status)) {
            return "STATUS_CHANGED";
        }
        return changed.isEmpty() ? "UNCHANGED" : "UPDATED";
    }

    private List<String> actions(List<JsonNode> entries) {
        return entries.stream().map(entry -> entry.get("action").asText()).toList();
    }

    private List<String> actors(List<JsonNode> entries) {
        return entries.stream().map(entry -> entry.get("actor_user").asText()).toList();
    }

    private List<String> entityIds(List<JsonNode> entries) {
        return entries.stream().map(entry -> entry.get("entity_id").asText()).toList();
    }

    private UUID persistNamed(String firstNames, String lastNames) {
        User user = User.createForOrganization(ORGANIZATION_ID, firstNames, lastNames,
                "audit-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return users.saveAndFlush(user).getId();
    }

    private UUID insertServiceClientHistory() {
        UUID client = UUID.randomUUID();
        jdbc.update("INSERT INTO service_clients_audit "
                        + "(id, client_id, description, created_at, updated_at, lock_version) "
                        + "VALUES (?, ?, ?, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6), 0)",
                client.toString(), "client-" + UUID.randomUUID(), "Multi-kind filter test");
        return client;
    }

    private void authenticate(GatewayPrincipal principal) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    /** The snapshot of the one entry the platform-scope search finds. */
    private JsonNode globalSnapshotOf(AuditFilter filter) {
        List<AuditEntryResponse> entries = auditQuery.search(filter, 0, 1, null).items();
        assertThat(entries).hasSize(1);
        return json.valueToTree(entries.get(0).snapshot());
    }

    /** The snapshot of the one archived entry the query finds; the current state is left out. */
    private JsonNode snapshotOf(String query) throws IOException, InterruptedException {
        List<JsonNode> archived = entries(query).stream()
                .filter(entry -> !entry.get("current").asBoolean())
                .toList();
        assertThat(archived).as(query).hasSize(1);
        return archived.get(0).get("snapshot");
    }

    /** The entry of the current state the query finds, which must be exactly one. */
    private JsonNode currentOf(String query) throws IOException, InterruptedException {
        List<JsonNode> current = entries(query).stream()
                .filter(entry -> entry.get("current").asBoolean())
                .toList();
        assertThat(current).as(query).hasSize(1);
        return current.get(0);
    }

    /** The entry of the current state a platform account finds, which must be exactly one. */
    private JsonNode currentOfPlatform(String query) throws IOException, InterruptedException {
        HttpResponse<String> response = getPlatform(query);
        assertThat(response.statusCode()).as(query).isEqualTo(200);
        List<JsonNode> current = new ArrayList<>();
        json.readTree(response.body()).get("items").forEach(entry -> {
            if (entry.get("current").asBoolean()) {
                current.add(entry);
            }
        });
        assertThat(current).as(query).hasSize(1);
        return current.get(0);
    }

    private List<JsonNode> entries(String query) throws IOException, InterruptedException {
        HttpResponse<String> response = get(query, admin, "ADMIN");
        assertThat(response.statusCode()).as(query).isEqualTo(200);
        List<JsonNode> entries = new ArrayList<>();
        json.readTree(response.body()).get("items").forEach(entries::add);
        return entries;
    }

    private List<String> strings(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(value -> values.add(value.asText()));
        return values;
    }

    /** Field names of a snapshot object, in the order the body carries them. */
    private Set<String> keys(JsonNode snapshot) {
        Set<String> keys = new LinkedHashSet<>();
        snapshot.fieldNames().forEachRemaining(keys::add);
        return keys;
    }

    private String uniqueEmail(String prefix) {
        return prefix + "-" + UUID.randomUUID() + "@utn.edu.ar";
    }

    private void changeRole(UUID id, Role role) {
        transactions.executeWithoutResult(status -> {
            User managed = users.findById(id).orElseThrow();
            managed.changeRole(role);
            users.saveAndFlush(managed);
        });
    }

    private UUID persistActive(Role role) {
        User u = User.createForOrganization(ORGANIZATION_ID, "Audit", "Reader",
                "audit-" + UUID.randomUUID() + "@utn.edu.ar", "$2a$12$h", role, "v1");
        u.forceStatusForTest(AccountStatus.ACTIVE);
        u.completeOnboarding(true);
        u.clearFirstLogin();
        UUID id = users.saveAndFlush(u).getId();
        packSeeder.seed();
        initialPacks.forRole(id, role);
        return id;
    }

    private HttpResponse<String> get(String query, UUID caller, String roles)
            throws IOException, InterruptedException {
        return HttpClient.newHttpClient().send(
                HttpRequest.newBuilder()
                        .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                        .header(IdentityHeaders.USER_ID, caller.toString())
                        .header(IdentityHeaders.USER_ROLES, roles)
                        .header(IdentityHeaders.ORGANIZATION_ID, ORGANIZATION_ID.toString())
                        .uri(URI.create("http://localhost:" + port + AUDIT_PATH + query))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> getPlatform(String query) throws IOException, InterruptedException {
        return HttpClient.newHttpClient().send(
                HttpRequest.newBuilder()
                        .header(IdentityHeaders.PRINCIPAL_TYPE, "user")
                        .header(IdentityHeaders.USER_ID, platformAdmin.toString())
                        .header(IdentityHeaders.USER_ROLES, "ADMIN")
                        .uri(URI.create("http://localhost:" + port + AUDIT_PATH + query))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private UUID persistPlatformActive(Role role) {
        User user = User.create("Audit", "Platform", "audit-platform-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$12$h", role, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        UUID id = users.saveAndFlush(user).getId();
        packSeeder.seed();
        initialPacks.forRole(id, role);
        return id;
    }
}
