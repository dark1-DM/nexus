package dev.nexus.core.database;

import org.bukkit.configuration.ConfigurationSection;

/**
 * Database connection settings, read from the {@code database} section of NexusCore's config.yml.
 */
public record DatabaseSettings(DatabaseType type, String tablePrefix, String sqliteFile,
                               String host, int port, String database, String username, String password,
                               String parameters, int poolSize, long connectionTimeoutMs, long maxLifetimeMs) {

    public static DatabaseSettings from(ConfigurationSection section) {
        if (section == null) {
            return new DatabaseSettings(DatabaseType.SQLITE, "nexus_", "data/nexus.db", "localhost", 3306,
                    "nexus", "root", "", "useSSL=false", 10, 10_000, 1_800_000);
        }
        return new DatabaseSettings(
                DatabaseType.parse(section.getString("type", "sqlite")),
                section.getString("table-prefix", "nexus_"),
                section.getString("sqlite.file", "data/nexus.db"),
                section.getString("mysql.host", "localhost"),
                section.getInt("mysql.port", 3306),
                section.getString("mysql.database", "nexus"),
                section.getString("mysql.username", "root"),
                section.getString("mysql.password", ""),
                section.getString("mysql.parameters", "useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=utf8"),
                Math.max(1, section.getInt("pool.maximum-pool-size", 10)),
                Math.max(250, section.getLong("pool.connection-timeout-ms", 10_000)),
                Math.max(30_000, section.getLong("pool.max-lifetime-ms", 1_800_000)));
    }
}
