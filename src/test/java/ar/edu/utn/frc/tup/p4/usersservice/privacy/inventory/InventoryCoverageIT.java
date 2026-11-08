package ar.edu.utn.frc.tup.p4.usersservice.privacy.inventory;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Fails when a table or a column appears in the schema without being
 * classified in {@link UsersDataInventory}: a new personal column cannot reach
 * production without a category and a purpose.
 */
class InventoryCoverageIT extends AbstractIntegrationTest {

    @Autowired JdbcTemplate jdbc;

    private Map<String, Set<String>> schema() {
        Map<String, Set<String>> tables = new TreeMap<>();
        jdbc.query("SELECT table_name, column_name FROM information_schema.columns "
                + "WHERE table_schema = DATABASE()", rs -> {
            tables.computeIfAbsent(rs.getString(1).toLowerCase(java.util.Locale.ROOT),
                    key -> new TreeSet<>()).add(rs.getString(2).toLowerCase(java.util.Locale.ROOT));
        });
        return tables;
    }

    @Test
    void every_table_is_classified() {
        Set<String> unclassified = new TreeSet<>(schema().keySet());
        unclassified.removeAll(UsersDataInventory.entries().keySet());

        assertThat(unclassified).as("tables missing from UsersDataInventory").isEmpty();
    }

    @Test
    void every_column_of_a_personal_table_is_classified() {
        List<String> problems = new ArrayList<>();
        schema().forEach((table, columns) -> {
            var entry = UsersDataInventory.entries().get(table);
            if (entry == null || !entry.isPersonal()) {
                return;
            }
            Set<String> known = new HashSet<>(entry.personal());
            known.addAll(entry.technical());
            known.addAll(UsersDataInventory.GLOBAL_TECHNICAL);
            columns.stream().filter(c -> !known.contains(c))
                    .forEach(c -> problems.add(table + "." + c));
        });

        assertThat(problems).as("unclassified columns").isEmpty();
    }

    @Test
    void the_inventory_does_not_name_columns_that_do_not_exist() {
        List<String> stale = new ArrayList<>();
        Map<String, Set<String>> schema = schema();
        UsersDataInventory.entries().forEach((table, entry) -> {
            Set<String> columns = schema.get(table);
            if (columns == null) {
                stale.add(table + " (table)");
                return;
            }
            entry.personal().stream().filter(c -> !columns.contains(c))
                    .forEach(c -> stale.add(table + "." + c));
            entry.technical().stream().filter(c -> !columns.contains(c))
                    .forEach(c -> stale.add(table + "." + c));
        });

        assertThat(stale).as("inventory entries without a column").isEmpty();
    }

    @Test
    void every_data_key_exists_in_the_catalog() {
        Set<String> catalog = new HashSet<>(jdbc.queryForList(
                "SELECT data_key FROM privacy_data_catalog", String.class));
        Set<String> used = new TreeSet<>();
        UsersDataInventory.entries().values().stream().filter(UsersDataInventory.Entry::isPersonal)
                .forEach(e -> used.add(e.dataKey()));

        used.removeAll(catalog);

        assertThat(used).as("data keys not declared in privacy_data_catalog").isEmpty();
    }

    @Test
    void a_personal_table_with_a_logical_delete_has_a_purge_path() {
        List<String> missing = new ArrayList<>();
        schema().forEach((table, columns) -> {
            var entry = UsersDataInventory.entries().get(table);
            if (entry != null && entry.isPersonal() && columns.contains("deleted_at")
                    && (entry.purgePath() == null || entry.purgePath().isBlank())) {
                missing.add(table);
            }
        });

        assertThat(missing).as("personal tables with deleted_at and no purge path").isEmpty();
    }

    @Test
    void login_history_keeps_its_own_fixed_30_day_term() {
        Map<String, Object> row = jdbc.queryForMap("SELECT term_days, fixed_term, category "
                + "FROM privacy_data_catalog WHERE data_key = 'users.login_history'");

        assertThat(((Number) row.get("term_days")).intValue()).isEqualTo(30);
        assertThat(row.get("fixed_term")).isIn(true, 1, 1L);
        assertThat(row.get("category")).isEqualTo("B");
    }

    /** Tables of category A or B that are erased by dedicated code, not by a plan step. */
    private static final Set<String> OUTSIDE_THE_PLAN = Set.of("users", "outbox_events", "processed_events",
            "staff_invitation_packs", "privacy_elevations_none");

    @Test
    void every_category_a_table_is_in_the_erasure_plan() {
        Map<String, String> categories = new java.util.HashMap<>();
        jdbc.query("SELECT data_key, category FROM privacy_data_catalog",
                rs -> {
                    categories.put(rs.getString(1), rs.getString(2));
                });
        Set<String> planned = new HashSet<>();
        ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.local.ErasurePlan.steps()
                .forEach(step -> planned.add(step.table()));
        List<String> missing = new ArrayList<>();
        UsersDataInventory.entries().values().stream().filter(UsersDataInventory.Entry::isPersonal)
                .filter(entry -> "A".equals(categories.get(entry.dataKey())))
                .filter(entry -> !OUTSIDE_THE_PLAN.contains(entry.table()))
                .filter(entry -> !planned.contains(entry.table()))
                .forEach(entry -> missing.add(entry.table()));

        assertThat(missing).as("category A tables without an erasure step").isEmpty();
    }

    @Test
    void every_step_of_the_plan_names_a_table_and_a_column_that_exist() {
        Map<String, Set<String>> schema = schema();
        List<String> wrong = new ArrayList<>();
        ar.edu.utn.frc.tup.p4.usersservice.privacy.execution.local.ErasurePlan.steps().forEach(step -> {
            Set<String> columns = schema.get(step.table());
            if (columns == null || !columns.contains(step.key())) {
                wrong.add(step.table() + "." + step.key());
            }
        });

        assertThat(wrong).isEmpty();
    }
}
