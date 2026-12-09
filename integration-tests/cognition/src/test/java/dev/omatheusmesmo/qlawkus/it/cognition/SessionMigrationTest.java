package dev.omatheusmesmo.qlawkus.it.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/**
 * Proves V14 is additive: a database already at V13 takes it, gains the two session tables, and the definition
 * of every table that existed before is unchanged.
 */
@QuarkusTest
class SessionMigrationTest {

    @Inject
    DataSource dataSource;

    @Test
    void v14AppliesOnADatabaseAtV13AndChangesNoExistingTable() throws SQLException {
        String schema = "session_probe_" + UUID.randomUUID().toString().replace("-", "");
        try {
            execute("CREATE SCHEMA " + schema);
            migrate(schema, "13");
            List<String> before = definitions(schema);
            assertFalse(before.stream().anyMatch(row -> row.startsWith("session.") || row.startsWith("session_binding.")));
            assertTrue(before.stream().anyMatch(row -> row.startsWith("owner_chat.")), "V13 should be in place");

            migrate(schema, "14");
            List<String> after = definitions(schema);

            assertTrue(after.containsAll(before), "an existing table changed");
            List<String> added = new ArrayList<>(after);
            added.removeAll(before);
            assertTrue(added.stream().allMatch(row -> row.startsWith("session.") || row.startsWith("session_binding.")),
                    "V14 touched something besides the session tables: " + added);
            assertTrue(added.stream().anyMatch(row -> row.startsWith("session.id:")));
            assertTrue(added.stream().anyMatch(row -> row.startsWith("session_binding.session_id:")));
        } finally {
            execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    private void migrate(String schema, String target) {
        Flyway.configure()
                .dataSource(dataSource)
                .schemas(schema)
                .locations("classpath:db/migration")
                .placeholders(Map.of("embedding_dimension", "1024", "embedding_model", "probe"))
                .target(target)
                .load()
                .migrate();
    }

    private List<String> definitions(String schema) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (var connection = dataSource.getConnection();
                var statement = connection.prepareStatement("""
                        SELECT table_name || '.' || column_name || ':' || data_type || ':' || is_nullable
                               || ':' || coalesce(character_maximum_length::text, '') || ':' || coalesce(column_default, '')
                        FROM information_schema.columns
                        WHERE table_schema = ? AND table_name <> 'flyway_schema_history'
                        ORDER BY 1""")) {
            statement.setString(1, schema);
            try (var result = statement.executeQuery()) {
                while (result.next()) {
                    rows.add(result.getString(1));
                }
            }
        }
        return rows;
    }

    private void execute(String sql) throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
