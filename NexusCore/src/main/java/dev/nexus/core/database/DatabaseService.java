package dev.nexus.core.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import dev.nexus.core.util.NexusLogger;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * Shared connection pool and async SQL executor for all Nexus plugins.
 * <p>
 * All {@code *Async} methods run on a dedicated thread pool, never the main server thread.
 * The blocking variants are intended for startup work and for code already off the main thread.
 */
@dev.nexus.core.api.ApiStatus.Stable
public final class DatabaseService implements AutoCloseable {

    private static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z0-9_]+");

    private final DatabaseType type;
    private final String tablePrefix;
    private final HikariDataSource dataSource;
    private final java.util.concurrent.ThreadPoolExecutor executor;
    private final PlayerLanes lanes;
    private volatile BackupService backups;
    private final NexusLogger logger;

    public DatabaseService(DatabaseSettings settings, File dataFolder, NexusLogger logger) {
        this.type = settings.type();
        this.logger = logger;
        if (!SAFE_NAME.matcher(settings.tablePrefix()).matches() && !settings.tablePrefix().isEmpty()) {
            throw new IllegalArgumentException("table-prefix may only contain letters, digits and underscores");
        }
        this.tablePrefix = settings.tablePrefix();

        HikariConfig config = new HikariConfig();
        config.setPoolName("Nexus-" + type.name());
        int threads;
        if (type == DatabaseType.SQLITE) {
            File dbFile = new File(dataFolder, settings.sqliteFile());
            File parent = dbFile.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new IllegalStateException("Could not create " + parent);
            }
            config.setDriverClassName("org.sqlite.JDBC");
            config.setJdbcUrl("jdbc:sqlite:" + dbFile.getAbsolutePath());
            // SQLite allows one writer at a time; a single connection avoids "database is locked".
            config.setMaximumPoolSize(1);
            // Passed to the SQLite driver as connection pragmas.
            config.addDataSourceProperty("journal_mode", "WAL");
            config.addDataSourceProperty("foreign_keys", "true");
            config.addDataSourceProperty("busy_timeout", "5000");
            threads = 1;
        } else {
            config.setDriverClassName("com.mysql.cj.jdbc.Driver");
            config.setJdbcUrl("jdbc:mysql://" + settings.host() + ":" + settings.port() + "/" + settings.database()
                    + (settings.parameters().isEmpty() ? "" : "?" + settings.parameters()));
            config.setUsername(settings.username());
            config.setPassword(settings.password());
            config.setMaximumPoolSize(settings.poolSize());
            config.setMinimumIdle(Math.min(2, settings.poolSize()));
            config.addDataSourceProperty("cachePrepStmts", "true");
            config.addDataSourceProperty("prepStmtCacheSize", "250");
            config.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");
            config.addDataSourceProperty("useServerPrepStmts", "true");
            threads = settings.poolSize();
        }
        config.setConnectionTimeout(settings.connectionTimeoutMs());
        config.setMaxLifetime(settings.maxLifetimeMs());
        try {
            this.dataSource = new HikariDataSource(config);
        } catch (RuntimeException e) {
            Throwable root = e;
            while (root.getCause() != null && root.getCause() != root) {
                root = root.getCause();
            }
            String where = type == DatabaseType.SQLITE ? "SQLite file " + settings.sqliteFile()
                    : type.name() + " server " + settings.host() + ":" + settings.port() + ", database '" + settings.database() + "'";
            throw new IllegalStateException("Could not connect to the " + where + " (" + root.getClass().getSimpleName() + ": "
                    + root.getMessage() + "). Check that the database is running and the 'database' section of "
                    + "plugins/NexusCore/config.yml.", e);
        }
        this.executor = (java.util.concurrent.ThreadPoolExecutor) Executors.newFixedThreadPool(threads, new NamedThreadFactory());
        this.lanes = new PlayerLanes(executor);
        try (Connection ignored = dataSource.getConnection()) {
            logger.info("Connected to " + type.name() + " database.");
        } catch (SQLException e) {
            close();
            throw new IllegalStateException("Could not connect to the " + type.name() + " database: " + e.getMessage(), e);
        }
        try {
            run(connection -> {
                try (Statement st = connection.createStatement()) {
                    st.execute("CREATE TABLE IF NOT EXISTS " + table("schema_versions")
                            + " (namespace VARCHAR(64) NOT NULL PRIMARY KEY, version INT NOT NULL)");
                }
            });
        } catch (SQLException e) {
            close();
            throw new IllegalStateException("Could not create the schema_versions table", e);
        }
    }

    public DatabaseType type() {
        return type;
    }

    /** Returns the configured prefix followed by {@code name}, e.g. {@code nexus_homes}. */
    public String table(String name) {
        if (!SAFE_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid table name: " + name);
        }
        return tablePrefix + name;
    }

    public Connection getConnection() throws SQLException {
        return dataSource.getConnection();
    }

    /**
     * Applies pending migrations for a namespace. Blocking: call during plugin enable.
     *
     * @return the schema version after migrating
     */
    public int migrate(String namespace, List<Migration> migrations) throws SQLException {
        List<Migration> sorted = new ArrayList<>(migrations);
        sorted.sort(Comparator.comparingInt(Migration::version));
        BackupService backups = this.backups;
        if (backups != null && !sorted.isEmpty()) {
            int before = schemaVersion(namespace);
            int target = sorted.getLast().version();
            if (before > 0 && target > before) {
                // Existing data is about to change: keep a copy first (outside the migration's connection, because
                // SQLite has only one).
                backups.beforeMigration(namespace, before, target);
            }
        }
        return query(connection -> {
            int current = currentVersion(connection, namespace);
            for (Migration migration : sorted) {
                if (migration.version() <= current) {
                    continue;
                }
                boolean auto = connection.getAutoCommit();
                connection.setAutoCommit(false);
                try {
                    migration.action().accept(connection);
                    try (PreparedStatement ps = connection.prepareStatement(
                            type.upsert(table("schema_versions"), List.of("namespace"), List.of("namespace", "version")))) {
                        ps.setString(1, namespace);
                        ps.setInt(2, migration.version());
                        ps.executeUpdate();
                    }
                    connection.commit();
                    current = migration.version();
                    logger.info("Applied database migration " + namespace + " v" + migration.version()
                            + " (" + migration.description() + ")");
                } catch (SQLException e) {
                    connection.rollback();
                    throw new SQLException("Migration " + namespace + " v" + migration.version() + " failed: "
                            + e.getMessage(), e);
                } finally {
                    connection.setAutoCommit(auto);
                }
            }
            return current;
        });
    }

    public int schemaVersion(String namespace) throws SQLException {
        return query(connection -> currentVersion(connection, namespace));
    }

    private int currentVersion(Connection connection, String namespace) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT version FROM " + table("schema_versions") + " WHERE namespace = ?")) {
            ps.setString(1, namespace);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    // ---- blocking helpers ----

    public <T> T query(SqlFunction<Connection, T> work) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            return work.apply(connection);
        }
    }

    public void run(SqlConsumer<Connection> work) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            work.accept(connection);
        }
    }

    /**
     * Runs {@code work} as one transaction: committed when it returns, rolled back when it throws, so either every
     * statement takes effect or none does. If the database picks the transaction as a deadlock victim it is rolled back and
     * {@code work} runs again (up to 4 attempts), so {@code work} must not have effects outside the database. Blocking; use {@link #transactionAsync(SqlFunction)} off the main thread.
     * Inside {@code work} only use the given connection (asking the pool for another one can deadlock on SQLite).
     */
    public <T> T transaction(SqlFunction<Connection, T> work) throws SQLException {
        SQLException last = null;
        for (int attempt = 1; attempt <= DEADLOCK_ATTEMPTS; attempt++) {
            try {
                return transactionOnce(work);
            } catch (SQLException e) {
                if (!isDeadlock(e) || attempt == DEADLOCK_ATTEMPTS) {
                    throw e;
                }
                last = e;
                logger.debug("Database deadlock, retrying transaction (attempt " + attempt + ")");
                try {
                    Thread.sleep(10L * attempt + (long) (Math.random() * 20));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
        throw last;
    }

    /** Number of times a transaction chosen as a deadlock victim is run again (MySQL and MariaDB roll one back). */
    static final int DEADLOCK_ATTEMPTS = 4;

    /** True for a deadlock or serialization failure, which the database asks the client to retry. */
    static boolean isDeadlock(SQLException e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql && ("40001".equals(sql.getSQLState()) || sql.getErrorCode() == 1213)) {
                return true;
            }
        }
        return false;
    }

    private <T> T transactionOnce(SqlFunction<Connection, T> work) throws SQLException {
        return query(connection -> {
            boolean auto = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                T result = work.apply(connection);
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                try {
                    connection.rollback();
                } catch (SQLException rollback) {
                    e.addSuppressed(rollback);
                }
                throw e;
            } finally {
                connection.setAutoCommit(auto);
            }
        });
    }

    /** {@link #transaction(SqlFunction)} on the database thread pool. */
    public <T> CompletableFuture<T> transactionAsync(SqlFunction<Connection, T> work) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return transaction(work);
            } catch (SQLException e) {
                throw new CompletionException(e);
            }
        }, executor).whenComplete(this::logFailure);
    }

    /** Executes an INSERT/UPDATE/DELETE with positional parameters; returns affected rows. */
    public int update(String sql, Object... params) throws SQLException {
        return query(connection -> {
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                bind(ps, params);
                return ps.executeUpdate();
            }
        });
    }

    /** Executes a SELECT and maps every row. */
    public <T> List<T> select(String sql, SqlFunction<ResultSet, T> mapper, Object... params) throws SQLException {
        return query(connection -> {
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                bind(ps, params);
                try (ResultSet rs = ps.executeQuery()) {
                    List<T> out = new ArrayList<>();
                    while (rs.next()) {
                        out.add(mapper.apply(rs));
                    }
                    return out;
                }
            }
        });
    }

    /** Executes a SELECT and maps the first row, if any. */
    public <T> Optional<T> selectOne(String sql, SqlFunction<ResultSet, T> mapper, Object... params) throws SQLException {
        return query(connection -> {
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                bind(ps, params);
                ps.setMaxRows(1);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.ofNullable(mapper.apply(rs)) : Optional.empty();
                }
            }
        });
    }

    /** Attaches the backup service so migrations of existing data are preceded by a backup. */
    public void attachBackups(BackupService backups) {
        this.backups = backups;
    }

    // ---- per-player ordered access ----

    /**
     * Ordered access to one player's rows: work submitted through the returned object for the same player runs in
     * submission order, across every Nexus plugin. Use it for all per-player loads and saves.
     */
    @dev.nexus.core.api.ApiStatus.Experimental
    public PlayerDatabase forPlayer(java.util.UUID player) {
        return new PlayerDatabase(this, java.util.Objects.requireNonNull(player, "player"));
    }

    <T> CompletableFuture<T> submitForPlayer(java.util.UUID player, SqlSupplier<T> work) {
        return lanes.submit(player, work).whenComplete(this::logFailure);
    }

    CompletableFuture<Void> playerIdle(java.util.UUID player) {
        return lanes.idle(player);
    }

    /** Players with database work still queued (shown by /nexus info and the diagnostic report). */
    public int playersWithQueuedWork() {
        return lanes.busyPlayers();
    }

    // ---- async helpers ----

    public <T> CompletableFuture<T> queryAsync(SqlFunction<Connection, T> work) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return query(work);
            } catch (SQLException e) {
                throw new CompletionException(e);
            }
        }, executor).whenComplete(this::logFailure);
    }

    public CompletableFuture<Void> runAsync(SqlConsumer<Connection> work) {
        return CompletableFuture.runAsync(() -> {
            try {
                run(work);
            } catch (SQLException e) {
                throw new CompletionException(e);
            }
        }, executor).whenComplete(this::logFailure);
    }

    public CompletableFuture<Integer> updateAsync(String sql, Object... params) {
        return queryAsync(connection -> {
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                bind(ps, params);
                return ps.executeUpdate();
            }
        });
    }

    public <T> CompletableFuture<List<T>> selectAsync(String sql, SqlFunction<ResultSet, T> mapper, Object... params) {
        return queryAsync(connection -> {
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                bind(ps, params);
                try (ResultSet rs = ps.executeQuery()) {
                    List<T> out = new ArrayList<>();
                    while (rs.next()) {
                        out.add(mapper.apply(rs));
                    }
                    return out;
                }
            }
        });
    }

    public <T> CompletableFuture<Optional<T>> selectOneAsync(String sql, SqlFunction<ResultSet, T> mapper, Object... params) {
        return selectAsync(sql, mapper, params).thenApply(list -> list.isEmpty() ? Optional.empty() : Optional.ofNullable(list.getFirst()));
    }

    private <T> void logFailure(T ignored, Throwable error) {
        if (error != null) {
            Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
            logger.error("Database operation failed", cause);
        }
    }

    public static void bind(PreparedStatement ps, Object... params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            Object p = params[i];
            if (p instanceof java.util.UUID uuid) {
                ps.setString(i + 1, uuid.toString());
            } else if (p instanceof Boolean b) {
                ps.setInt(i + 1, b ? 1 : 0);
            } else if (p instanceof Enum<?> e) {
                ps.setString(i + 1, e.name());
            } else {
                ps.setObject(i + 1, p);
            }
        }
    }

    /**
     * Waits until every queued database task has finished: all per-player work and everything queued before this call.
     * Blocks the calling thread, so only for tests and shutdown. Returns false on timeout.
     * @since 2.0
     */
    @dev.nexus.core.api.ApiStatus.Internal
    public boolean awaitQueued(long timeoutMillis) {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        for (int round = 0; round < 3; round++) {
            if (!lanes.awaitAll(Math.max(1, deadline - System.currentTimeMillis()))) {
                return false;
            }
            try {
                runAsync(c -> { }).get(Math.max(1, deadline - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
                return false;
            }
            // the pool has several threads, so the no-op above can finish before an older task still running on another thread
            while (executor.getTaskCount() != executor.getCompletedTaskCount() && System.currentTimeMillis() < deadline) {
                Thread.onSpinWait();
            }
            if (lanes.busyPlayers() == 0 && executor.getTaskCount() == executor.getCompletedTaskCount()) {
                return true; // nothing new was queued by the work that just finished
            }
        }
        return lanes.busyPlayers() == 0;
    }

    /** Connection pool state, e.g. "2 active, 8 idle, 10 total, 0 waiting". @since 2.0 */
    public String poolStats() {
        var pool = dataSource.getHikariPoolMXBean();
        if (pool == null) {
            return "not started";
        }
        return pool.getActiveConnections() + " active, " + pool.getIdleConnections() + " idle, "
                + pool.getTotalConnections() + " total, " + pool.getThreadsAwaitingConnection() + " waiting";
    }

    /** Schema version of every namespace, read on the database thread. @since 2.0 */
    public CompletableFuture<java.util.Map<String, Integer>> schemaVersionsAsync() {
        return queryAsync(c -> {
            java.util.Map<String, Integer> out = new java.util.TreeMap<>();
            try (var st = c.createStatement(); var rs = st.executeQuery("SELECT namespace, version FROM " + table("schema_versions"))) {
                while (rs.next()) {
                    out.put(rs.getString(1), rs.getInt(2));
                }
            }
            return out;
        });
    }

    public boolean isClosed() {
        return dataSource.isClosed();
    }

    /** Waits for queued async work to finish, then closes the pool. */
    @Override
    public void close() {
        if (!lanes.awaitAll(10_000)) {
            logger.warn("Timed out waiting for queued player data writes; " + lanes.busyPlayers() + " players still pending.");
        }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                logger.warn("Timed out waiting for database tasks to finish; forcing shutdown.");
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        if (!dataSource.isClosed()) {
            dataSource.close();
        }
    }

    private static final class NamedThreadFactory implements ThreadFactory {
        private final AtomicInteger counter = new AtomicInteger();

        @Override
        public Thread newThread(Runnable r) {
            Thread thread = new Thread(r, "Nexus-Database-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }
    }
}
