package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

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
    void a_field_without_a_direction_is_ascending() {
        assertThat(AuditSort.parse("actor")).isEqualTo(new AuditSort(AuditSortField.ACTOR, true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"nope", "ACTOR,asc", "updatedAt,desc", ",asc",
        "actor,sideways", "actor,", "actor,asc,entity", "actor,asc,desc"})
    void an_unknown_field_or_direction_is_a_validation_error_never_ignored(String raw) {
        assertThatThrownBy(() -> AuditSort.parse(raw))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("sort");
    }
}
