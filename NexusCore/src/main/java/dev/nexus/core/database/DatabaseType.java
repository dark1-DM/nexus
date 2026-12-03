package dev.nexus.core.database;

import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;

/**
 * Supported database back-ends and their SQL dialect differences.
 */
public enum DatabaseType {
    SQLITE,
    MYSQL;

    public static DatabaseType parse(String value) {
        if (value == null) {
            return SQLITE;
        }
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "mysql", "mariadb" -> MYSQL;
            default -> SQLITE;
        };
    }

    /** Column definition for an auto-incrementing integer primary key. */
    public String autoIncrementPrimaryKey() {
        return this == MYSQL ? "INT NOT NULL AUTO_INCREMENT PRIMARY KEY" : "INTEGER PRIMARY KEY AUTOINCREMENT";
    }

    /**
     * Builds an "insert or update" statement.
     *
     * @param table      full table name
     * @param keyColumns columns forming the primary/unique key
     * @param columns    all columns to insert (must include the key columns)
     */
    public String upsert(String table, List<String> keyColumns, List<String> columns) {
        StringJoiner cols = new StringJoiner(", ");
        StringJoiner marks = new StringJoiner(", ");
        for (String c : columns) {
            cols.add(c);
            marks.add("?");
        }
        StringJoiner updates = new StringJoiner(", ");
        for (String c : columns) {
            if (keyColumns.contains(c)) {
                continue;
            }
            updates.add(this == MYSQL ? c + " = VALUES(" + c + ")" : c + " = excluded." + c);
        }
        String base = "INSERT INTO " + table + " (" + cols + ") VALUES (" + marks + ")";
        if (updates.length() == 0) {
            return this == MYSQL
                    ? "INSERT IGNORE INTO " + table + " (" + cols + ") VALUES (" + marks + ")"
                    : base + " ON CONFLICT(" + String.join(", ", keyColumns) + ") DO NOTHING";
        }
        return this == MYSQL
                ? base + " ON DUPLICATE KEY UPDATE " + updates
                : base + " ON CONFLICT(" + String.join(", ", keyColumns) + ") DO UPDATE SET " + updates;
    }
}
