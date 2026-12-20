package dev.nexus.menus.studio;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Reads and writes menu customisations under {@code customizations/<Plugin>/<menu>.yml}.
 * <p>
 * A file that fails validation is reported in {@link #errors()} and ignored, so the menu falls back to the plugin's
 * own definition; the file itself is left where it is for the owner to fix. Every save and reset first copies the
 * previous file into {@code backups/<Plugin>/<menu>/} (newest {@value #KEEP_BACKUPS} kept), and writes go through a
 * temporary file and an atomic move so a crash cannot leave half a file behind.
 */
public final class MenuCustomizationStore {

    public static final int KEEP_BACKUPS = 10;
    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");

    private final Path root;
    private final Logger log;
    private final Map<String, MenuCustomization> cache = new ConcurrentHashMap<>();
    private final Map<String, String> errors = new ConcurrentHashMap<>();
    /** Millisecond stamp of the last backup name, so two saves in the same millisecond cannot share a name. */
    private long lastStamp;

    public MenuCustomizationStore(Path dataFolder, Logger log) {
        this.root = dataFolder;
        this.log = log;
    }

    private Path dir() {
        return root.resolve("customizations");
    }

    private Path backupDir(String plugin, String menu) {
        return root.resolve("backups").resolve(plugin).resolve(menu);
    }

    private static String key(String plugin, String menu) {
        return plugin + ":" + menu;
    }

    /** True for names that are safe as a folder or file name (no separators, no traversal). */
    public static boolean safeName(String name) {
        return name != null && SAFE.matcher(name).matches() && !name.contains("..");
    }

    private Path file(String plugin, String menu) {
        if (!safeName(plugin) || !safeName(menu)) {
            throw new IllegalArgumentException("Unsafe plugin or menu name: " + plugin + " / " + menu);
        }
        return dir().resolve(plugin).resolve(menu + ".yml");
    }

    // ---------------------------------------------------------------- reading

    /** Loads every file from disk, replacing what was cached. */
    public synchronized void load() {
        Map<String, MenuCustomization> fresh = new ConcurrentHashMap<>();
        Map<String, String> failed = new ConcurrentHashMap<>();
        if (Files.isDirectory(dir())) {
            try (Stream<Path> plugins = Files.list(dir())) {
                for (Path pluginDir : plugins.filter(Files::isDirectory).toList()) {
                    String plugin = pluginDir.getFileName().toString();
                    try (Stream<Path> files = Files.list(pluginDir)) {
                        for (Path f : files.filter(p -> p.getFileName().toString().endsWith(".yml")).toList()) {
                            String name = f.getFileName().toString();
                            String menu = name.substring(0, name.length() - 4);
                            try {
                                fresh.put(key(plugin, menu), read(f));
                            } catch (IOException | InvalidConfigurationException | IllegalArgumentException e) {
                                failed.put(key(plugin, menu), e.getMessage());
                                log.severe("Ignoring GUI customisation " + plugin + "/" + name + ": " + e.getMessage()
                                        + " (the menu uses the plugin's own layout until the file is fixed)");
                            }
                        }
                    }
                }
            } catch (IOException e) {
                log.severe("Could not read the GUI customisations folder: " + e.getMessage());
            }
        }
        cache.clear();
        cache.putAll(fresh);
        errors.clear();
        errors.putAll(failed);
    }

    private static MenuCustomization read(Path file) throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(Files.readString(file, StandardCharsets.UTF_8));
        return MenuCustomization.parse(yaml);
    }

    public Optional<MenuCustomization> find(String plugin, String menu) {
        return Optional.ofNullable(cache.get(key(plugin, menu)));
    }

    public boolean isCustomized(String plugin, String menu) {
        return cache.containsKey(key(plugin, menu));
    }

    /** Files that failed to load, keyed {@code Plugin:menu}, with the reason. */
    public Map<String, String> errors() {
        return Map.copyOf(errors);
    }

    // ---------------------------------------------------------------- writing

    /**
     * Writes a customisation. An empty one removes the file instead. Blocking file access: call it off the main thread.
     */
    public synchronized void save(String plugin, String menu, MenuCustomization customization) throws IOException {
        Path target = file(plugin, menu);
        if (customization.isEmpty()) {
            reset(plugin, menu);
            return;
        }
        // The text is validated by reading it back before it replaces anything.
        String text = customization.toYaml(menu).saveToString();
        try {
            YamlConfiguration check = new YamlConfiguration();
            check.loadFromString(text);
            MenuCustomization.parse(check);
        } catch (InvalidConfigurationException | IllegalArgumentException e) {
            throw new IOException("Refusing to write an invalid customisation: " + e.getMessage(), e);
        }
        Files.createDirectories(target.getParent());
        backup(plugin, menu, target);
        Path temp = Files.createTempFile(target.getParent(), menu + "-", ".tmp");
        try {
            Files.writeString(temp, text, StandardCharsets.UTF_8);
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
        cache.put(key(plugin, menu), customization);
        errors.remove(key(plugin, menu));
    }

    // ---------------------------------------------------------------- export and import

    /** A customisation read from an export file, with the menu it was made for. */
    public record Exported(String plugin, String menu, MenuCustomization customization) {
    }

    private static final Pattern EXPORT_FILE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}\\.yml");

    private Path exportDir() {
        return root.resolve("exports");
    }

    /** Writes the saved customisation of a menu to {@code exports/<Plugin>.<menu>.yml} and returns the file name. */
    public synchronized String export(String plugin, String menu) throws IOException {
        MenuCustomization saved = cache.get(key(plugin, menu));
        if (saved == null) {
            throw new IOException(plugin + "/" + menu + " has no saved customisation to export");
        }
        file(plugin, menu); // checks the names
        String name = plugin + "." + menu + ".yml";
        Files.createDirectories(exportDir());
        Files.writeString(exportDir().resolve(name), saved.toYaml(plugin, menu).saveToString(), StandardCharsets.UTF_8);
        return name;
    }

    /** Names of the files in the exports folder, sorted. */
    public List<String> exportNames() {
        if (!Files.isDirectory(exportDir())) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(exportDir())) {
            return s.map(p -> p.getFileName().toString()).filter(n -> EXPORT_FILE.matcher(n).matches()).sorted().toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /**
     * Reads and validates an export file from the exports folder. Nothing is changed; apply the result with
     * {@link #save}.
     */
    public Exported readExport(String fileName) throws IOException {
        if (!EXPORT_FILE.matcher(fileName).matches() || fileName.contains("..")) {
            throw new IOException("Not a usable file name: " + fileName);
        }
        Path file = exportDir().resolve(fileName);
        if (!Files.isRegularFile(file)) {
            throw new IOException("No file " + fileName + " in plugins/NexusMenus/exports");
        }
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(Files.readString(file, StandardCharsets.UTF_8));
            String plugin = yaml.getString("plugin");
            String menu = yaml.getString("menu");
            if (!safeName(plugin) || !safeName(menu)) {
                throw new IOException(fileName + " does not name the plugin and menu it belongs to");
            }
            return new Exported(plugin, menu, MenuCustomization.parse(yaml));
        } catch (InvalidConfigurationException | IllegalArgumentException e) {
            throw new IOException(fileName + " is not a valid customisation: " + e.getMessage(), e);
        }
    }

    /** Reads one backup file without restoring it. */
    public MenuCustomization readBackup(Path backup) throws IOException {
        try {
            return read(backup);
        } catch (InvalidConfigurationException | IllegalArgumentException e) {
            throw new IOException("That backup is not a valid customisation: " + e.getMessage(), e);
        }
    }

    /** Removes the customisation (the previous file is backed up first). */
    public synchronized void reset(String plugin, String menu) throws IOException {
        Path target = file(plugin, menu);
        if (Files.exists(target)) {
            backup(plugin, menu, target);
            Files.delete(target);
        }
        cache.remove(key(plugin, menu));
        errors.remove(key(plugin, menu));
    }

    private void backup(String plugin, String menu, Path target) throws IOException {
        if (!Files.exists(target)) {
            return;
        }
        Path dir = backupDir(plugin, menu);
        Files.createDirectories(dir);
        lastStamp = Math.max(System.currentTimeMillis(), lastStamp + 1);
        String stamp = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(lastStamp), java.time.ZoneOffset.UTC).format(STAMP);
        Files.copy(target, dir.resolve(stamp + ".yml"));
        List<Path> all = backups(plugin, menu);
        for (int i = KEEP_BACKUPS; i < all.size(); i++) {
            Files.deleteIfExists(all.get(i));
        }
    }

    /** Backups of one menu, newest first. */
    public List<Path> backups(String plugin, String menu) throws IOException {
        Path dir = backupDir(plugin, menu);
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(dir)) {
            List<Path> out = new ArrayList<>(s.filter(p -> p.getFileName().toString().endsWith(".yml")).toList());
            out.sort(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed());
            return out;
        }
    }

    /**
     * Brings back a backup (0 = newest). The file being replaced is backed up too, so a restore can be undone.
     *
     * @return the restored customisation
     */
    public synchronized MenuCustomization restore(String plugin, String menu, int index) throws IOException {
        List<Path> all = backups(plugin, menu);
        if (index < 0 || index >= all.size()) {
            throw new IOException("No backup number " + index + " for " + plugin + "/" + menu);
        }
        MenuCustomization restored;
        try {
            restored = read(all.get(index));
        } catch (InvalidConfigurationException | IllegalArgumentException e) {
            throw new IOException("That backup is not a valid customisation: " + e.getMessage(), e);
        }
        save(plugin, menu, restored);
        return restored;
    }
}
