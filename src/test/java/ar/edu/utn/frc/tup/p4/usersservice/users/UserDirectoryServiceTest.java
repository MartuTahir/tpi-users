package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.UserDirectoryService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Validation and term handling that never reach the database. */
class UserDirectoryServiceTest {

    private static final java.util.UUID ORGANIZATION_ID =
            java.util.UUID.fromString("00000000-0000-4000-8000-000000000001");

    /** Validation runs before the repository is used, so none is needed. */
    private final UserDirectoryService service = new UserDirectoryService(null);

    @ParameterizedTest
    @ValueSource(strings = {"a", " a ", "   a   "})
    void a_term_shorter_than_two_characters_once_trimmed_is_rejected(String query) {
        assertThatThrownBy(() -> service.search(query, 0, 20, ORGANIZATION_ID))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("q must be 2..100 characters");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "   "})
    void a_blank_term_is_required(String query) {
        assertThatThrownBy(() -> service.search(query, 0, 20, ORGANIZATION_ID))
                .isInstanceOf(ApiException.class)
                .hasMessage("q is required.");
    }

    @Test
    void a_null_or_over_long_term_is_rejected() {
        assertThatThrownBy(() -> service.search(null, 0, 20, ORGANIZATION_ID)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.search("x".repeat(101), 0, 20, ORGANIZATION_ID)).isInstanceOf(ApiException.class);
    }

    @Test
    void page_and_size_are_range_checked() {
        assertThatThrownBy(() -> service.search("ab", -1, 20, ORGANIZATION_ID)).hasMessageContaining("page");
        assertThatThrownBy(() -> service.search("ab", 0, 0, ORGANIZATION_ID)).hasMessageContaining("size");
        assertThatThrownBy(() -> service.search("ab", 0, 51, ORGANIZATION_ID)).hasMessageContaining("size");
    }

    @Test
    void active_ids_page_and_size_are_range_checked() {
        assertThatThrownBy(() -> service.activeIds(-1, 100)).hasMessageContaining("page");
        assertThatThrownBy(() -> service.activeIds(0, 0)).hasMessageContaining("size");
        assertThatThrownBy(() -> service.activeIds(0, 501)).hasMessageContaining("size");
    }

    @Test
    void more_than_four_words_is_rejected() {
        assertThatThrownBy(() -> service.search("a1 b2 c3 d4 e5", 0, 20, ORGANIZATION_ID))
                .hasMessageContaining("at most 4 words");
    }

    @Test
    void like_wildcards_and_the_escape_character_are_escaped() {
        assertThat(UserDirectoryService.escapeLike("a_b%c\\d")).isEqualTo("a\\_b\\%c\\\\d");
        assertThat(UserDirectoryService.escapeLike("plain")).isEqualTo("plain");
    }

    @Test
    void words_split_on_any_run_of_whitespace() {
        assertThat(UserDirectoryService.words("Ana  L\tLopez")).isEqualTo(List.of("Ana", "L", "Lopez"));
        assertThat(UserDirectoryService.words("Ana")).isEqualTo(List.of("Ana"));
    }

    @Test
    void search_without_an_organization_is_rejected_as_access_denied() {
        assertThatThrownBy(() -> service.search("ana", 0, 20, null))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ApiException.accessDenied().getType()));
    }

    @Test
    void lookup_without_an_organization_is_rejected_as_access_denied() {
        assertThatThrownBy(() -> service.lookup(java.util.UUID.randomUUID(), null))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ApiException.accessDenied().getType()));
    }

    @Test
    void byIds_without_an_organization_is_rejected_as_access_denied() {
        assertThatThrownBy(() -> service.byIds(List.of(java.util.UUID.randomUUID()), null))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getType())
                        .isEqualTo(ApiException.accessDenied().getType()));
    }
}
