package ar.edu.utn.frc.tup.p4.usersservice.users.notes;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.notes.NotesCacheFilter;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.UUID;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class NotesControllerIT extends AbstractIntegrationTest {
    private static final java.util.UUID TUP_ID = java.util.UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final String BASE = "/api/users/notes";
    // Global author discovery needs its own committed fixtures, not other suites' accounts.
    // Like the shared integration containers, this database lives until JVM/Ryuk cleanup.
    @ServiceConnection
    private static final MySQLContainer<?> NOTES_MYSQL = new MySQLContainer<>(DockerImageName.parse("mysql:8.4"))
            .withDatabaseName("notes")
            .withTmpFs(java.util.Map.of("/var/lib/mysql", "rw"))
            .withStartupTimeout(java.time.Duration.ofMinutes(3))
            .withCommand("--character-set-server=utf8mb4", "--collation-server=utf8mb4_0900_ai_ci",
                    "--default-time-zone=+00:00", "--log-bin-trust-function-creators=1");

    static {
        NOTES_MYSQL.start();
    }

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository users;
    @Autowired private ObjectMapper mapper;
    @Autowired private StringRedisTemplate redis;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean(NotesCacheFilter.class)).apply(springSecurity()).build();
    }

    @Test
    void generatedContractMatchesNotesWireBodiesAndNoContentDeletion() throws Exception {
        String body = mvc.perform(get("/api/users/public/v3/api-docs"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var spec = mapper.readTree(body);
        var paths = spec.path("paths");
        var feed = paths.path(BASE).path("get").path("responses");
        var publish = paths.path(BASE + "/me").path("put").path("responses");
        var deletion = paths.path(BASE + "/me/{noteId}").path("delete").path("responses");
        String feedRef = feed.path("200").path("content").path("application/json")
                .path("schema").path("$ref").asString();
        assertThat(spec.at(feedRef.replace("#", "")).path("properties").has("visibility_partial")).isTrue();
        String noteRef = publish.path("200").path("content").path("application/json")
                .path("schema").path("$ref").asString();
        assertThat(spec.at(noteRef.replace("#", "")).path("properties").has("expires_at")).isTrue();
        assertThat(deletion.has("204")).isTrue();
        assertThat(deletion.has("200")).isFalse();
        assertThat(deletion.path("204").has("content")).isFalse();
        for (var responses : java.util.List.of(feed, publish, deletion)) {
            assertThat(responses.path("429").path("headers").has("Retry-After")).isTrue();
            assertThat(responses.path("503").path("content").has("application/problem+json")).isTrue();
            assertThat(responses.path("403").path("content").has("application/problem+json")).isTrue();
        }
    }

    @Test
    void fullOwnLifecycleUsesTrustedPersonAndStaleDeletePreservesReplacement() throws Exception {
        UUID owner = account(AccountStatus.ACTIVE);
        String first = publish(owner, "first");
        String second = publish(owner, "second");
        mvc.perform(person(delete(BASE + "/me/" + first), owner))
                .andExpect(status().isNoContent()).andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(person(get(BASE), owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.notes.length()").value(1))
                .andExpect(jsonPath("$.notes[0].id").value(second))
                .andExpect(jsonPath("$.notes[0].author_id").value(owner.toString()))
                .andExpect(jsonPath("$.notes[0].text").value("second"))
                .andExpect(jsonPath("$.notes[0].email").doesNotExist())
                .andExpect(jsonPath("$.visibility_partial").value(false))
                .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(person(delete(BASE + "/me/" + second), owner)).andExpect(status().isNoContent());
        mvc.perform(person(delete(BASE + "/me/" + second), owner)).andExpect(status().isNoContent());
        mvc.perform(person(get(BASE), owner)).andExpect(jsonPath("$.notes").isEmpty());
    }

    @Test
    void absentIdentityAndServiceCannotAccessNotesAndErrorsArePrivateProblems() throws Exception {
        mvc.perform(get(BASE).servletPath(BASE)).andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value(ErrorTypes.NOT_AUTHENTICATED.toString()))
                .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get(BASE).servletPath(BASE).header("X-Principal-Type", "service").header("X-Organization-Id", TUP_ID.toString())
                        .header("X-Service-Id", "course-service").header("X-Service-Scopes", "users.profile.read"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(ErrorTypes.ACCESS_DENIED.toString()))
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void cannotDeleteAnotherPersonsNoteEvenWithItsActualId() throws Exception {
        UUID victim = account(AccountStatus.ACTIVE);
        UUID attacker = account(AccountStatus.ACTIVE);
        String id = publish(victim, "private owner");
        mvc.perform(person(delete(BASE + "/me/" + id), attacker)).andExpect(status().isNoContent());
        mvc.perform(person(get(BASE), victim)).andExpect(jsonPath("$.notes[0].id").value(id));
    }

    @Test
    void invalidInputAndInactiveAccountsUseTypedProblemsWithoutCaching() throws Exception {
        UUID owner = account(AccountStatus.ACTIVE);
        mvc.perform(person(put(BASE + "/me"), owner).contentType("application/json").content("{\"text\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()))
                .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(person(delete(BASE + "/me/not-a-uuid"), owner)).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(person(get(BASE), account(AccountStatus.PENDING_COURSE))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(ErrorTypes.PENDING_ACCOUNT.toString()));
    }

    @Test
    void overBudgetWritesReturn429RetryAfterAndNoStore() throws Exception {
        UUID owner = account(AccountStatus.ACTIVE);
        for (int i = 0; i < 10; i++) {
            publish(owner, "replacement");
        }
        mvc.perform(person(put(BASE + "/me"), owner).contentType("application/json").content("{\"text\":\"limit\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    @Test
    void unreadableStorageReturnsTyped503AndNoPrivatePayload() throws Exception {
        UUID owner = account(AccountStatus.ACTIVE);
        redis.opsForValue().set("notes:v1:author:" + owner, "invalid", java.time.Duration.ofMinutes(1));
        mvc.perform(person(get(BASE), owner)).andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.type").value(ErrorTypes.NOTES_UNAVAILABLE.toString()))
                .andExpect(jsonPath("$.code").value("USERS_NOTES_UNAVAILABLE"))
                .andExpect(jsonPath("$.text").doesNotExist())
                .andExpect(header().string("Cache-Control", "no-store"));
        redis.delete("notes:v1:author:" + owner);
    }

    @Test
    void administratorDiscoversAllRolesAndFiltersWithBoundedServerCursors() throws Exception {
        UUID admin = account(AccountStatus.ACTIVE, Role.ADMIN);
        Set<String> expected = new HashSet<>();
        String own = publish(admin, "own");
        expected.add(own);
        for (Role role : Role.values()) {
            expected.add(publish(account(AccountStatus.ACTIVE, role), role.name()));
        }
        for (int index = 0; index < 23; index++) {
            expected.add(publish(account(AccountStatus.ACTIVE, Role.PROFESSOR), "professor"));
        }
        UUID inactiveId = account(AccountStatus.ACTIVE, Role.PROFESSOR);
        String inactiveNote = publish(inactiveId, "inactive");
        User inactive = users.findById(inactiveId).orElseThrow();
        inactive.forceStatusForTest(AccountStatus.PENDING_COURSE);
        users.saveAndFlush(inactive);
        assertThat(discover(admin, "ALL")).containsAll(expected).doesNotContain(inactiveNote);
        Set<String> professors = discover(admin, "PROFESSOR");
        assertThat(professors).hasSizeGreaterThanOrEqualTo(24);
        assertThat(discover(admin, "ADMIN")).contains(own);
    }

    @Test
    void administratorAuthorityComesFromDatabaseAndAcademicReadsCannotUseAdminParameters() throws Exception {
        UUID student = account(AccountStatus.ACTIVE);
        mvc.perform(person(get(BASE).param("author_role", "ALL"), student).header("X-User-Roles", "ADMIN"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(ErrorTypes.ACCESS_DENIED.toString()))
                .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(person(get(BASE).param("after", UUID.randomUUID().toString()), student))
                .andExpect(status().isForbidden());
        UUID admin = account(AccountStatus.ACTIVE, Role.ADMIN);
        mvc.perform(person(get(BASE).param("author_role", "UNKNOWN"), admin))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.type").value(ErrorTypes.VALIDATION.toString()));
        mvc.perform(person(get(BASE).param("cohort_id", UUID.randomUUID().toString()), admin))
                .andExpect(status().isBadRequest());
    }

    private Set<String> discover(UUID admin, String role) throws Exception {
        Set<String> result = new HashSet<>();
        String cursor = null;
        int windows = 0;
        do {
            MockHttpServletRequestBuilder request = get(BASE).param("author_role", role);
            if (cursor != null) {
                request.param("after", cursor);
            }
            String body = mvc.perform(person(request, admin)).andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andReturn().getResponse().getContentAsString();
            var feed = mapper.readTree(body);
            assertThat(feed.path("notes").size()).isLessThanOrEqualTo(21);
            for (var note : feed.path("notes")) {
                if (!admin.toString().equals(note.path("author_id").asString())) {
                    result.add(note.path("id").asString());
                } else if ("ALL".equals(role) || "ADMIN".equals(role)) {
                    result.add(note.path("id").asString());
                }
            }
            for (var author : feed.path("authors")) {
                assertThat(author.has("email")).isFalse();
                if (!"ALL".equals(role)) {
                    assertThat(author.path("role").asString()).isEqualTo(role);
                }
            }
            cursor = feed.path("next_cursor").isNull() ? null : feed.path("next_cursor").asString();
            windows++;
            assertThat(windows).isLessThan(30);
        } while (cursor != null);
        return result;
    }

    private String publish(UUID owner, String text) throws Exception {
        String body = mvc.perform(person(put(BASE + "/me"), owner).contentType("application/json")
                        .content(mapper.writeValueAsString(java.util.Map.of("text", text))))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).path("id").asString();
    }

    private MockHttpServletRequestBuilder person(MockHttpServletRequestBuilder request, UUID id) {
        return request.with(servlet -> {
            servlet.setServletPath(servlet.getRequestURI());
            return servlet;
        }).header("X-Principal-Type", "user").header("X-User-Id", id).header("X-User-Roles", "STUDENT");
    }

    private UUID account(AccountStatus state) {
        return account(state, Role.STUDENT);
    }

    private UUID account(AccountStatus state, Role role) {
        User user = User.create("Notes", "Owner", "notes-" + UUID.randomUUID() + "@utn.edu.ar",
                "not-used-for-login", role, "terms-v1");
        user.forceStatusForTest(state);
        user.completeOnboarding(true);
        user.clearFirstLogin();
        return users.saveAndFlush(user).getId();
    }
}
