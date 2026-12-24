package dev.nexus.menus.config;

import dev.nexus.menus.NexusMenus;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Presets for Configuration Studio: a preview of what a preset would change, applying it, and taking it back.
 * <p>
 * Presets ship in NexusMenus ({@code presets/}) and owners can add their own as files in
 * {@code plugins/NexusMenus/presets/}; a file with the same name replaces the shipped one. Applying a preset goes through
 * {@link ConfigEditor}, so every value is validated, every file is backed up and nothing invalid is written. What a preset
 * changed is remembered in {@code preset-history.yml} so the last applications can be rolled back.
 */
public final class PresetService {

    /** What happens to settings the owner has already changed from the default. */
    public enum Mode {
        /** Settings that differ from the default are left as they are. */
        KEEP_CUSTOM,
        /** The preset's value replaces whatever is set. */
        OVERWRITE
    }

    /** What a preset would do to one setting. */
    public enum Kind {
        /** The value will change. */
        CHANGE,
        /** The setting already has the preset's value. */
        SAME,
        /** The owner changed it and the mode keeps it. */
        KEPT,
        /** The plugin is not installed, or the setting is not listed. */
        MISSING,
        /** The preset's value is not allowed for the setting. */
        INVALID
    }

    /** One row of a preview. {@code before} and {@code after} are the values to show. */
    public record Line(Preset.Entry entry, Setting setting, Kind kind, Object before, Object after, String note) {
        /** True when the value being replaced is one the owner set themselves. */
        public boolean overwritesCustom() {
            return kind == Kind.CHANGE && setting != null && note != null && note.equals("custom");
        }
    }

    /** The preview of a preset in one mode. */
    public record Plan(Preset preset, Mode mode, List<Line> lines) {
        public long count(Kind kind) {
            return lines.stream().filter(l -> l.kind() == kind).count();
        }

        public List<Line> changes() {
            return lines.stream().filter(l -> l.kind() == Kind.CHANGE).toList();
        }

        public long customOverwritten() {
            return lines.stream().filter(Line::overwritesCustom).count();
        }
    }

    /** What happened when a plan was applied. */
    public record Result(int changed, int failed, String firstError) {
    }

    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,31}");
    private static final int KEEP_HISTORY = 10;

    private final NexusMenus plugin;
    private final Map<String, Preset> presets = new LinkedHashMap<>();

    public PresetService(NexusMenus plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ loading

    /** Reads the shipped presets, then the owner's. */
    public synchronized void load() {
        presets.clear();
        YamlConfiguration index = read(plugin.getResource("presets/index.yml"), "presets/index.yml");
        if (index != null) {
            for (String id : index.getStringList("presets")) {
                add(id, read(plugin.getResource("presets/" + id + ".yml"), "presets/" + id + ".yml"), false);
            }
        }
        Path dir = plugin.getDataFolder().toPath().resolve("presets");
        if (Files.isDirectory(dir)) {
            try (Stream<Path> list = Files.list(dir)) {
                list.filter(p -> p.getFileName().toString().endsWith(".yml")).sorted().forEach(p -> {
                    String name = p.getFileName().toString();
                    YamlConfiguration yaml = new YamlConfiguration();
                    try {
                        yaml.load(p.toFile());
                    } catch (IOException | InvalidConfigurationException e) {
                        plugin.getLogger().warning("Preset file " + name + " could not be read: " + e.getMessage());
                        return;
                    }
                    add(name.substring(0, name.length() - 4), yaml, true);
                });
            } catch (IOException e) {
                plugin.getLogger().warning("Could not list the presets folder: " + e.getMessage());
            }
        }
    }

    private YamlConfiguration read(java.io.InputStream in, String label) {
        if (in == null) {
            return null;
        }
        try (var reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.load(reader);
            return yaml;
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().warning("Could not read " + label + ": " + e.getMessage());
            return null;
        }
    }

    private void add(String id, YamlConfiguration yaml, boolean custom) {
        if (yaml == null) {
            return;
        }
        id = id.toLowerCase(Locale.ROOT);
        if (!ID.matcher(id).matches()) {
            plugin.getLogger().warning("Preset '" + id + "' skipped: the file name may only use a-z, 0-9, - and _");
            return;
        }
        String name = yaml.getString("name", "");
        if (name.isBlank()) {
            plugin.getLogger().warning("Preset '" + id + "' skipped: it has no name");
            return;
        }
        List<Preset.Entry> entries = new ArrayList<>();
        for (Map<?, ?> raw : yaml.getMapList("settings")) {
            Object p = raw.get("plugin");
            Object k = raw.get("key");
            if (!(p instanceof String plugin) || !(k instanceof String key) || !raw.containsKey("value")) {
                this.plugin.getLogger().warning("Preset '" + id + "': an entry needs plugin, key and value, it was skipped");
                continue;
            }
            entries.add(new Preset.Entry(plugin, key, raw.get("value")));
        }
        if (entries.isEmpty()) {
            plugin.getLogger().warning("Preset '" + id + "' skipped: it lists no settings");
            return;
        }
        presets.put(id, new Preset(id, name, yaml.getString("description", ""), entries, custom));
    }

    public synchronized List<Preset> all() {
        return List.copyOf(presets.values());
    }

    public synchronized Optional<Preset> find(String id) {
        return Optional.ofNullable(presets.get(id.toLowerCase(Locale.ROOT)));
    }

    // ------------------------------------------------------------------ preview

    /** Works out what the preset would do, without changing anything. */
    public Plan plan(Preset preset, Mode mode) {
        ConfigEditor editor = plugin.configEditor();
        List<Line> lines = new ArrayList<>();
        for (Preset.Entry entry : preset.entries()) {
            Setting setting = editor.settings(entry.plugin()).stream().filter(s -> s.key().equals(entry.key())).findFirst().orElse(null);
            if (setting == null) {
                lines.add(new Line(entry, null, Kind.MISSING, null, entry.value(), "not available on this server"));
                continue;
            }
            SettingParser.Parsed parsed = SettingParser.parse(setting, String.valueOf(entry.value()));
            if (!parsed.ok()) {
                lines.add(new Line(entry, setting, Kind.INVALID, editor.current(setting), entry.value(), parsed.error()));
                continue;
            }
            Object now = editor.current(setting);
            if (ConfigEditor.same(now, parsed.value())) {
                lines.add(new Line(entry, setting, Kind.SAME, now, parsed.value(), null));
            } else if (mode == Mode.KEEP_CUSTOM && !editor.isDefault(setting)) {
                lines.add(new Line(entry, setting, Kind.KEPT, now, parsed.value(), "custom"));
            } else {
                lines.add(new Line(entry, setting, Kind.CHANGE, now, parsed.value(), editor.isDefault(setting) ? null : "custom"));
            }
        }
        return new Plan(preset, mode, lines);
    }

    // ------------------------------------------------------------------ applying

    /**
     * Applies the changes of a plan. Stops at the first value that can't be written; what was already changed stays
     * recorded so {@link #rollback} can take it back.
     */
    public synchronized Result apply(CommandSender actor, Plan plan) {
        if (!actor.hasPermission(ConfigEditor.PERMISSION)) {
            return new Result(0, 0, "you may not change settings");
        }
        List<Map<String, Object>> undo = new ArrayList<>();
        int[] counts = new int[2];
        String[] error = new String[1];
        plugin.configEditor().batch(() -> {
            for (Line line : plan.changes()) {
                ConfigEditor.Outcome outcome = plugin.configEditor().put(actor, line.setting(), line.after());
                if (outcome.status() == ConfigEditor.Status.CHANGED) {
                    counts[0]++;
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("plugin", line.setting().plugin());
                    row.put("key", line.setting().key());
                    // The value the editor replaced, not the one seen when the plan was made: the file may have changed since.
                    row.put("before", outcome.before());
                    undo.add(row);
                } else if (outcome.status() != ConfigEditor.Status.UNCHANGED) {
                    counts[1]++;
                    error[0] = line.setting().name() + ": " + outcome.message();
                    break;
                }
            }
            return null;
        });
        int changed = counts[0];
        int failed = counts[1];
        if (!undo.isEmpty()) {
            remember(actor, plan.preset(), undo);
            plugin.nexus().audit().record(actor, plugin, "config.preset", plan.preset().id(), changed + " settings, mode " + plan.mode().name().toLowerCase(Locale.ROOT));
        }
        return new Result(changed, failed, error[0]);
    }

    // ------------------------------------------------------------------ history and rollback

    private Path historyFile() {
        return plugin.getDataFolder().toPath().resolve("preset-history.yml");
    }

    private YamlConfiguration history() {
        YamlConfiguration yaml = new YamlConfiguration();
        Path file = historyFile();
        if (Files.exists(file)) {
            try {
                yaml.load(file.toFile());
            } catch (IOException | InvalidConfigurationException e) {
                plugin.getLogger().warning("preset-history.yml could not be read, rollback is unavailable: " + e.getMessage());
            }
        }
        return yaml;
    }

    private void remember(CommandSender actor, Preset preset, List<Map<String, Object>> undo) {
        YamlConfiguration yaml = history();
        List<Map<?, ?>> entries = new ArrayList<>(yaml.getMapList("history"));
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("preset", preset.id());
        entry.put("name", preset.name());
        entry.put("by", actor.getName());
        entry.put("at", Instant.now().toString());
        entry.put("changes", undo);
        entries.add(entry);
        while (entries.size() > KEEP_HISTORY) {
            entries.remove(0);
        }
        yaml.set("history", entries);
        save(yaml);
    }

    private void save(YamlConfiguration yaml) {
        try {
            Files.createDirectories(plugin.getDataFolder().toPath());
            Path temp = historyFile().resolveSibling("preset-history.yml.tmp");
            Files.writeString(temp, yaml.saveToString(), StandardCharsets.UTF_8);
            Files.move(temp, historyFile(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save preset-history.yml: " + e.getMessage());
        }
    }

    /** The name of the preset a rollback would undo, if there is one. */
    public Optional<String> lastApplied() {
        List<Map<?, ?>> entries = history().getMapList("history");
        if (entries.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(String.valueOf(entries.get(entries.size() - 1).get("name")));
    }

    /** Puts back the values the last preset replaced. */
    public synchronized Result rollback(CommandSender actor) {
        if (!actor.hasPermission(ConfigEditor.PERMISSION)) {
            return new Result(0, 0, "you may not change settings");
        }
        YamlConfiguration yaml = history();
        List<Map<?, ?>> entries = new ArrayList<>(yaml.getMapList("history"));
        if (entries.isEmpty()) {
            return new Result(0, 0, "there is nothing to roll back");
        }
        Map<?, ?> last = entries.get(entries.size() - 1);
        List<Map<?, ?>> changes = new ArrayList<>();
        if (last.get("changes") instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    changes.add(m);
                }
            }
        }
        List<Map<?, ?>> left = new ArrayList<>();
        String[] errorOut = new String[1];
        int[] restoredOut = new int[1];
        plugin.configEditor().batch(() -> {
            for (int i = changes.size() - 1; i >= 0; i--) {
                Map<?, ?> change = changes.get(i);
                Setting setting = plugin.configEditor().find(String.valueOf(change.get("plugin")), String.valueOf(change.get("key"))).orElse(null);
                if (setting == null) {
                    left.add(0, change);
                    errorOut[0] = String.valueOf(change.get("key")) + " is not available any more";
                    continue;
                }
                ConfigEditor.Outcome outcome = plugin.configEditor().put(actor, setting, change.get("before"));
                if (outcome.ok()) {
                    restoredOut[0]++;
                } else {
                    left.add(0, change);
                    errorOut[0] = setting.name() + ": " + outcome.message();
                }
            }
            return null;
        });
        int restored = restoredOut[0];
        String error = errorOut[0];
        entries.remove(entries.size() - 1);
        if (!left.isEmpty()) {
            Map<String, Object> rest = new LinkedHashMap<>();
            rest.put("preset", last.get("preset"));
            rest.put("name", last.get("name"));
            rest.put("by", last.get("by"));
            rest.put("at", last.get("at"));
            rest.put("changes", left);
            entries.add(rest);
        }
        yaml.set("history", entries);
        save(yaml);
        plugin.nexus().audit().record(actor, plugin, "config.preset-rollback", String.valueOf(last.get("preset")), restored + " settings");
        return new Result(restored, left.size(), error);
    }
}
