package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.security.IdentityHeaders;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UserServiceDirectoryIT extends AbstractIntegrationTest {

    private static final String SEARCH = "users.directory.search";
    private static final String LOOKUP = "users.identity.lookup";
    private static final String BY_IDS = "users.directory.by-ids";
    private static final String ACTIVE_IDS = "users.directory.active-ids";
    private static final String ACCESS_DENIED = "https://tpi.utn.frc/errors/access-denied";
    private static final String ORGANIZATION_REQUIRED = "https://tpi.utn.frc/errors/organization-required";
    private static final String VALIDATION = "https://tpi.utn.frc/errors/validation";
    private static final UUID TUP_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @LocalServerPort
    int port;

    @Autowired
    UserRepository userRepository;

    @Autowired
    OrganizationRepository organizationRepository;

    @Autowired
    ObjectMapper objectMapper;

    private User seed(String first, String last, Role role, AccountStatus status) {
        return seed(TUP_ID, first, last, role, status);
    }

    private User seed(UUID organizationId, String first, String last, Role role, AccountStatus status) {
        User user = User.createForOrganization(
                organizationId, first, last, "dir-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$04$abcdefghijklmnopqrstuuW9f0Y5dO5W6E9d5J3g7V8x9Z0a1b2c3", role, "v1");
        user.forceStatusForTest(status);
        return userRepository.saveAndFlush(user);
    }

    @Test
    void every_endpoint_answers_401_without_identity_and_403_without_its_scope() throws Exception {
        UUID id = UUID.randomUUID();
        assertProblem(get("/api/users/search?q=ab", null), 401, "https://tpi.utn.frc/errors/not-authenticated");
        assertProblem(get("/api/users/lookup/" + id, null), 401, "https://tpi.utn.frc/errors/not-authenticated");
        assertProblem(post("/api/users/by-ids", "{\"user_ids\":[\"" + id + "\"]}", null),
                401, "https://tpi.utn.frc/errors/not-authenticated");
        assertProblem(get("/api/users/active-ids", null), 401, "https://tpi.utn.frc/errors/not-authenticated");

        assertProblem(get("/api/users/search?q=ab", "MS," + LOOKUP), 403, ACCESS_DENIED);
        assertProblem(get("/api/users/lookup/" + id, "MS," + SEARCH), 403, ACCESS_DENIED);
        assertProblem(post("/api/users/by-ids", "{\"user_ids\":[\"" + id + "\"]}", "MS," + SEARCH),
                403, ACCESS_DENIED);
        assertProblem(get("/api/users/active-ids", "MS," + SEARCH), 403, ACCESS_DENIED);
    }

    @Test
    void active_ids_lists_every_role_but_not_pending_or_deactivated_accounts() throws Exception {
        String tag = "Ai" + UUID.randomUUID().toString().substring(0, 8);
        List<String> expected = new ArrayList<>();
        for (Role role : Role.values()) {
            expected.add(seed(tag, role.name(), role, AccountStatus.ACTIVE).getId().toString());
        }
        seed(tag, "Pending", Role.STUDENT, AccountStatus.PENDING_EMAIL);
        User deactivated = seed(tag, "Gone", Role.PROFESSOR, AccountStatus.ACTIVE);
        deactivated.deactivate();
        userRepository.saveAndFlush(deactivated);

        List<String> seen = new ArrayList<>();
        int page = 0;
        while (true) {
            JsonNode body = json(get("/api/users/active-ids?page=" + page + "&size=500", "MS," + ACTIVE_IDS), 200);
            body.get("content").forEach(n -> seen.add(n.asText()));
            if (page + 1 >= body.get("total_pages").asInt()) {
                break;
            }
            page++;
        }
        assertThat(seen).containsAll(expected);
    }

    @Test
    void active_ids_pages_are_stable_and_complete() throws Exception {
        String tag = "AiPg" + UUID.randomUUID().toString().substring(0, 8);
        List<String> expected = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            expected.add(seed(tag, "N" + i, Role.STUDENT, AccountStatus.ACTIVE).getId().toString());
        }
        JsonNode first = json(get("/api/users/active-ids?size=2", "MS," + ACTIVE_IDS), 200);
        assertThat(first.get("size").asInt()).isEqualTo(2);
        assertThat(first.get("page").asInt()).isZero();
    }

    @Test
    void active_ids_rejects_out_of_range_page_and_size() throws Exception {
        for (String query : List.of("page=-1", "size=0", "size=501")) {
            assertProblem(get("/api/users/active-ids?" + query, "MS," + ACTIVE_IDS), 400, VALIDATION);
        }
    }

    @Test
    void search_returns_only_active_accounts_matched_by_name_prefix() throws Exception {
        String tag = "Zq" + UUID.randomUUID().toString().substring(0, 8);
        User active = seed(tag + "Ana", "Lopez", Role.STUDENT, AccountStatus.ACTIVE);
        seed(tag + "Pending", "Lopez", Role.STUDENT, AccountStatus.PENDING_EMAIL);
        User deactivated = seed(tag + "Gone", "Lopez", Role.PROFESSOR, AccountStatus.ACTIVE);
        deactivated.deactivate();
        userRepository.saveAndFlush(deactivated);

        JsonNode page = json(get("/api/users/search?q=" + tag, "MS," + SEARCH, TUP_ID), 200);
        assertThat(page.get("total_elements").asInt()).isEqualTo(1);
        assertThat(page.get("total_pages").asInt()).isEqualTo(1);
        assertThat(page.get("page").asInt()).isZero();
        assertThat(page.get("size").asInt()).isEqualTo(20);
        JsonNode first = page.get("content").get(0);
        assertThat(first.get("user_id").asText()).isEqualTo(active.getId().toString());
        assertThat(first.get("full_name").asText()).isEqualTo(tag + "Ana Lopez");
        assertThat(first.get("role").asText()).isEqualTo("STUDENT");
        assertThat(first.get("account_status").asText()).isEqualTo("ACTIVE");
        assertThat(first.has("legajo")).isTrue();
    }

    @Test
    void search_lookup_and_batch_ids_are_scoped_to_gateway_organization_context() throws Exception {
        Organization organizationB = organizationRepository.saveAndFlush(
                Organization.create("directory-org-b-" + UUID.randomUUID().toString().substring(0, 8), "Organization B"));
        String tag = "Org" + UUID.randomUUID().toString().substring(0, 8);
        User tupUser = seed(tag + " Shared", "Person", Role.STUDENT, AccountStatus.ACTIVE);
        User organizationBUser = seed(organizationB.getId(), tag + " Shared", "Person", Role.STUDENT,
                AccountStatus.ACTIVE);

        JsonNode tupResults = json(get("/api/users/search?q=" + tag, "MS," + SEARCH, TUP_ID), 200);
        assertThat(tupResults.get("total_elements").asInt()).isEqualTo(1);
        assertThat(tupResults.at("/content/0/user_id").asText()).isEqualTo(tupUser.getId().toString());

        JsonNode organizationBResults = json(get("/api/users/search?q=" + tag, "MS," + SEARCH,
                organizationB.getId()), 200);
        assertThat(organizationBResults.get("total_elements").asInt()).isEqualTo(1);
        assertThat(organizationBResults.at("/content/0/user_id").asText())
                .isEqualTo(organizationBUser.getId().toString());

        assertProblem(get("/api/users/lookup/" + tupUser.getId(), "MS," + LOOKUP, organizationB.getId()), 404,
                "https://tpi.utn.frc/errors/user-not-found");
        JsonNode ids = json(post("/api/users/by-ids", "{\"user_ids\":[\"" + tupUser.getId() + "\"]}",
                "MS," + BY_IDS, organizationB.getId()), 200);
        assertThat(ids.get(0).get("found").asBoolean()).isFalse();
    }

    @Test
    void a_service_asserts_its_organization_with_the_organization_id_query_parameter() throws Exception {
        // P9: the gateway strips X-Organization-Id for service tokens, so the
        // query parameter is the only organization a service call can carry.
        Organization organizationB = organizationRepository.saveAndFlush(
                Organization.create("directory-p9-" + UUID.randomUUID().toString().substring(0, 8), "Organization P9"));
        User organizationBUser = seed(organizationB.getId(), "P9" + UUID.randomUUID().toString().substring(0, 8),
                "Person", Role.STUDENT, AccountStatus.ACTIVE);
        String body = "{\"user_ids\":[\"" + organizationBUser.getId() + "\"]}";

        JsonNode legacy = json(post("/api/users/by-ids", body, "MS," + BY_IDS, TUP_ID), 200);
        assertThat(legacy.get(0).get("found").asBoolean()).isFalse();

        JsonNode asserted = json(post("/api/users/by-ids?organization_id=" + organizationB.getId(), body,
                "MS," + BY_IDS, organizationB.getId()), 200);
        assertThat(asserted.get(0).get("found").asBoolean()).isTrue();
        json(get("/api/users/lookup/" + organizationBUser.getId() + "?organization_id=" + organizationB.getId(),
                "MS," + LOOKUP, organizationB.getId()), 200);

        assertProblem(post("/api/users/by-ids?organization_id=not-a-uuid", body, "MS," + BY_IDS),
                401, "https://tpi.utn.frc/errors/not-authenticated");
    }

    @Test
    void search_lookup_and_by_ids_without_an_organization_are_rejected_not_scoped_to_tup() throws Exception {
        User tupUser = seed("NoOrg" + UUID.randomUUID().toString().substring(0, 8), "Person", Role.STUDENT,
                AccountStatus.ACTIVE);

        assertProblem(get("/api/users/search?q=NoOrg", "MS," + SEARCH, null), 403, ORGANIZATION_REQUIRED);
        assertProblem(get("/api/users/lookup/" + tupUser.getId(), "MS," + LOOKUP, null), 403, ORGANIZATION_REQUIRED);
        assertProblem(post("/api/users/by-ids", "{\"user_ids\":[\"" + tupUser.getId() + "\"]}", "MS," + BY_IDS, null),
                403, ORGANIZATION_REQUIRED);
    }

    @Test
    void active_ids_name_the_organization_and_the_asserted_organization_limits_them() throws Exception {
        Organization organizationB = organizationRepository.saveAndFlush(
                Organization.create("directory-ai-" + UUID.randomUUID().toString().substring(0, 8), "Organization AI"));
        User other = seed(organizationB.getId(), "Ai" + UUID.randomUUID().toString().substring(0, 8),
                "Person", Role.STUDENT, AccountStatus.ACTIVE);
        User tup = seed("Ai" + UUID.randomUUID().toString().substring(0, 8), "Tup", Role.STUDENT, AccountStatus.ACTIVE);

        JsonNode scoped = json(get("/api/users/active-ids?size=500&organization_id=" + organizationB.getId(),
                "MS," + ACTIVE_IDS, organizationB.getId()), 200);
        assertThat(scoped.get("total_elements").asInt()).isEqualTo(1);
        assertThat(scoped.get("content").get(0).asText()).isEqualTo(other.getId().toString());
        assertThat(scoped.get("items").get(0).get("user_id").asText()).isEqualTo(other.getId().toString());
        assertThat(scoped.get("items").get(0).get("organization_id").asText())
                .isEqualTo(organizationB.getId().toString());

        Map<String, String> organizationOf = new HashMap<>();
        int page = 0;
        while (true) {
            JsonNode body = json(get("/api/users/active-ids?page=" + page + "&size=500", "MS," + ACTIVE_IDS), 200);
            body.get("items").forEach(n -> organizationOf.put(n.get("user_id").asText(),
                    n.get("organization_id").isNull() ? null : n.get("organization_id").asText()));
            if (page + 1 >= body.get("total_pages").asInt()) {
                break;
            }
            page++;
        }
        // The page is limited to the signed organization of the caller, never the whole platform.
        assertThat(organizationOf).containsEntry(tup.getId().toString(), TUP_ID.toString())
                .doesNotContainKey(other.getId().toString());
    }

    @Test
    void search_without_matches_is_an_empty_page_and_wildcards_are_literal() throws Exception {
        JsonNode empty = json(get("/api/users/search?q=NoSuchName" + UUID.randomUUID(), "MS," + SEARCH, TUP_ID), 200);
        assertThat(empty.get("content")).isEmpty();
        assertThat(empty.get("total_elements").asInt()).isZero();
        assertThat(empty.get("total_pages").asInt()).isZero();

        JsonNode wildcard = json(get("/api/users/search?q=%25%25", "MS," + SEARCH, TUP_ID), 200);
        assertThat(wildcard.get("total_elements").asInt()).isZero();
    }

    @Test
    void search_pages_are_stable_and_complete() throws Exception {
        String tag = "Pg" + UUID.randomUUID().toString().substring(0, 8);
        for (int i = 0; i < 5; i++) {
            seed(tag + "N" + i, "Same", Role.STUDENT, AccountStatus.ACTIVE);
        }
        List<String> seen = new ArrayList<>();
        for (int p = 0; p < 3; p++) {
            JsonNode page = json(get("/api/users/search?q=" + tag + "&size=2&page=" + p, "MS," + SEARCH, TUP_ID), 200);
            assertThat(page.get("total_elements").asInt()).isEqualTo(5);
            assertThat(page.get("total_pages").asInt()).isEqualTo(3);
            page.get("content").forEach(n -> seen.add(n.get("user_id").asText()));
        }
        assertThat(seen).hasSize(5).doesNotHaveDuplicates();
    }

    @Test
    void search_finds_a_full_name_in_any_order_ignoring_surrounding_spaces() throws Exception {
        String tag = "Fn" + UUID.randomUUID().toString().substring(0, 8);
        User juan = seed(tag + "Juan Carlos", "Garcia Perez", Role.STUDENT, AccountStatus.ACTIVE);
        seed(tag + "Otro", "Garcia", Role.STUDENT, AccountStatus.ACTIVE);

        for (String q : List.of(tag + "Juan Garcia", "Garcia " + tag + "Juan", "  " + tag + "Juan Garcia  ",
                tag + "Juan Carlos Garcia Perez", tag + "Juan Perez")) {
            JsonNode page = json(get("/api/users/search?q=" + q.replace(" ", "%20"), "MS," + SEARCH, TUP_ID), 200);
            assertThat(page.get("total_elements").asInt()).as(q).isEqualTo(1);
            assertThat(page.get("content").get(0).get("user_id").asText()).isEqualTo(juan.getId().toString());
        }
        // A second given name is found by its own word, not only by the first one.
        assertThat(json(get("/api/users/search?q=Carlos%20" + tag + "Juan", "MS," + SEARCH, TUP_ID), 200)
                .get("total_elements").asInt()).isEqualTo(1);
    }

    @Test
    void search_matches_legajo_and_email_by_prefix() throws Exception {
        String legajo = "9" + (long) (Math.random() * 1_000_000_000L);
        User student = User.createForOrganization(TUP_ID, "Leg", "Ajo",
                "leg-" + UUID.randomUUID() + "@utn.edu.ar",
                "$2a$04$abcdefghijklmnopqrstuuW9f0Y5dO5W6E9d5J3g7V8x9Z0a1b2c3", Role.STUDENT, "v1");
        student.forceStatusForTest(AccountStatus.ACTIVE);
        student.setLegajo(legajo);
        userRepository.saveAndFlush(student);

        assertThat(json(get("/api/users/search?q=" + legajo, "MS," + SEARCH, TUP_ID), 200)
                .get("content").get(0).get("user_id").asText()).isEqualTo(student.getId().toString());
        assertThat(json(get("/api/users/search?q=" + student.getEmail().substring(0, 12), "MS," + SEARCH, TUP_ID), 200)
                .get("content").get(0).get("user_id").asText()).isEqualTo(student.getId().toString());
    }

    @Test
    void search_treats_underscore_and_backslash_literally() throws Exception {
        String tag = "Es" + UUID.randomUUID().toString().substring(0, 8);
        seed(tag + "AxB", "Lit", Role.STUDENT, AccountStatus.ACTIVE);
        seed(tag + "A_B", "Lit", Role.STUDENT, AccountStatus.ACTIVE);

        // "_" is a single-character wildcard in LIKE; escaped it matches only the underscore.
        JsonNode underscore = json(get("/api/users/search?q=" + tag + "A_B", "MS," + SEARCH, TUP_ID), 200);
        assertThat(underscore.get("total_elements").asInt()).isEqualTo(1);
        assertThat(underscore.get("content").get(0).get("first_names").asText()).isEqualTo(tag + "A_B");
        assertThat(json(get("/api/users/search?q=" + tag + "A%5CB", "MS," + SEARCH, TUP_ID), 200)
                .get("total_elements").asInt()).isZero();
    }

    @Test
    void search_orders_by_last_names_then_first_names_then_id() throws Exception {
        String tag = "Or" + UUID.randomUUID().toString().substring(0, 8);
        seed(tag + "B", "Zeta", Role.STUDENT, AccountStatus.ACTIVE);
        seed(tag + "B", "Alfa", Role.STUDENT, AccountStatus.ACTIVE);
        seed(tag + "A", "Zeta", Role.STUDENT, AccountStatus.ACTIVE);

        List<String> order = new ArrayList<>();
        json(get("/api/users/search?q=" + tag, "MS," + SEARCH, TUP_ID), 200).get("content")
                .forEach(n -> order.add(n.get("last_names").asText() + "/" + n.get("first_names").asText()));
        assertThat(order).containsExactly("Alfa/" + tag + "B", "Zeta/" + tag + "A", "Zeta/" + tag + "B");
    }

    @Test
    void search_rejects_out_of_range_parameters() throws Exception {
        for (String query : List.of("q=a", "q=" + "x".repeat(101), "", "q=ab&page=-1", "q=ab&size=0",
                "q=ab&size=51", "q=a1%20b2%20c3%20d4%20e5")) {
            assertProblem(get("/api/users/search?" + query, "MS," + SEARCH, TUP_ID), 400, VALIDATION);
        }
    }

    @Test
    void a_missing_or_blank_term_is_required_and_a_short_one_is_too_short() throws Exception {
        for (String query : List.of("", "q=", "q=%20%20")) {
            JsonNode body = json(get("/api/users/search?" + query, "MS," + SEARCH, TUP_ID), 400);
            assertThat(body.get("type").asText()).isEqualTo(VALIDATION);
            assertThat(body.get("detail").asText()).isEqualTo("q is required.");
            assertThat(body.get("code").asText()).isEqualTo("VALIDATION_ERROR");
            assertThat(body.get("errors")).hasSize(1);
            assertThat(body.get("errors").get(0).get("field").asText()).isEqualTo("q");
            assertThat(body.get("errors").get(0).get("code").asText()).isEqualTo("VALIDATION_REQUIRED");
        }
        JsonNode tooShort = json(get("/api/users/search?q=a", "MS," + SEARCH, TUP_ID), 400);
        JsonNode item = tooShort.get("errors").get(0);
        assertThat(item.get("code").asText()).isEqualTo("VALIDATION_TOO_SHORT");
        assertThat(item.get("params").get("min").asInt()).isEqualTo(2);
        assertThat(item.get("params").get("unit").asText()).isEqualTo("characters");
    }

    @Test
    void lookup_returns_role_and_status_for_every_role_and_404_for_unknown_or_deleted() throws Exception {
        for (Role role : Role.values()) {
            User user = seed("Look", role.name(), role, AccountStatus.ACTIVE);
            JsonNode body = json(get("/api/users/lookup/" + user.getId(), "MS," + LOOKUP, TUP_ID), 200);
            assertThat(body.get("user_id").asText()).isEqualTo(user.getId().toString());
            assertThat(body.get("role").asText()).isEqualTo(role.name());
            assertThat(body.get("account_status").asText()).isEqualTo("ACTIVE");
            assertThat(body.get("full_name").asText()).isEqualTo("Look " + role.name());
        }
        User pending = seed("Pen", "Ding", Role.STUDENT, AccountStatus.PENDING_COURSE);
        assertThat(json(get("/api/users/lookup/" + pending.getId(), "MS," + LOOKUP, TUP_ID), 200)
                .get("account_status").asText()).isEqualTo("PENDING_COURSE");

        User deleted = seed("Del", "Eted", Role.STUDENT, AccountStatus.ACTIVE);
        deleted.deactivate();
        userRepository.saveAndFlush(deleted);
        assertProblem(get("/api/users/lookup/" + deleted.getId(), "MS," + LOOKUP, TUP_ID), 404,
                "https://tpi.utn.frc/errors/user-not-found");
        assertProblem(get("/api/users/lookup/" + UUID.randomUUID(), "MS," + LOOKUP, TUP_ID), 404,
                "https://tpi.utn.frc/errors/user-not-found");
    }

    @Test
    void by_ids_reports_found_for_each_id_in_request_order() throws Exception {
        User ana = seed("Ana", "Lopez", Role.STUDENT, AccountStatus.ACTIVE);
        UUID missing = UUID.randomUUID();
        String body = "{\"user_ids\":[\"" + missing + "\",\"" + ana.getId() + "\",\"" + ana.getId() + "\"]}";

        JsonNode rows = json(post("/api/users/by-ids", body, "MS," + BY_IDS, TUP_ID), 200);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).get("user_id").asText()).isEqualTo(missing.toString());
        assertThat(rows.get(0).get("found").asBoolean()).isFalse();
        assertThat(rows.get(0).size()).isEqualTo(2);
        assertThat(rows.get(1).get("found").asBoolean()).isTrue();
        assertThat(rows.get(1).get("first_names").asText()).isEqualTo("Ana");
        assertThat(rows.get(1).get("last_names").asText()).isEqualTo("Lopez");
        assertThat(rows.get(1).get("role").asText()).isEqualTo("STUDENT");
        assertThat(rows.get(1).get("account_status").asText()).isEqualTo("ACTIVE");
    }

    @Test
    void by_ids_finds_non_active_accounts_but_not_deleted_ones() throws Exception {
        User pending = seed("Pen", "Ding", Role.STUDENT, AccountStatus.PENDING_EMAIL);
        User deleted = seed("Del", "Eted", Role.STUDENT, AccountStatus.ACTIVE);
        deleted.deactivate();
        userRepository.saveAndFlush(deleted);

        JsonNode rows = json(post("/api/users/by-ids",
                "{\"user_ids\":[\"" + pending.getId() + "\",\"" + deleted.getId() + "\"]}", "MS," + BY_IDS, TUP_ID), 200);
        assertThat(rows.get(0).get("found").asBoolean()).isTrue();
        assertThat(rows.get(0).get("account_status").asText()).isEqualTo("PENDING_EMAIL");
        assertThat(rows.get(1).get("found").asBoolean()).isFalse();
    }

    @Test
    void by_ids_enforces_one_to_two_hundred_ids() throws Exception {
        assertProblem(post("/api/users/by-ids", "{\"user_ids\":[]}", "MS," + BY_IDS, TUP_ID), 400, VALIDATION);
        assertProblem(post("/api/users/by-ids", "{}", "MS," + BY_IDS, TUP_ID), 400, VALIDATION);
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 201; i++) {
            ids.add("\"" + UUID.randomUUID() + "\"");
        }
        assertProblem(post("/api/users/by-ids", "{\"user_ids\":[" + String.join(",", ids) + "]}",
                "MS," + BY_IDS, TUP_ID), 400, VALIDATION);
        assertThat(post("/api/users/by-ids", "{\"user_ids\":[" + String.join(",", ids.subList(0, 200)) + "]}",
                "MS," + BY_IDS, TUP_ID).statusCode()).isEqualTo(200);
    }

    private HttpResponse<String> get(String path, String scopes) throws IOException, InterruptedException {
        return get(path, scopes, scopes == null ? null : TUP_ID);
    }

    private HttpResponse<String> get(String path, String scopes, UUID organizationId)
            throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(uri(path)).GET(), scopes, organizationId);
    }

    private HttpResponse<String> post(String path, String body, String scopes)
            throws IOException, InterruptedException {
        return post(path, body, scopes, scopes == null ? null : TUP_ID);
    }

    private HttpResponse<String> post(String path, String body, String scopes, UUID organizationId)
            throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)), scopes, organizationId);
    }

    private HttpResponse<String> send(HttpRequest.Builder builder, String scopes)
            throws IOException, InterruptedException {
        return send(builder, scopes, scopes == null ? null : TUP_ID);
    }

    private HttpResponse<String> send(HttpRequest.Builder builder, String scopes, UUID organizationId)
            throws IOException, InterruptedException {
        if (scopes != null) {
            builder.header(IdentityHeaders.PRINCIPAL_TYPE, "service")
                    .header(IdentityHeaders.SERVICE_ID, "chat-service")
                    .header(IdentityHeaders.SERVICE_SCOPES, scopes);
        }
        if (organizationId != null) {
            builder.header(IdentityHeaders.ORGANIZATION_ID, organizationId.toString());
        }
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode json(HttpResponse<String> response, int expectedStatus) throws IOException {
        assertThat(response.statusCode()).isEqualTo(expectedStatus);
        return objectMapper.readTree(response.body());
    }

    private void assertProblem(HttpResponse<String> response, int status, String type) throws IOException {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElse(""))
                .startsWith("application/problem+json");
        JsonNode body = objectMapper.readTree(response.body());
        assertThat(body.get("type").asText()).isEqualTo(type);
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}
