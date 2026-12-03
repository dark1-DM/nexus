package dev.nexus.jobs.importer;

import dev.nexus.jobs.Job;
import dev.nexus.jobs.JobCatalog;
import dev.nexus.jobs.JobRepository;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Reads job levels from Jobs Reborn's database (plugins/Jobs: SQLite file {@code jobs.sqlite.db}, or MySQL from
 * {@code generalConfig.yml}). Only levels and current XP are read; nothing in Jobs Reborn is changed. Runs on its
 * own thread, never on the main thread.
 */
public final class JobsRebornImporter {

    /** What was found in Jobs Reborn's database. */
    public record Scan(List<JobRepository.ImportRow> rows, int players, Map<String, Integer> unknownJobs, String source) {
    }

    private final File jobsFolder;
    private final JobCatalog catalog;
    private final Map<String, String> jobMap;

    /**
     * @param jobMap Jobs Reborn job name (lower case) to NexusJobs job id; names not in the map are matched by
     *               their lower-case name
     */
    public JobsRebornImporter(File jobsFolder, JobCatalog catalog, ConfigurationSection jobMap) {
        this.jobsFolder = jobsFolder;
        this.catalog = catalog;
        this.jobMap = new HashMap<>();
        if (jobMap != null) {
            for (String k : jobMap.getKeys(false)) {
                this.jobMap.put(k.toLowerCase(Locale.ROOT), String.valueOf(jobMap.getString(k)).toLowerCase(Locale.ROOT));
            }
        }
    }

    public boolean available() {
        return new File(jobsFolder, "jobs.sqlite.db").isFile() || new File(jobsFolder, "generalConfig.yml").isFile();
    }

    public CompletableFuture<Scan> scan() {
        CompletableFuture<Scan> out = new CompletableFuture<>();
        Thread t = new Thread(() -> {
            try {
                out.complete(read());
            } catch (Throwable e) {
                out.completeExceptionally(e);
            }
        }, "NexusJobs-import");
        t.setDaemon(true);
        t.start();
        return out;
    }

    private Scan read() throws SQLException {
        YamlConfiguration general = new YamlConfiguration();
        File gc = new File(jobsFolder, "generalConfig.yml");
        if (gc.isFile()) {
            try {
                general.load(gc);
            } catch (Exception e) {
                throw new SQLException("Could not read " + gc + ": " + e.getMessage());
            }
        }
        String method = general.getString("storage.method", "sqlite");
        String url;
        String user = null;
        String password = null;
        String prefix;
        String source;
        if ("mysql".equalsIgnoreCase(method)) {
            String host = general.getString("mysql.hostname", general.getString("mysql-hostname", "localhost:3306"));
            String database = general.getString("mysql.database", general.getString("mysql-database", "minecraft"));
            user = general.getString("mysql.username", general.getString("mysql-username", "root"));
            password = general.getString("mysql.password", general.getString("mysql-password", ""));
            prefix = general.getString("mysql.table-prefix", general.getString("mysql-table-prefix", "jobs_"));
            boolean ssl = general.getBoolean("mysql.use-ssl", false);
            url = "jdbc:mysql://" + host + "/" + database + "?useSSL=" + ssl + "&allowPublicKeyRetrieval=true";
            source = "MySQL " + host + "/" + database; // never includes the password
        } else {
            File db = new File(jobsFolder, "jobs.sqlite.db");
            if (!db.isFile()) {
                throw new SQLException("No Jobs Reborn database found at " + db.getPath());
            }
            url = "jdbc:sqlite:" + db.getAbsolutePath();
            prefix = "";
            source = "SQLite " + db.getPath();
        }
        if (!prefix.matches("[A-Za-z0-9_]*")) {
            throw new SQLException("Unsupported Jobs Reborn table prefix '" + prefix + "'.");
        }
        List<JobRepository.ImportRow> rows = new ArrayList<>();
        Set<UUID> players = new HashSet<>();
        Map<String, Integer> unknown = new HashMap<>();
        try (Connection c = user == null ? DriverManager.getConnection(url) : DriverManager.getConnection(url, user, password)) {
            boolean hasNames = hasTable(c, prefix + "jobNames");
            String sql = "SELECT u.player_uuid, u.username, j.job, j.level, j.experience, " + (hasNames ? "n.name" : "NULL")
                    + " FROM " + prefix + "jobs j JOIN " + prefix + "users u ON u.id = j.userid"
                    + (hasNames ? " LEFT JOIN " + prefix + "jobNames n ON n.id = j.jobid" : "");
            try (var ps = c.prepareStatement(sql); var rs = ps.executeQuery()) {
                while (rs.next()) {
                    UUID uuid;
                    try {
                        uuid = UUID.fromString(rs.getString(1));
                    } catch (IllegalArgumentException | NullPointerException e) {
                        continue;
                    }
                    String name = rs.getString(6);
                    if (name == null || name.isBlank()) {
                        name = rs.getString(3);
                    }
                    if (name == null || name.isBlank()) {
                        continue;
                    }
                    String key = name.toLowerCase(Locale.ROOT);
                    Job job = catalog.get(jobMap.getOrDefault(key, key));
                    if (job == null) {
                        unknown.merge(name, 1, Integer::sum);
                        continue;
                    }
                    int level = Math.max(1, Math.min(job.maxLevel(), rs.getInt(4)));
                    double xp = Math.max(0, rs.getDouble(5));
                    rows.add(new JobRepository.ImportRow(uuid, rs.getString(2), job.id(), level, level >= job.maxLevel() ? 0 : xp));
                    players.add(uuid);
                }
            }
        }
        return new Scan(rows, players.size(), unknown, source);
    }

    private static boolean hasTable(Connection c, String table) {
        try (var rs = c.getMetaData().getTables(null, null, table, null)) {
            return rs.next();
        } catch (SQLException e) {
            return false;
        }
    }

    /** For messages: the job names Jobs Reborn had that no NexusJobs job matches. */
    public static String unknownList(Map<String, Integer> unknown) {
        List<String> parts = new ArrayList<>();
        unknown.forEach((k, v) -> parts.add(k + " (" + v + ")"));
        return String.join(", ", parts);
    }
}
