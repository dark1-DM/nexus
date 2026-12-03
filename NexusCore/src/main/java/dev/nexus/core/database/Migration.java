package dev.nexus.core.database;

import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.function.Function;

/**
 * A single, versioned schema change for one namespace (usually one plugin).
 * Migrations run in ascending version order, once each, inside a transaction.
 *
 * @param version     strictly increasing version number, starting at 1
 * @param description short human-readable description
 * @param action      the change to apply
 */
public record Migration(int version, String description, SqlConsumer<Connection> action) {

    /**
     * Creates a migration from SQL statements. The function receives the {@link DatabaseService}
     * so statements can use {@link DatabaseService#table(String)} and dialect helpers.
     */
    public static Migration of(int version, String description, DatabaseService db,
                               Function<DatabaseService, List<String>> statements) {
        List<String> sql = statements.apply(db);
        return new Migration(version, description, connection -> {
            try (Statement st = connection.createStatement()) {
                for (String s : sql) {
                    st.execute(s);
                }
            }
        });
    }
}
