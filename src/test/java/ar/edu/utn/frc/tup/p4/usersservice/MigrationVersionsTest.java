package ar.edu.utn.frc.tup.p4.usersservice;

import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Flyway refuses to start when two migrations share a version, and two branches that each take the next free
 * number pass their own checks and only collide once both are merged. This runs without a database, so the
 * collision shows up at once.
 */
class MigrationVersionsTest {

    /** Flyway reads V3_1__x.sql as version 3.1, so the number may carry underscore or dot parts. */
    private static final Pattern VERSIONED = Pattern.compile("^V(\\d+(?:[._]\\d+)*)__.+\\.sql$");

    private static List<String> migrationFiles() throws IOException {
        List<String> names = new ArrayList<>();
        for (Resource resource : new PathMatchingResourcePatternResolver().getResources("classpath:db/migration/*.sql")) {
            names.add(resource.getFilename());
        }
        return names;
    }

    @Test
    void every_migration_file_is_named_V_number_double_underscore_description() throws IOException {
        List<String> misnamed = migrationFiles().stream().filter(name -> !VERSIONED.matcher(name).matches()).toList();

        assertThat(misnamed).as("files in db/migration that Flyway would not read as a versioned migration").isEmpty();
    }

    @Test
    void no_two_migrations_share_a_version() throws IOException {
        Map<MigrationVersion, List<String>> byVersion = new TreeMap<>();
        for (String name : migrationFiles()) {
            Matcher matcher = VERSIONED.matcher(name);
            if (matcher.matches()) {
                MigrationVersion version = MigrationVersion.fromVersion(matcher.group(1).replace('_', '.'));
                byVersion.computeIfAbsent(version, key -> new ArrayList<>()).add(name);
            }
        }

        Map<MigrationVersion, List<String>> repeated = new TreeMap<>();
        byVersion.forEach((version, names) -> {
            if (names.size() > 1) {
                repeated.put(version, names);
            }
        });
        assertThat(repeated).as("versions used by more than one migration file").isEmpty();
    }
}
