package dev.nexus.core.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;

/**
 * A YAML file in a plugin's data folder, backed by a bundled default.
 * <p>
 * On load the bundled default is copied out if the file is missing, and any keys present in the
 * default but missing from the user's file are added (existing values are never overwritten).
 * If the user's file is invalid YAML an error naming the file and the line is logged, and a typo never prevents the
 * server from starting: on the first load the bundled defaults are used, on a reload the settings loaded before are
 * kept (so a typo during a reload never silently resets a configured server to defaults).
 */
@dev.nexus.core.api.ApiStatus.Stable
public final class ConfigFile {

    /** The key in a file that records which {@link ConfigMigration}s it has. */
    public static final String VERSION_KEY = "config-version";

    private final Plugin plugin;
    private final String resourcePath;
    private final File file;
    private YamlConfiguration config = new YamlConfiguration();
    private YamlConfiguration defaults;
    private final boolean mergeDefaults;
    private final List<ConfigMigration> migrations;
    private boolean loadedFromFile;
    private volatile String error;

    ConfigFile(Plugin plugin, String resourcePath) {
        this(plugin, resourcePath, true);
    }

    /**
     * @param mergeDefaults false for content files (kits, crates, quests, shop items): the bundled copy is only
     *                      written when the file is missing, so entries the owner deleted never come back
     */
    ConfigFile(Plugin plugin, String resourcePath, boolean mergeDefaults) {
        this(plugin, resourcePath, mergeDefaults, List.of());
    }

    ConfigFile(Plugin plugin, String resourcePath, boolean mergeDefaults, List<ConfigMigration> migrations) {
        this.plugin = plugin;
        this.resourcePath = resourcePath;
        this.file = new File(plugin.getDataFolder(), resourcePath);
        this.mergeDefaults = mergeDefaults;
        List<ConfigMigration> sorted = new java.util.ArrayList<>(migrations);
        sorted.sort(java.util.Comparator.comparingInt(ConfigMigration::version));
        this.migrations = List.copyOf(sorted);
        reload();
    }

    /** Reloads the file from disk, merging in any new default keys. */
    public synchronized void reload() {
        defaults = loadDefaults();
        if (!file.exists()) {
            if (defaults != null) {
                writeBundledCopy();
            } else {
                File parent = file.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    plugin.getLogger().warning("Could not create directory " + parent);
                }
            }
        }
        YamlConfiguration loaded = new YamlConfiguration();
        if (file.exists()) {
            try {
                loaded.load(file);
            } catch (IOException | InvalidConfigurationException e) {
                error = describe(e);
                if (loadedFromFile) {
                    plugin.getLogger().severe("Invalid YAML in " + resourcePath + " (" + error
                            + "); keeping the settings loaded before. Fix the file and reload.");
                } else {
                    plugin.getLogger().severe("Invalid YAML in " + resourcePath + " (" + error
                            + "); using built-in defaults until it is fixed.");
                    config = defaults != null ? defaults : new YamlConfiguration();
                }
                return;
            }
        }
        error = null;
        if (file.exists()) {
            loadedFromFile = true;
        }
        boolean migrated = file.exists() && migrate(loaded);
        if (!mergeDefaults && file.exists()) {
            if (migrated) {
                saveWithBackup(loaded);
            }
            config = loaded;
            return;
        }
        if (defaults != null) {
            boolean changed = false;
            for (String key : defaults.getKeys(true)) {
                boolean section = defaults.isConfigurationSection(key);
                if (section && !defaults.getConfigurationSection(key).getKeys(false).isEmpty()) {
                    continue; // filled sections are created by their keys
                }
                if (!loaded.contains(key, true)) {
                    if (section) {
                        loaded.createSection(key); // an empty map like "world-limits: {}" so the option is visible
                    } else {
                        loaded.set(key, defaults.get(key));
                    }
                    List<String> comments = defaults.getComments(key);
                    if (!comments.isEmpty()) {
                        loaded.setComments(key, comments);
                    }
                    changed = true;
                }
            }
            loaded.setDefaults(defaults);
            if (changed || migrated) {
                saveWithBackup(loaded);
            }
        } else if (migrated) {
            saveWithBackup(loaded);
        }
        config = loaded;
    }

    /** The YAML problem from the last load ("line 123, column 3: ..."), or null when the file loaded fine. */
    public String error() {
        return error;
    }

    /** A one-line description of a YAML error: SnakeYAML's position and problem, without the stack trace. */
    private static String describe(Exception e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        java.util.regex.Matcher pos = java.util.regex.Pattern.compile("line (\\d+), column (\\d+)").matcher(m);
        String first = m.strip().split("\\R")[0].strip();
        String problem = first;
        for (String line : m.split("\\R")) {
            String t = line.strip();
            if (!t.isEmpty() && !t.startsWith("in ") && !t.startsWith("^") && !t.contains("line ") && !t.startsWith("while ")) {
                problem = t;
            }
        }
        return pos.find() ? "line " + pos.group(1) + ", column " + pos.group(2) + ": " + problem : first;
    }

    private void writeBundledCopy() {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            plugin.getLogger().warning("Could not create directory " + parent);
        }
        try (InputStream in = openBundled()) {
            if (in != null) {
                java.nio.file.Files.copy(in, file.toPath());
            }
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not write default " + resourcePath, e);
        }
    }

    /**
     * Opens the bundled default file from the plugin's own JAR (or class directory). Reading from the plugin's
     * code source instead of the class loader guarantees the right file even when several plugins share a class
     * path (as in tests), since every Nexus plugin ships a config.yml and messages.yml.
     */
    private InputStream openBundled() throws IOException {
        String name = resourcePath.replace(File.separatorChar, '/');
        try {
            // Walk up the hierarchy: test frameworks may load a generated subclass without a code source.
            java.security.CodeSource source = null;
            for (Class<?> c = plugin.getClass(); c != null && source == null; c = c.getSuperclass()) {
                java.security.CodeSource cs = c.getProtectionDomain().getCodeSource();
                if (cs != null && cs.getLocation() != null) {
                    source = cs;
                }
            }
            if (source != null) {
                java.nio.file.Path base = java.nio.file.Path.of(source.getLocation().toURI());
                if (java.nio.file.Files.isDirectory(base)) {
                    java.nio.file.Path f = base.resolve(name);
                    if (java.nio.file.Files.isRegularFile(f)) {
                        return java.nio.file.Files.newInputStream(f);
                    }
                } else if (java.nio.file.Files.isRegularFile(base)) {
                    try (java.util.jar.JarFile jar = new java.util.jar.JarFile(base.toFile())) {
                        java.util.jar.JarEntry entry = jar.getJarEntry(name);
                        if (entry != null) {
                            try (InputStream in = jar.getInputStream(entry)) {
                                return new java.io.ByteArrayInputStream(in.readAllBytes());
                            }
                        }
                    }
                }
            }
        } catch (java.net.URISyntaxException | IllegalArgumentException | SecurityException e) {
            // fall back to the class loader below
        }
        return plugin.getResource(name);
    }

    private YamlConfiguration loadDefaults() {
        try (InputStream in = openBundled()) {
            if (in == null) {
                return null;
            }
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not read bundled " + resourcePath, e);
            return null;
        }
    }

    /**
     * Runs the migrations the user's file doesn't have yet ({@code config-version} lower than theirs).
     * @return true when the file changed
     */
    private boolean migrate(YamlConfiguration loaded) {
        if (migrations.isEmpty()) {
            return false;
        }
        int from = loaded.getInt(VERSION_KEY, 0);
        boolean changed = false;
        for (ConfigMigration m : migrations) {
            if (m.version() <= from) {
                continue;
            }
            try {
                m.action().accept(loaded);
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.SEVERE, "Config migration " + resourcePath + " v" + m.version() + " ("
                        + m.description() + ") failed; the file was left as it was.", e);
                return changed;
            }
            loaded.set(VERSION_KEY, m.version());
            plugin.getLogger().info("Updated " + resourcePath + " to config-version " + m.version() + ": " + m.description());
            changed = true;
        }
        return changed;
    }

    /** Copies the file on disk to plugins/<Plugin>/backups/config/ (newest 5 per file kept), then writes {@code yaml}. */
    private void saveWithBackup(YamlConfiguration yaml) {
        try {
            if (file.exists()) {
                File dir = new File(plugin.getDataFolder(), "backups/config");
                if (!dir.exists() && !dir.mkdirs()) {
                    throw new IOException("Could not create " + dir);
                }
                String base = resourcePath.replace('/', '_').replace('\\', '_');
                String stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter
                        .ofPattern("yyyyMMdd-HHmmss", java.util.Locale.ROOT));
                File copy = new File(dir, base + "." + stamp + ".bak");
                java.nio.file.Files.copy(file.toPath(), copy.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                File[] old = dir.listFiles((d, n) -> n.startsWith(base + ".") && n.endsWith(".bak"));
                if (old != null && old.length > 5) {
                    java.util.Arrays.sort(old, java.util.Comparator.comparing(File::getName));
                    for (int i = 0; i < old.length - 5; i++) {
                        old[i].delete();
                    }
                }
            }
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not save " + file.getName(), e);
        }
    }

    /** Saves the in-memory configuration to disk. */
    public synchronized void save() {
        try {
            config.save(file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not save " + file.getName(), e);
        }
    }

    /** The bundled defaults, or null when the plugin ships none. @since 2.0 */
    public synchronized YamlConfiguration defaults() {
        return defaults;
    }

    /** True for settings files (missing keys are filled from the defaults), false for content files. @since 2.0 */
    public boolean mergesDefaults() {
        return mergeDefaults;
    }

    /** The path inside the plugin folder, e.g. {@code menus.yml}. @since 2.0 */
    public String path() {
        return resourcePath;
    }

    public Plugin plugin() {
        return plugin;
    }

    public YamlConfiguration raw() {
        return config;
    }

    public File file() {
        return file;
    }

    public String getString(String path, String def) {
        return config.getString(path, def);
    }

    /**
     * A one-word option such as {@code mode: off}. YAML reads unquoted on/off/yes/no as true/false, so
     * {@link #getString} would return "false"; this returns "on" or "off" for those instead, lower case.
     * @since 2.0
     */
    public String getWord(String path, String def) {
        Object raw = config.get(path);
        if (raw instanceof Boolean b) {
            return b ? "on" : "off";
        }
        String value = raw == null ? def : String.valueOf(raw);
        return value == null ? null : value.trim().toLowerCase(java.util.Locale.ROOT);
    }

    public int getInt(String path, int def) {
        return config.getInt(path, def);
    }

    public long getLong(String path, long def) {
        return config.getLong(path, def);
    }

    public double getDouble(String path, double def) {
        return config.getDouble(path, def);
    }

    public boolean getBoolean(String path, boolean def) {
        return config.getBoolean(path, def);
    }

    public List<String> getStringList(String path) {
        return config.getStringList(path);
    }

    public ConfigurationSection getSection(String path) {
        return config.getConfigurationSection(path);
    }

    public Set<String> getKeys(String path) {
        ConfigurationSection section = config.getConfigurationSection(path);
        return section == null ? Collections.emptySet() : section.getKeys(false);
    }

    public void set(String path, Object value) {
        config.set(path, value);
    }
}
