package dev.nexus.menus.config;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.menus.NexusMenus;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.logging.Level;
import java.util.stream.Stream;

/**
 * Configuration Studio: reads the setting definitions of the installed Nexus plugins and changes their values safely.
 * <p>
 * A change is validated against the definition, written to a temporary file next to the real one, read back and compared,
 * and only then moved over the real file. The previous file is copied to {@code config-backups/} first, so a change can be
 * undone. If the plugin's file can't be loaded afterwards the previous file is put back. Settings are never written
 * while the file on disk has YAML errors.
 */
public final class ConfigEditor {

    /** The permission needed to change settings. */
    public static final String PERMISSION = "nexus.menus.config";

    /** What happened to a request. */
    public enum Status { CHANGED, UNCHANGED, INVALID, DENIED, UNAVAILABLE, FAILED }

    /** Result of a change. {@code message} is plain text for the person who asked. */
    public record Outcome(Status status, String message, Setting setting, Object before, Object after) {
        public boolean ok() {
            return status == Status.CHANGED || status == Status.UNCHANGED;
        }
    }

    private static final int KEEP_BACKUPS = 20;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");

    private final NexusMenus plugin;
    private final Map<String, List<Setting>> byPlugin = new TreeMap<>();
    private final Map<String, Deque<String>> redo = new HashMap<>();

    public ConfigEditor(NexusMenus plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ definitions

    /** Reads the definitions again. A plugin's own {@code settings.yml} wins over the one bundled with NexusMenus. */
    public synchronized void load() {
        byPlugin.clear();
        for (Plugin p : plugin.getServer().getPluginManager().getPlugins()) {
            if (!p.isEnabled() || !p.getName().startsWith("Nexus") || p == plugin) {
                continue;
            }
            YamlConfiguration source = read(p.getResource("settings.yml"));
            if (source == null) {
                source = read(plugin.getResource("settings/" + p.getName() + ".yml"));
            }
            if (source == null) {
                continue;
            }
            ConfigFile file = file(p.getName(), source.getString("file", "config.yml"));
            YamlConfiguration defaults = file == null ? null : file.defaults();
            List<Setting> parsed = SettingDefinitions.parse(p.getName(), source, defaults, plugin.getLogger());
            if (!parsed.isEmpty()) {
                byPlugin.put(p.getName(), List.copyOf(parsed));
            }
        }
    }

    private YamlConfiguration read(java.io.InputStream in) {
        if (in == null) {
            return null;
        }
        try (var reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.load(reader);
            return yaml;
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().warning("Could not read a settings.yml: " + e.getMessage());
            return null;
        }
    }

    public synchronized List<String> plugins() {
        return List.copyOf(byPlugin.keySet());
    }

    public synchronized List<Setting> settings(String pluginName) {
        for (var e : byPlugin.entrySet()) {
            if (e.getKey().equalsIgnoreCase(pluginName)) {
                return e.getValue();
            }
        }
        return List.of();
    }

    public Optional<Setting> find(String pluginName, String key) {
        return settings(pluginName).stream().filter(s -> s.key().equals(key)).findFirst();
    }

    private ConfigFile file(String pluginName, String path) {
        return plugin.nexus().configs().all().stream()
                .filter(f -> f.plugin().getName().equals(pluginName) && f.path().equals(path)).findFirst().orElse(null);
    }

    // ------------------------------------------------------------------ reading values

    /** The value the plugin is using now (its default when the key is missing). */
    public Object current(Setting setting) {
        ConfigFile file = file(setting.plugin(), setting.file());
        if (file == null) {
            return setting.defaultValue();
        }
        Object v = file.raw().get(setting.key());
        return v == null ? setting.defaultValue() : v;
    }

    public boolean isDefault(Setting setting) {
        return same(current(setting), setting.defaultValue());
    }

    /** How many of a plugin's editable settings differ from the default. */
    public long changedCount(String pluginName) {
        return settings(pluginName).stream().filter(s -> !isDefault(s)).count();
    }

    // ------------------------------------------------------------------ changing values

    /** Validates {@code text} for the setting and writes it. */
    public Outcome set(CommandSender actor, Setting setting, String text) {
        SettingParser.Parsed parsed = SettingParser.parse(setting, text);
        if (!parsed.ok()) {
            return new Outcome(Status.INVALID, parsed.error(), setting, null, null);
        }
        return write(actor, setting, parsed.value());
    }

    /** Writes a value that is already typed (a preset entry or an earlier value). It is not validated again. */
    public Outcome put(CommandSender actor, Setting setting, Object value) {
        return write(actor, setting, value);
    }

    /** Puts the plugin's default value back. */
    public Outcome reset(CommandSender actor, Setting setting) {
        return write(actor, setting, setting.defaultValue());
    }

    /** Resets every changed setting of a category. Returns how many were changed. */
    public int resetCategory(CommandSender actor, String pluginName, String category) {
        int n = 0;
        for (Setting s : settings(pluginName)) {
            if (s.category().equalsIgnoreCase(category) && !isDefault(s) && reset(actor, s).status() == Status.CHANGED) {
                n++;
            }
        }
        return n;
    }

    private synchronized Outcome write(CommandSender actor, Setting setting, Object value) {
        if (!actor.hasPermission(PERMISSION)) {
            return new Outcome(Status.DENIED, "you may not change settings", setting, null, null);
        }
        ConfigFile live = file(setting.plugin(), setting.file());
        if (live == null) {
            return new Outcome(Status.UNAVAILABLE, setting.plugin() + " is not running or has not loaded " + setting.file(), setting, null, null);
        }
        Path target = live.file().toPath();
        YamlConfiguration disk = new YamlConfiguration();
        try {
            disk.load(target.toFile());
        } catch (IOException | InvalidConfigurationException e) {
            return new Outcome(Status.FAILED, setting.file() + " has YAML errors, fix it by hand first (" + firstLine(e) + ")", setting, null, null);
        }
        Object before = disk.get(setting.key()) == null ? setting.defaultValue() : disk.get(setting.key());
        if (same(before, value)) {
            return new Outcome(Status.UNCHANGED, "already set to " + SettingParser.show(setting, value), setting, before, value);
        }
        String original;
        try {
            original = Files.readString(target, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return new Outcome(Status.FAILED, "the file could not be read (" + e.getMessage() + ")", setting, null, null);
        }
        // Change only the one line when possible so the owner's formatting and comments stay exactly as they were.
        String text = YamlTextEdit.apply(original, setting.key(), value).orElse(null);
        if (text == null || !onlyChanged(disk, text, setting.key(), value)) {
            disk.set(setting.key(), value);
            text = disk.saveToString();
        }
        YamlConfiguration check = new YamlConfiguration();
        try {
            check.loadFromString(text);
        } catch (InvalidConfigurationException e) {
            return new Outcome(Status.FAILED, "the new file would not be valid YAML, nothing was changed", setting, before, null);
        }
        if (!same(check.get(setting.key()), value)) {
            return new Outcome(Status.FAILED, "the value did not survive writing, nothing was changed", setting, before, null);
        }
        String previous = original;
        try {
            backup(setting.plugin(), setting.file(), previous);
            replace(target, text);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not write " + target, e);
            return new Outcome(Status.FAILED, "the file could not be written (" + e.getMessage() + "), nothing was changed", setting, before, null);
        }
        redo.remove(setting.plugin() + ":" + setting.file());
        Outcome failed = afterWrite(setting, target, previous);
        if (failed != null) {
            return failed;
        }
        markWritten(setting.plugin(), setting.file(), text);
        plugin.nexus().audit().record(actor, plugin, "config.set", setting.plugin() + " " + setting.key(),
                SettingParser.show(setting, before) + " -> " + SettingParser.show(setting, value));
        return new Outcome(Status.CHANGED, "changed", setting, before, value);
    }

    /** True when {@code text} parses to exactly the old file with only {@code key} set to {@code value}. */
    private static boolean onlyChanged(YamlConfiguration old, String text, String key, Object value) {
        YamlConfiguration now = new YamlConfiguration();
        try {
            now.loadFromString(text);
        } catch (InvalidConfigurationException e) {
            return false;
        }
        if (!old.getKeys(true).equals(now.getKeys(true))) {
            return false;
        }
        for (String k : old.getKeys(true)) {
            if (k.equals(key)) {
                if (!same(now.get(k), value)) {
                    return false;
                }
            } else if (!old.isConfigurationSection(k) && !Objects.equals(String.valueOf(old.get(k)), String.valueOf(now.get(k)))) {
                return false;
            }
        }
        return true;
    }

    /** Reloads the file; when it no longer loads, the previous content is restored. Returns a failure or null. */
    private Outcome afterWrite(Setting setting, Path target, String previous) {
        ConfigFile live = file(setting.plugin(), setting.file());
        live.reload();
        if (live.error() != null) {
            try {
                replace(target, previous);
            } catch (IOException e) {
                plugin.getLogger().log(Level.SEVERE, "Could not restore " + target, e);
            }
            live.reload();
            // The backup taken for this change is identical to the restored file; left in place it would make "undo" do nothing.
            Path stale = latestBackup(setting.plugin(), setting.file());
            try {
                if (stale != null) {
                    Files.deleteIfExists(stale);
                }
            } catch (IOException e) {
                plugin.getLogger().log(Level.WARNING, "Could not remove the backup " + stale, e);
            }
            return new Outcome(Status.FAILED, setting.plugin() + " could not load the new file, the previous one was put back", setting, null, null);
        }
        if (setting.apply() == Setting.Apply.RELOAD) {
            if (deferredReloads != null) {
                deferredReloads.add(setting.plugin());
            } else {
                reloadModule(setting.plugin());
            }
        }
        return null;
    }

    /** Plugins to reload once the running {@link #batch} ends; null outside a batch. */
    private Set<String> deferredReloads;

    /**
     * Runs {@code work}, which may change many settings, and reloads each affected plugin once at the end instead of after
     * every value. The files are still written and checked one setting at a time.
     */
    public synchronized <T> T batch(java.util.function.Supplier<T> work) {
        if (deferredReloads != null) {
            return work.get();
        }
        deferredReloads = new java.util.LinkedHashSet<>();
        try {
            return work.get();
        } finally {
            Set<String> plugins = deferredReloads;
            deferredReloads = null;
            plugins.forEach(this::reloadModule);
        }
    }

    // ------------------------------------------------------------------ undo and redo

    /** Restores the file as it was before the last change made here. */
    public synchronized Outcome undo(CommandSender actor, String pluginName, String file) {
        if (!actor.hasPermission(PERMISSION)) {
            return new Outcome(Status.DENIED, "you may not change settings", null, null, null);
        }
        Path latest = latestBackup(pluginName, file);
        ConfigFile live = file(pluginName, file);
        if (latest == null || live == null) {
            return new Outcome(Status.UNAVAILABLE, "there is nothing to undo", null, null, null);
        }
        try {
            Path target = live.file().toPath();
            String current = Files.readString(target, StandardCharsets.UTF_8);
            if (editedOutside(pluginName, file, current)) {
                return new Outcome(Status.FAILED, OUTSIDE_EDIT, null, null, null);
            }
            String old = Files.readString(latest, StandardCharsets.UTF_8);
            // Redo is only kept in memory.
            keepUndone(pluginName, file, current);
            replace(target, old);
            Files.delete(latest);
            redo.computeIfAbsent(pluginName + ":" + file, k -> new ArrayDeque<>()).push(current);
            live.reload();
            if (live.error() != null) {
                replace(target, current);
                live.reload();
                return new Outcome(Status.FAILED, "the earlier file did not load, nothing was changed", null, null, null);
            }
            markWritten(pluginName, file, old);
            reloadModule(pluginName);
            plugin.nexus().audit().record(actor, plugin, "config.undo", pluginName + " " + file, latest.getFileName().toString());
            return new Outcome(Status.CHANGED, "undone", null, null, null);
        } catch (IOException e) {
            return new Outcome(Status.FAILED, "could not restore the file (" + e.getMessage() + ")", null, null, null);
        }
    }

    /** Puts back what the last undo took away. Any new change clears this. */
    public synchronized Outcome redo(CommandSender actor, String pluginName, String file) {
        if (!actor.hasPermission(PERMISSION)) {
            return new Outcome(Status.DENIED, "you may not change settings", null, null, null);
        }
        Deque<String> stack = redo.get(pluginName + ":" + file);
        ConfigFile live = file(pluginName, file);
        if (stack == null || stack.isEmpty() || live == null) {
            return new Outcome(Status.UNAVAILABLE, "there is nothing to redo", null, null, null);
        }
        try {
            Path target = live.file().toPath();
            String current = Files.readString(target, StandardCharsets.UTF_8);
            if (editedOutside(pluginName, file, current)) {
                return new Outcome(Status.FAILED, OUTSIDE_EDIT, null, null, null);
            }
            backup(pluginName, file, current);
            String redone = stack.pop();
            replace(target, redone);
            live.reload();
            if (live.error() != null) {
                replace(target, current);
                live.reload();
                return new Outcome(Status.FAILED, "that file did not load, nothing was changed", null, null, null);
            }
            markWritten(pluginName, file, redone);
            reloadModule(pluginName);
            plugin.nexus().audit().record(actor, plugin, "config.redo", pluginName + " " + file, "");
            return new Outcome(Status.CHANGED, "redone", null, null, null);
        } catch (IOException e) {
            return new Outcome(Status.FAILED, "could not restore the file (" + e.getMessage() + ")", null, null, null);
        }
    }

    public boolean canUndo(String pluginName, String file) {
        return latestBackup(pluginName, file) != null;
    }

    public boolean canRedo(String pluginName, String file) {
        Deque<String> stack = redo.get(pluginName + ":" + file);
        return stack != null && !stack.isEmpty();
    }

    private void reloadModule(String pluginName) {
        for (var module : plugin.nexus().modules().all()) {
            if (module.plugin().getName().equals(pluginName)) {
                plugin.nexus().modules().reload(module);
            }
        }
    }

    // ------------------------------------------------------------------ files

    private Path backupDir(String pluginName) {
        return plugin.getDataFolder().toPath().resolve("config-backups").resolve(pluginName);
    }

    private void backup(String pluginName, String file, String content) throws IOException {
        Path dir = backupDir(pluginName);
        Files.createDirectories(dir);
        String base = file.replace('/', '_');
        Files.writeString(dir.resolve(base + "." + LocalDateTime.now().format(STAMP) + ".bak"), content, StandardCharsets.UTF_8);
        List<Path> all = backups(pluginName, file);
        for (int i = KEEP_BACKUPS; i < all.size(); i++) {
            Files.deleteIfExists(all.get(i));
        }
    }

    private static final String OUTSIDE_EDIT = "the file was changed outside Studio since the last edit made here, so undo and redo would discard those changes. "
            + "Older versions are in plugins/NexusMenus/config-backups.";

    private Path writtenMarker(String pluginName, String file) {
        return backupDir(pluginName).resolve(file.replace('/', '_') + ".written");
    }

    private static String digest(String content) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Remembers what the file held after Studio last wrote it, so a change made by hand afterwards can be told apart. */
    private void markWritten(String pluginName, String file, String content) {
        try {
            Files.createDirectories(backupDir(pluginName));
            Files.writeString(writtenMarker(pluginName, file), digest(content), StandardCharsets.UTF_8);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not record the state of " + file + " after the change", e);
        }
    }

    /** True when the file is no longer what Studio last wrote. Without a record (history from before this check) it is not. */
    private boolean editedOutside(String pluginName, String file, String current) {
        Path marker = writtenMarker(pluginName, file);
        if (!Files.exists(marker)) {
            return false;
        }
        try {
            return !Files.readString(marker, StandardCharsets.UTF_8).strip().equals(digest(current));
        } catch (IOException e) {
            return false;
        }
    }

    /** Keeps what an undo replaces on disk, apart from the undo history. */
    private void keepUndone(String pluginName, String file, String content) throws IOException {
        Path dir = backupDir(pluginName);
        Files.createDirectories(dir);
        String prefix = file.replace('/', '_') + ".undone.";
        Files.writeString(dir.resolve(prefix + LocalDateTime.now().format(STAMP) + ".yml"), content, StandardCharsets.UTF_8);
        try (Stream<Path> list = Files.list(dir)) {
            List<Path> kept = list.filter(p -> p.getFileName().toString().startsWith(prefix))
                    .sorted(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed()).toList();
            for (int i = KEEP_BACKUPS; i < kept.size(); i++) {
                Files.deleteIfExists(kept.get(i));
            }
        }
    }

    /** Backups of a file, newest first. */
    private List<Path> backups(String pluginName, String file) {
        Path dir = backupDir(pluginName);
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        String prefix = file.replace('/', '_') + ".";
        try (Stream<Path> list = Files.list(dir)) {
            List<Path> out = new ArrayList<>(list.filter(p -> p.getFileName().toString().startsWith(prefix)
                    && p.getFileName().toString().endsWith(".bak")).toList());
            out.sort(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed());
            return out;
        } catch (IOException e) {
            return List.of();
        }
    }

    private Path latestBackup(String pluginName, String file) {
        List<Path> all = backups(pluginName, file);
        return all.isEmpty() ? null : all.get(0);
    }

    private static void replace(Path target, String content) throws IOException {
        Path temp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(temp, content, StandardCharsets.UTF_8);
        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static boolean same(Object a, Object b) {
        if (a instanceof Number x && b instanceof Number y) {
            return Double.compare(x.doubleValue(), y.doubleValue()) == 0;
        }
        return Objects.equals(a, b);
    }

    private static String firstLine(Exception e) {
        String m = String.valueOf(e.getMessage());
        int nl = m.indexOf('\n');
        return nl < 0 ? m : m.substring(0, nl);
    }
}
