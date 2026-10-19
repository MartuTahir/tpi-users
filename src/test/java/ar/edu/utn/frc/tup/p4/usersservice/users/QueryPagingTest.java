package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.QueryPaging;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.QueryParameters;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.DirectoryQuery;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.HistoryQuery;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.RequestQuery;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.WhitelistQuery;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.util.LinkedMultiValueMap;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Parameter-specific validation must report size before evaluating offsets. */
class QueryPagingTest {
    @ParameterizedTest
    @CsvSource({"-1,10,page", "0,0,size", "0,-1,size", "0,101,size", "5,2000000000,size",
            "-1,2000000000,size", "2147483647,100,page", "21474837,100,page"})
    void invalid_bounds_identify_the_responsible_parameter(String page, String size, String parameter) {
        var values = new LinkedMultiValueMap<String, String>();
        values.add("page", page);
        values.add("size", size);
        var input = new QueryParameters(values, Set.of("page", "size"));
        assertThatThrownBy(() -> QueryPaging.page(input, new QueryPaging.Sizes(20, 100), Map.of("createdAt", List.of("createdAt")), "createdAt"))
                .isInstanceOf(ApiException.class).hasMessage("Invalid query parameter: " + parameter + ".");
    }

    @ParameterizedTest
    @CsvSource({"2147483647,1", "21474836,100", "0,100"})
    void largest_supported_offsets_and_sizes_remain_valid(int page, int size) {
        var values = new LinkedMultiValueMap<String, String>();
        values.add("page", Integer.toString(page));
        values.add("size", Integer.toString(size));
        var result = QueryPaging.page(new QueryParameters(values, Set.of("page", "size")),
                new QueryPaging.Sizes(20, 100), Map.of("createdAt", List.of("createdAt")), "createdAt");
        assertThat(result.getOffset()).isEqualTo((long) page * size);
        assertThat(result.getPageSize()).isEqualTo(size);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 9999})
    void ordinary_offsets_do_not_execute_an_additional_count(int page) {
        QueryPaging.preflight(PageRequest.of(page, 100), () -> {
            throw new AssertionError("Ordinary pages must keep their existing query path.");
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {10000, 20000000})
    void deep_page_count_rejects_only_unpopulated_offsets(int page) {
        var request = PageRequest.of(page, 100);
        long offset = request.getOffset();
        QueryPaging.preflight(request, () -> offset + 1);
        for (long count : new long[]{0, offset - 1, offset}) {
            assertThatThrownBy(() -> QueryPaging.preflight(request, () -> count))
                    .isInstanceOf(ApiException.class).hasMessage("Requested page is out of range.");
        }
    }

    @Test
    void each_endpoint_declares_its_original_default_order() {
        var values = new LinkedMultiValueMap<String, String>();
        var sizes = new QueryPaging.Sizes(20, 100);
        var createdOrder = Sort.by(Sort.Direction.DESC, "createdAt", "id");
        assertThat(DirectoryQuery.from(values, Role.ADMIN, sizes).page().getSort()).isEqualTo(createdOrder);
        assertThat(WhitelistQuery.from(values, Role.ADMIN).page().getSort()).isEqualTo(createdOrder);
        assertThat(RequestQuery.page(RequestQuery.input(values, true), sizes).getSort()).isEqualTo(createdOrder);
        assertThat(HistoryQuery.from(values, UUID.randomUUID()).page().getSort())
                .isEqualTo(Sort.by(Sort.Direction.DESC, "loggedInAt", "id"));
    }

    @Test
    void default_is_explicit_even_when_other_timestamp_sorts_exist() {
        var values = new LinkedMultiValueMap<String, String>();
        var sorts = Map.of("createdAt", List.of("createdAt"), "loggedInAt", List.of("loggedInAt"));
        var input = new QueryParameters(values, Set.of("sort", "direction"));
        assertThat(QueryPaging.page(input, QueryPaging.LEGACY_SIZES, sorts, "loggedInAt").getSort())
                .isEqualTo(Sort.by(Sort.Direction.DESC, "loggedInAt", "id"));
        values.add("sort", "createdAt");
        assertThatThrownBy(() -> QueryPaging.page(input, QueryPaging.LEGACY_SIZES, sorts, "missing"))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Default sort key must be allowed.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"asc", "ASC", "desc", "DESC"})
    void explicit_mapping_and_tie_breaker_follow_the_requested_direction(String direction) {
        var values = new LinkedMultiValueMap<String, String>();
        values.add("sort", "name");
        values.add("direction", direction);
        var result = DirectoryQuery.from(values, Role.ADMIN, QueryPaging.LEGACY_SIZES);
        assertThat(result.page().getSort()).isEqualTo(Sort.by(Sort.Direction.fromString(direction), "firstNames", "lastNames", "id"));
    }

    @ParameterizedTest
    @CsvSource({"sort,passwordHash", "direction,sideways"})
    void unreviewed_sort_input_is_rejected(String parameter, String value) {
        var values = new LinkedMultiValueMap<String, String>();
        values.add(parameter, value);
        assertThatThrownBy(() -> DirectoryQuery.from(values, Role.ADMIN, QueryPaging.LEGACY_SIZES))
                .isInstanceOf(ApiException.class).hasMessage("Invalid query parameter: " + parameter + ".");
    }
}
