package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.config.PaginationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.QueryParameters;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.util.LinkedMultiValueMap;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Shared public input contract, including Unicode text and configuration bounds. */
class CollectionQueryContractTest {
    @ParameterizedTest
    @ValueSource(strings = {"\u00a0 Ana\u2003Maria \u00a0", "\tAna\nMaria\r", "Ana   Maria"})
    void unicode_whitespace_is_collapsed_and_trimmed(String raw) {
        assertThat(input(raw).text("q", 200)).isEqualTo("Ana Maria");
    }

    @Test
    void unicode_blank_means_no_filter_and_raw_limits_are_enforced() {
        assertThat(input("\u00a0\u2003").text("q", 200)).isNull();
        assertThatThrownBy(() -> input(" ".repeat(201)).text("q", 200)).isInstanceOf(ApiException.class);
    }

    @Test
    void timestamp_contract_accepts_explicit_utc_and_rejects_equal_bounds() {
        LinkedMultiValueMap<String, String> values = new LinkedMultiValueMap<>();
        values.add("from", "2026-09-01T00:00:00+00:00");
        values.add("to", "2026-09-01T00:00:00Z");
        QueryParameters query = new QueryParameters(values, Set.of("from", "to"));
        assertThat(query.instant("from")).isEqualTo(query.instant("to"));
        assertThatThrownBy(() -> query.range("from", "to")).isInstanceOf(ApiException.class);
    }

    @Test
    void configurable_page_sizes_are_bounded_at_startup() {
        assertThat(new PaginationProperties(8, 50).sizes().defaultSize()).isEqualTo(8);
        assertThatThrownBy(() -> new PaginationProperties(0, 100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PaginationProperties(20, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PaginationProperties(20, 101)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACTIVE,ACTIVE,ACTIVE,ACTIVE,ACTIVE", "PENDING_EMAIL"})
    void category_token_count_and_raw_length_are_bounded(String raw) {
        LinkedMultiValueMap<String, String> values = new LinkedMultiValueMap<>();
        values.add("status", raw.equals("PENDING_EMAIL") ? raw.repeat(22) : raw);
        QueryParameters query = new QueryParameters(values, Set.of("status"));
        assertThatThrownBy(() -> query.categories("status", AccountStatus.class)).isInstanceOf(ApiException.class);
    }

    private QueryParameters input(String raw) {
        LinkedMultiValueMap<String, String> values = new LinkedMultiValueMap<>();
        values.add("q", raw);
        return new QueryParameters(values, Set.of("q"));
    }
}
