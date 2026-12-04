package dev.nexus.permissions.io;

import dev.nexus.core.message.Placeholders;
import dev.nexus.permissions.NexusPermissions;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * {@code /perms export [name]} and {@code /perms import <file> [confirm]}.
 * <p>
 * Exports go to {@code plugins/NexusPermissions/exports/<name>.json.gz}. Imports are looked up in
 * {@code plugins/NexusPermissions/import/} and then in {@code plugins/LuckPerms/} (where {@code /lp export} writes).
 * An import without "confirm" only reads the file and shows what it holds. With "confirm" the current data is exported
 * to {@code exports/before-import-<time>.json.gz} first, then the file is written in one transaction.
 */
public final class Transfer {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");

    private Transfer() {
    }

    public static Path exportDir(NexusPermissions plugin) {
        return plugin.getDataFolder().toPath().resolve("exports");
    }

    public static Path importDir(NexusPermissions plugin) {
        return plugin.getDataFolder().toPath().resolve("import");
    }

    private static Path luckPermsDir(NexusPermissions plugin) {
        return plugin.getDataFolder().toPath().getParent().resolve("LuckPerms");
    }

    private static void sync(NexusPermissions plugin, Runnable r) {
        Bukkit.getScheduler().runTask(plugin, r);
    }

    // ------------------------------------------------------------------ export

    public static void export(NexusPermissions plugin, CommandSender sender, String name) {
        String base = name == null || name.isBlank() ? "nexusperms-" + LocalDateTime.now().format(STAMP) : name;
        if (!base.matches("[A-Za-z0-9_.-]{1,64}") || base.contains("..")) {
            plugin.messages().send(sender, "error.bad-argument", Placeholders.of("argument", base));
            return;
        }
        Path file = exportDir(plugin).resolve(base.endsWith(".json.gz") ? base : base + ".json.gz");
        writeExport(plugin, file).whenComplete((s, e) -> sync(plugin, () -> {
            if (e != null) {
                plugin.getLogger().warning("Export to " + file + " failed: " + e);
                plugin.messages().send(sender, "transfer.export-failed", Placeholders.of("error", rootMessage(e)));
                return;
            }
            plugin.messages().send(sender, "transfer.exported", Placeholders.of("file", plugin.getDataFolder().toPath()
                    .relativize(file).toString(), "groups", s.groups.size()).add("users", s.users.size())
                    .add("tracks", s.tracks.size()).add("nodes", s.nodeCount()));
            plugin.nexus().audit().record(sender, plugin, "perms.export", file.getFileName().toString(), "");
        }));
    }

    /** Reads everything from the database and writes it gzipped to {@code file}. */
    public static CompletableFuture<Snapshot> writeExport(NexusPermissions plugin, Path file) {
        return plugin.manager().snapshot().thenApply(s -> {
            try {
                Files.createDirectories(file.getParent());
                Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
                try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(tmp))) {
                    out.write(s.toJson().getBytes(StandardCharsets.UTF_8));
                }
                Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                return s;
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
    }

    // ------------------------------------------------------------------ import

    /** File names that /perms import can find, for tab completion. */
    public static List<String> importable(NexusPermissions plugin) {
        List<String> out = new ArrayList<>();
        for (Path dir : List.of(importDir(plugin), luckPermsDir(plugin), exportDir(plugin))) {
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (var stream = Files.list(dir)) {
                stream.map(p -> p.getFileName().toString())
                        .filter(n -> n.endsWith(".json") || n.endsWith(".json.gz"))
                        .filter(n -> !out.contains(n))
                        .forEach(out::add);
            } catch (IOException ignored) {
                // just no suggestions from this folder
            }
        }
        return out;
    }

    static Path find(NexusPermissions plugin, String name) {
        if (name.contains("/") || name.contains("\\") || name.contains("..")) {
            return null;
        }
        for (Path dir : List.of(importDir(plugin), luckPermsDir(plugin), exportDir(plugin))) {
            for (String candidate : List.of(name, name + ".json.gz", name + ".json")) {
                Path p = dir.resolve(candidate);
                if (Files.isRegularFile(p)) {
                    return p;
                }
            }
        }
        return null;
    }

    public static Snapshot read(Path file) throws IOException {
        byte[] bytes;
        try (InputStream raw = Files.newInputStream(file)) {
            bytes = raw.readAllBytes();
        }
        if (bytes.length >= 2 && (bytes[0] & 0xff) == 0x1f && (bytes[1] & 0xff) == 0x8b) {
            try (InputStream in = new GZIPInputStream(new java.io.ByteArrayInputStream(bytes));
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                in.transferTo(out);
                bytes = out.toByteArray();
            }
        }
        return Snapshot.parse(new String(bytes, StandardCharsets.UTF_8));
    }

    public static void importFile(NexusPermissions plugin, CommandSender sender, String label, String name, boolean confirm) {
        Path file = find(plugin, name);
        if (file == null) {
            plugin.messages().send(sender, "transfer.not-found", Placeholders.of("file", name));
            return;
        }
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Snapshot s;
            try {
                s = read(file);
            } catch (IOException | RuntimeException e) {
                plugin.getLogger().warning("Could not read " + file + ": " + e);
                sync(plugin, () -> plugin.messages().send(sender, "transfer.read-failed",
                        Placeholders.of("file", file.getFileName().toString(), "error", rootMessage(e))));
                return;
            }
            Placeholders ph = Placeholders.of("file", file.getFileName().toString(), "source", s.source)
                    .add("groups", s.groups.size()).add("users", s.users.size()).add("tracks", s.tracks.size())
                    .add("nodes", s.nodeCount()).add("skipped", s.skipped.size()).add("label", label);
            if (!confirm) {
                sync(plugin, () -> {
                    plugin.messages().send(sender, "transfer.preview", ph);
                    s.skipped.stream().limit(10).forEach(line ->
                            plugin.messages().send(sender, "transfer.skipped-line", Placeholders.of("line", line)));
                    plugin.messages().send(sender, "transfer.confirm-hint", ph);
                });
                return;
            }
            for (String line : s.skipped) {
                plugin.getLogger().info("Import " + file.getFileName() + " left out " + line);
            }
            Path backup = exportDir(plugin).resolve("before-import-" + LocalDateTime.now().format(STAMP) + ".json.gz");
            sync(plugin, () -> plugin.messages().send(sender, "transfer.importing", ph));
            writeExport(plugin, backup)
                    .thenCompose(old -> plugin.manager().importSnapshot(s))
                    .whenComplete((v, e) -> sync(plugin, () -> {
                        if (e != null) {
                            plugin.getLogger().severe("Import of " + file + " failed, nothing was changed: " + e);
                            plugin.messages().send(sender, "transfer.import-failed", Placeholders.of("error", rootMessage(e)));
                            return;
                        }
                        plugin.messages().send(sender, "transfer.imported", ph.add("backup",
                                plugin.getDataFolder().toPath().relativize(backup).toString()));
                        plugin.nexus().audit().record(sender, plugin, "perms.import", file.getFileName().toString(),
                                s.groups.size() + " groups, " + s.users.size() + " users, " + s.tracks.size() + " tracks");
                    }));
        });
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        return m.length() > 160 ? m.substring(0, 160) : m;
    }
}
