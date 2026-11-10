package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuditSortTest {

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    void no_sort_is_newest_first(String raw) {
        AuditSort sort = AuditSort.parse(raw);

        assertThat(sort).isEqualTo(AuditSort.NEWEST_FIRST);
        assertThat(sort.isNewestFirst()).isTrue();
    }

    @Test
    void a_field_and_a_direction_are_read() {
        assertThat(AuditSort.parse("actor,asc")).isEqualTo(new AuditSort(AuditSortField.ACTOR, true));
        assertThat(AuditSort.parse("subject,desc")).isEqualTo(new AuditSort(AuditSortField.SUBJECT, false));
        assertThat(AuditSort.parse("action,desc")).isEqualTo(new AuditSort(AuditSortField.ACTION, false));
        assertThat(AuditSort.parse("entity, DESC")).isEqualTo(new AuditSort(AuditSortField.ENTITY, false));
        assertThat(AuditSort.parse("changed_at,asc").isNewestFirst()).isFalse();
        assertThat(AuditSort.parse("changed_at,desc").isNewestFirst()).isTrue();
    }

    @Test
    void neither_the_field_nor_the_direction_minds_the_case() {
        assertThat(AuditSort.parse("ACTOR,asc")).isEqualTo(new AuditSort(AuditSortField.ACTOR, true));
        assertThat(AuditSort.parse("Changed_At,Desc")).isEqualTo(AuditSort.NEWEST_FIRST);
    }

    @Test
    void the_parameter_is_read_once() {
        assertThat(AuditSort.parse((List<String>) null)).isEqualTo(AuditSort.NEWEST_FIRST);
        assertThat(AuditSort.parse(List.of())).isEqualTo(AuditSort.NEWEST_FIRST);
        assertThat(AuditSort.parse(List.of("actor,desc"))).isEqualTo(new AuditSort(AuditSortField.ACTOR, false));
    }

    @Test
    void a_repeated_parameter_is_rejected_even_when_its_parts_would_read_as_one_order() {
        // Joined, these would be `actor,desc` and `changed_at,asc`.
        for (List<String> repeated : List.of(List.of("actor", "desc"), List.of("changed_at", "asc"),
                List.of("actor,asc", "actor,asc"), List.of("actor,asc", ""))) {
            assertThatThrownBy(() -> AuditSort.parse(repeated))
                    .isInstanceOf(ApiException.class)
                    .hasMessageContaining("once");
        }
    }

    @Test
    void a_field_without_a_direction_is_ascending() {
        assertThat(AuditSort.parse("actor")).isEqualTo(new AuditSort(AuditSortField.ACTOR, true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"nope", "updatedAt,desc", ",asc",
        "actor,sideways", "actor,", "actor,asc,entity", "actor,asc,desc"})
    void an_unknown_field_or_direction_is_a_validation_error_never_ignored(String raw) {
        assertThatThrownBy(() -> AuditSort.parse(raw))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("sort");
    }
}
