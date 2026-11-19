package ar.edu.utn.frc.tup.p4.usersservice.users.permissions;

import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.migration.Context;
import org.flywaydb.core.api.migration.JavaMigration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Migration V216: makes pack names unique before the index that keeps them
 * so. A custom pack that repeats an older live name, or the name a system pack
 * shows, takes the first free {@code Name (n)}; the oldest pack keeps the
 * name. A free name depends on every other pack of the scope, so it is
 * searched here instead of being computed by one SQL statement. A Spring bean,
 * so Flyway finds it the same way inside the packaged jar.
 */
// It keeps no state, so the default constructor is enough.
@SuppressWarnings("PMD.AtLeastOneConstructor")
@Component
public final class UniquePackNamesMigration implements JavaMigration {

    /** Migration log. */
    private static final Logger LOG = LoggerFactory.getLogger(UniquePackNamesMigration.class);

    /** Version of this migration. */
    private static final MigrationVersion VERSION = MigrationVersion.fromVersion("216");

    /** Longest pack name. */
    private static final int NAME_LENGTH = 120;

    /** The first suffix, since the oldest pack is number one. */
    private static final int FIRST_NUMBER = 2;

    /** The packs an organization or platform built, oldest first. */
    private static final String CUSTOM_PACKS = "SELECT id, name, holder_kind FROM permission_packs "
            + "WHERE kind = 'CUSTOM' AND deleted_at IS NULL ORDER BY created_at, id";

    /** The live packs a pack can see: its scope and the shared ones it may hold. */
    private static final String VISIBLE = "other.deleted_at IS NULL AND other.id <> pack.id "
            + "AND (other.scope_key = pack.scope_key "
            + "OR (other.organization_id IS NULL AND other.holder_kind = pack.holder_kind)) ";

    /** Whether a system pack or an older pack already has this name. */
    private static final String REPEATED = "SELECT COUNT(*) FROM permission_packs other "
            + "JOIN permission_packs pack ON pack.id = ? WHERE " + VISIBLE + "AND other.name = pack.name "
            + "AND (other.kind = 'SYSTEM' OR (other.created_at, other.id) < (pack.created_at, pack.id))";

    /** Whether any pack already has the name a pack would take. */
    private static final String TAKEN = "SELECT COUNT(*) FROM permission_packs other "
            + "JOIN permission_packs pack ON pack.id = ? WHERE " + VISIBLE + "AND other.name = ?";

    /** Gives a pack its new name. */
    private static final String UPDATE_NAME = "UPDATE permission_packs SET name = ?, updated_at = UTC_TIMESTAMP(6) "
            + "WHERE id = ?";

    /** The rule the keys already follow, now for the names. */
    private static final String ADD_INDEX = "ALTER TABLE permission_packs "
            + "ADD COLUMN active_name VARCHAR(120) GENERATED ALWAYS AS (IF(deleted_at IS NULL, name, NULL)) STORED, "
            + "ADD UNIQUE KEY uq_permission_packs_active_name (scope_key, active_name)";

    /**
     * A custom pack as the migration needs it.
     *
     * @param id pack identifier
     * @param name its name before the migration
     * @param holder kind of account that may hold it
     */
    private record Pack(String id, String name, AccountKind holder) { }

    @Override
    public MigrationVersion getVersion() {
        return VERSION;
    }

    @Override
    public String getDescription() {
        return "unique permission pack names";
    }

    @Override
    public Integer getChecksum() {
        return null;
    }

    @Override
    public boolean canExecuteInTransaction() {
        return true;
    }

    @Override
    public void migrate(Context context) throws SQLException {
        apply(context.getConnection());
    }

    /**
     * Renames what has to change and builds the index.
     *
     * @param connection connection to the database being migrated
     * @throws SQLException when a statement fails
     */
    public void apply(Connection connection) throws SQLException {
        for (Pack pack : customPacks(connection)) {
            if (FactoryPack.isDisplayName(pack.name(), pack.holder()) || isRepeated(connection, pack)) {
                rename(connection, pack);
            }
        }
        try (Statement statement = connection.createStatement()) {
            statement.execute(ADD_INDEX);
        }
    }

    private static List<Pack> customPacks(Connection connection) throws SQLException {
        List<Pack> packs = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(CUSTOM_PACKS)) {
            while (rows.next()) {
                packs.add(new Pack(rows.getString("id"), rows.getString("name"),
                        AccountKind.valueOf(rows.getString("holder_kind"))));
            }
        }
        return packs;
    }

    private static boolean isRepeated(Connection connection, Pack pack) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement(REPEATED)) {
            query.setString(1, pack.id());
            return hasRows(query);
        }
    }

    private static void rename(Connection connection, Pack pack) throws SQLException {
        int number = FIRST_NUMBER;
        String name = numbered(pack.name(), number);
        while (FactoryPack.isDisplayName(name, pack.holder()) || isTaken(connection, pack, name)) {
            number++;
            name = numbered(pack.name(), number);
        }
        try (PreparedStatement update = connection.prepareStatement(UPDATE_NAME)) {
            update.setString(1, name);
            update.setString(2, pack.id());
            update.executeUpdate();
        }
        LOG.warn("V216 renamed pack {} from '{}' to '{}'", pack.id(), pack.name(), name);
    }

    private static boolean isTaken(Connection connection, Pack pack, String name) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement(TAKEN)) {
            query.setString(1, pack.id());
            query.setString(2, name);
            return hasRows(query);
        }
    }

    private static boolean hasRows(PreparedStatement countQuery) throws SQLException {
        try (ResultSet count = countQuery.executeQuery()) {
            return count.next() && count.getInt(1) > 0;
        }
    }

    // The suffix takes room from the name; the column counts characters.
    private static String numbered(String name, int number) {
        String suffix = " (" + number + ")";
        int kept = Math.min(name.codePointCount(0, name.length()), NAME_LENGTH - suffix.length());
        return name.substring(0, name.offsetByCodePoints(0, kept)).stripTrailing() + suffix;
    }
}
