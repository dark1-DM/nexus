package dev.nexus.core.audit;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import dev.nexus.core.util.NexusLogger;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Records sensitive administrative actions (balance changes, deleting another player's home, force-reloads, ...)
 * in the {@code admin_log} table and in the console log. Every Nexus plugin records through
 * {@code Nexus.api().audit().record(...)}; NexusAdmin and {@code /nexus log} read it back.
 * Writes are asynchronous; texts are length-limited and secrets are masked before storing.
 */
public final class AuditLog {

    private static final int MAX_TEXT = 255;

    private final DatabaseService db;
    private final NexusLogger logger;
    private final String table;
    private volatile boolean logToConsole = true;

    public AuditLog(DatabaseService db, NexusLogger logger) throws SQLException {
        this.db = db;
        this.logger = logger;
        this.table = db.table("admin_log");
        db.migrate("core-audit", List.of(
                Migration.of(1, "admin action log", db, d -> List.of(
                        "CREATE TABLE IF NOT EXISTS " + table + " ("
                                + "id " + d.type().autoIncrementPrimaryKey() + ", "
                                + "created_at BIGINT NOT NULL, "
                                + "actor CHAR(36), "
                                + "actor_name VARCHAR(32) NOT NULL, "
                                + "plugin VARCHAR(64) NOT NULL, "
                                + "action VARCHAR(64) NOT NULL, "
                                + "target VARCHAR(255) NOT NULL, "
                                + "details VARCHAR(255) NOT NULL)",
                        "CREATE INDEX " + d.table("idx_admin_log_time") + " ON " + table + " (created_at)"))));
    }

    private volatile Plugin eventPlugin;

    /** The plugin used to fire {@link dev.nexus.core.event.NexusAuditEvent} on the main thread (null = no events). */
    public void setEventPlugin(Plugin plugin) {
        this.eventPlugin = plugin;
    }

    public void setLogToConsole(boolean value) {
        this.logToConsole = value;
    }

    /** Records an action by {@code actor} (a player or the console). */
    public CompletableFuture<Void> record(CommandSender actor, Plugin plugin, String action, String target, String details) {
        UUID uuid = actor instanceof Player p ? p.getUniqueId() : null;
        String name = actor instanceof Player p ? p.getName() : "CONSOLE";
        return record(uuid, name, plugin.getName(), action, target, details);
    }

    public CompletableFuture<Void> record(UUID actor, String actorName, String plugin, String action, String target, String details) {
        long now = System.currentTimeMillis();
        String safeTarget = clip(NexusLogger.mask(target == null ? "" : target));
        String safeDetails = clip(NexusLogger.mask(details == null ? "" : details));
        String safeAction = clip(action == null ? "unknown" : action, 64);
        String safeName = clip(actorName == null ? "?" : actorName, 32);
        String safePlugin = clip(plugin == null ? "?" : plugin, 64);
        if (logToConsole) {
            logger.info("[audit] " + safeName + " " + safePlugin + ":" + safeAction
                    + (safeTarget.isEmpty() ? "" : " " + safeTarget)
                    + (safeDetails.isEmpty() ? "" : " (" + safeDetails + ")"));
        }
        fire(new dev.nexus.core.event.NexusAuditEvent(actor, safeName, safePlugin, safeAction, safeTarget, safeDetails));
        return db.updateAsync("INSERT INTO " + table + " (created_at, actor, actor_name, plugin, action, target, details) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                now, actor == null ? null : actor.toString(), safeName, safePlugin, safeAction, safeTarget, safeDetails)
                .thenApply(rows -> null);
    }

    private void fire(dev.nexus.core.event.NexusAuditEvent event) {
        Plugin owner = eventPlugin;
        if (owner == null || !owner.isEnabled()) {
            return;
        }
        if (org.bukkit.Bukkit.isPrimaryThread()) {
            owner.getServer().getPluginManager().callEvent(event);
        } else {
            owner.getServer().getScheduler().runTask(owner, () -> owner.getServer().getPluginManager().callEvent(event));
        }
    }

    /** The newest {@code limit} entries, optionally only those by or about {@code filter} (actor or target name). */
    public CompletableFuture<List<AuditEntry>> recent(int limit, String filter) {
        int n = Math.max(1, Math.min(500, limit));
        String sql = "SELECT id, created_at, actor, actor_name, plugin, action, target, details FROM " + table
                + (filter == null ? "" : " WHERE actor_name = ? OR target = ?")
                + " ORDER BY id DESC LIMIT " + n;
        Object[] params = filter == null ? new Object[0] : new Object[]{filter, filter};
        return db.selectAsync(sql, rs -> new AuditEntry(rs.getLong(1), rs.getLong(2),
                rs.getString(3) == null ? null : UUID.fromString(rs.getString(3)),
                rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7), rs.getString(8)), params);
    }

    private static String clip(String text) {
        return clip(text, MAX_TEXT);
    }

    private static String clip(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }
}
