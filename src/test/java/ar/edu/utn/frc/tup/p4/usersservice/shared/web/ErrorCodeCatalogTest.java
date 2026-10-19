package ar.edu.utn.frc.tup.p4.usersservice.shared.web;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Keeps {@code docs/ERROR-CODES.md} in sync with {@link UsersErrorCode}.
 *
 * <p>Only the family tables count: the rows between the {@code catalog:begin} and
 * {@code catalog:end} markers. The section shared with the gateway sits outside them,
 * so it may repeat codes without being read as a duplicate; its own rows, between the
 * {@code shared:begin} and {@code shared:end} markers, are checked against the enum too.
 */
class ErrorCodeCatalogTest {

    private static final Path CATALOG = Path.of("docs", "ERROR-CODES.md");

    private static final String BEGIN_MARKER = "<!-- catalog:begin -->";

    private static final String END_MARKER = "<!-- catalog:end -->";

    private static final String SHARED_BEGIN_MARKER = "<!-- shared:begin -->";

    private static final String SHARED_END_MARKER = "<!-- shared:end -->";

    /** The same three cells, but the type cell may carry text after the first slug (variants). */
    private static final Pattern SHARED_ROW = Pattern.compile(
            "^\\|\\s*`([A-Z][A-Z0-9_]*)`\\s*\\|\\s*(\\d{3})\\s*\\|\\s*`([a-z0-9-]+)`");

    /** {@code | `CODE` | 400 | `slug` | ...}: code, HTTP status and type slug are the first three cells. */
    private static final Pattern ROW = Pattern.compile(
            "^\\|\\s*`([A-Z][A-Z0-9_]*)`\\s*\\|\\s*(\\d{3})\\b[^|]*\\|\\s*`([a-z0-9-]+)`\\s*\\|");

    private static final String FIX_HINT = " Edit docs/ERROR-CODES.md (family tables between the catalog markers).";

    /** Every parsed row, in file order, so a duplicate stays visible. */
    private static List<Row> rows;

    /** The rows of the table of codes shared with the gateway. */
    private static List<Row> sharedRows;

    @BeforeAll
    static void readTheCatalog() throws IOException {
        String text = Files.readString(CATALOG, StandardCharsets.UTF_8);
        int begin = text.indexOf(BEGIN_MARKER);
        int end = text.indexOf(END_MARKER);
        assertThat(begin).as("the catalog must contain %s", BEGIN_MARKER).isNotNegative();
        assertThat(end).as("the catalog must contain %s after the begin marker", END_MARKER).isGreaterThan(begin);

        rows = new ArrayList<>();
        for (String line : text.substring(begin, end).split("\\R")) {
            Matcher match = ROW.matcher(line);
            if (match.find()) {
                rows.add(new Row(match.group(1), Integer.parseInt(match.group(2)), match.group(3)));
            }
        }

        int sharedBegin = text.indexOf(SHARED_BEGIN_MARKER);
        int sharedEnd = text.indexOf(SHARED_END_MARKER);
        assertThat(sharedBegin).as("the catalog must contain %s", SHARED_BEGIN_MARKER).isNotNegative();
        assertThat(sharedEnd).as("the catalog must contain %s after the begin marker", SHARED_END_MARKER)
                .isGreaterThan(sharedBegin);

        sharedRows = new ArrayList<>();
        for (String line : text.substring(sharedBegin, sharedEnd).split("\\R")) {
            Matcher match = SHARED_ROW.matcher(line);
            if (match.find()) {
                sharedRows.add(new Row(match.group(1), Integer.parseInt(match.group(2)), match.group(3)));
            }
        }
    }

    @Test
    void every_users_error_code_is_documented_with_its_status_and_type() {
        Map<String, Row> documented = new LinkedHashMap<>();
        rows.forEach(row -> documented.putIfAbsent(row.code(), row));

        List<String> problems = new ArrayList<>();
        for (UsersErrorCode code : UsersErrorCode.values()) {
            Row row = documented.get(code.name());
            if (row == null) {
                problems.add(code.name() + " is missing from the catalog: add a row for it.");
                continue;
            }
            if (row.status() != code.defaultStatus().value()) {
                problems.add(code.name() + " is documented with HTTP " + row.status() + " but its status is "
                        + code.defaultStatus().value() + ": fix the HTTP column.");
            }
            String slug = slugOf(code.type());
            if (!row.slug().equals(slug)) {
                problems.add(code.name() + " is documented with type '" + row.slug() + "' but its type is '"
                        + slug + "': fix the type column.");
            }
        }

        assertThat(problems).as("catalog rows that do not match UsersErrorCode." + FIX_HINT).isEmpty();
    }

    @Test
    void the_catalog_documents_no_code_that_no_longer_exists() {
        Set<String> existing = new LinkedHashSet<>();
        Arrays.stream(UsersErrorCode.values()).forEach(code -> existing.add(code.name()));

        List<String> unknown = rows.stream().map(Row::code).filter(code -> !existing.contains(code)).distinct().toList();

        assertThat(unknown).as("codes in the catalog that are not in UsersErrorCode: remove or rename those rows."
                + FIX_HINT).isEmpty();
    }

    @Test
    void no_code_is_documented_twice_in_the_family_tables() {
        Set<String> seen = new LinkedHashSet<>();
        Set<String> repeated = new LinkedHashSet<>();
        for (Row row : rows) {
            if (!seen.add(row.code())) {
                repeated.add(row.code());
            }
        }

        assertThat(repeated).as("codes with more than one row in the family tables: keep a single row."
                + FIX_HINT).isEmpty();
    }

    @Test
    void the_codes_shared_with_the_gateway_match_users_error_code() {
        // The gateway copies this table into SharedErrorCodesContractTest: if a shared
        // code is renamed or changes status or type here, update the table AND that list.
        List<String> problems = new ArrayList<>();
        for (Row row : sharedRows) {
            UsersErrorCode code = Arrays.stream(UsersErrorCode.values())
                    .filter(candidate -> candidate.name().equals(row.code())).findFirst().orElse(null);
            if (code == null) {
                problems.add(row.code() + " is listed as shared with the gateway but is not in UsersErrorCode.");
                continue;
            }
            if (row.status() != code.defaultStatus().value()) {
                problems.add(row.code() + " is shared with HTTP " + row.status() + " but its status is "
                        + code.defaultStatus().value() + ".");
            }
            if (!row.slug().equals(slugOf(code.type()))) {
                problems.add(row.code() + " is shared with users type '" + row.slug() + "' but its type is '"
                        + slugOf(code.type()) + "'.");
            }
        }

        assertThat(sharedRows).as("no row was parsed between the shared markers: did the table format change?")
                .isNotEmpty();
        assertThat(problems).as("shared-with-the-gateway rows that do not match UsersErrorCode: fix the table "
                + "in docs/ERROR-CODES.md and the gateway's SharedErrorCodesContractTest.").isEmpty();
    }

    @Test
    void the_catalog_has_rows_to_check() {
        assertThat(rows).as("no catalog row was parsed between the markers: did the table format change?"
                + FIX_HINT).isNotEmpty();
    }

    private static String slugOf(URI type) {
        String path = type.toString();
        return path.substring(path.lastIndexOf('/') + 1);
    }

    private record Row(String code, int status, String slug) { }
}
