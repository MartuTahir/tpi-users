package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.FactoryPackSeeder;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.InitialPackAssignment;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.GatewayPrincipal;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.GitProviderLink;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.EmailWhitelistRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.GitProviderLinkRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.WhitelistRequestRepository;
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

    @LocalServerPort int port;
    @Autowired FactoryPackSeeder packSeeder;
    @Autowired InitialPackAssignment initialPacks;
    @Autowired UserRepository users;
    @Autowired EmailWhitelistRepository whitelist;
    @Autowired WhitelistRequestRepository whitelistRequests;
    @Autowired GitProviderLinkRepository gitLinks;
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
        assertThat(body.get("total").asLong()).isEqualTo(2);
        assertThat(body.get("items")).hasSize(2);
        JsonNode newest = body.get("items").get(0);
        JsonNode oldest = body.get("items").get(1);
        assertThat(newest.get("entity_type").asText()).isEqualTo("USER");
        assertThat(newest.get("entity_id").asText()).isEqualTo(target.toString());
        // The snapshot is the state BEFORE each update: STUDENT before the first
        // change, PROFESSOR before the second. The newest entry is the latter.
        assertThat(newest.get("snapshot").get("role").asText()).isEqualTo("PROFESSOR");
        // Multi-word snapshot keys travel in snake_case like every other body field.
        assertThat(newest.get("snapshot").get("first_names").asText()).isEqualTo("Audit");
        // Every key of the snapshot is pinned, not just one: the map is built at
        // read time from string literals that no compile-time guard can see.
        Set<String> newestKeys = keys(newest.get("snapshot"));
        assertThat(newestKeys).containsExactlyInAnyOrder(
                "first_names", "last_names", "organization_id", "legajo", "email", "role",
                "account_status", "email_verified", "github_username", "deleted_at");
        assertThat(newestKeys).doesNotContain(
                "firstNames", "lastNames", "accountStatus", "emailVerified",
                "githubUsername", "deletedAt");
        assertThat(newest.get("snapshot").get("account_status").asText()).isEqualTo("ACTIVE");
        assertThat(newest.get("snapshot").get("email_verified").asBoolean()).isFalse();
        assertThat(newest.get("snapshot").get("github_username").isNull()).isTrue();
        assertThat(newest.get("snapshot").get("deleted_at").isNull()).isTrue();
        assertThat(oldest.get("snapshot").get("role").asText()).isEqualTo("STUDENT");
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

        assertThat(snakeCase.get("total").asLong()).isEqualTo(2);
        assertThat(legacy.get("total").asLong()).isEqualTo(2);
        assertThat(both.get("total").asLong()).isEqualTo(2);
        assertThat(unfiltered.get("total").asLong()).isGreaterThan(2);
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

        assertThat(users.get("total").asLong()).isEqualTo(2);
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

        assertThat(users.get("total").asLong()).isEqualTo(2);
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

        assertThat(body.get("total").asLong()).isEqualTo(2);
    }

    @Test
    void a_duplicated_entity_kind_does_not_double_count() throws Exception {
        JsonNode repeated = json.readTree(get("?entityId=" + target
                + "&entity=USER&entity=USER", admin, "ADMIN").body());
        JsonNode commaSeparated = json.readTree(get("?entityId=" + target
                + "&entity=USER,USER", admin, "ADMIN").body());

        assertThat(repeated.get("total").asLong()).isEqualTo(2);
        assertThat(repeated.get("items")).hasSize(2);
        assertThat(commaSeparated.get("total").asLong()).isEqualTo(2);
        assertThat(commaSeparated.get("items")).hasSize(2);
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
        assertThat(wholeLog.get("total").asLong()).isEqualTo(2);

        Instant newest = Instant.parse(wholeLog.get("items").get(0).get("changed_at").asText());
        JsonNode upToNewest = json.readTree(
                get("?entity_id=" + target + "&to=" + newest, admin, "ADMIN").body());
        // `to` is exclusive, so the newest entry is dropped and only the oldest remains.
        assertThat(upToNewest.get("total").asLong()).isEqualTo(1);
        JsonNode remaining = upToNewest.get("items").get(0);
        assertThat(remaining.get("snapshot").get("role").asText()).isEqualTo("STUDENT");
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
        // 1 and 2 carry the producer: 3 total, 2 by the producer.
        changeRole(producer, Role.PROFESSOR);
        changeRole(producer, Role.STUDENT);
        changeRole(producer, Role.PROFESSOR);

        JsonNode all = json.readTree(get("?entity_id=" + producer, admin, "ADMIN").body());
        assertThat(all.get("total").asLong()).isEqualTo(3);

        JsonNode produced = json.readTree(
                get("?entity_id=" + producer + "&actor=" + producer, admin, "ADMIN").body());
        assertThat(produced.get("total").asLong()).isEqualTo(2);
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
        assertThat(body.get("total").asLong()).isEqualTo(2);
        for (JsonNode item : body.get("items")) {
            assertThat(item.get("entity_id").asText()).isEqualTo(target.toString());
        }

        JsonNode otherBody = json.readTree(get("?entity_id=" + other, admin, "ADMIN").body());
        assertThat(otherBody.get("total").asLong()).isEqualTo(2);
    }

    @Test
    void paging_cuts_the_page_out_of_the_merged_log() throws Exception {
        JsonNode body = json.readTree(
                get("?entityId=" + target + "&size=1&page=1", admin, "ADMIN").body());

        assertThat(body.get("total").asLong()).isEqualTo(2);
        assertThat(body.get("items")).hasSize(1);
        assertThat(body.get("items").get(0).get("snapshot").get("role").asText()).isEqualTo("STUDENT");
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

    private JsonNode globalSnapshotOf(AuditFilter filter) {
        List<AuditEntryResponse> entries = auditQuery.search(filter, 0, 1, null).items();
        assertThat(entries).hasSize(1);
        return json.valueToTree(entries.get(0).snapshot());
    }

    private JsonNode snapshotOf(String query) throws IOException, InterruptedException {
        HttpResponse<String> response = get(query, admin, "ADMIN");
        assertThat(response.statusCode()).as(query).isEqualTo(200);
        JsonNode items = json.readTree(response.body()).get("items");
        assertThat(items).as(query).hasSize(1);
        return items.get(0).get("snapshot");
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
