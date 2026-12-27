package dev.nexus.menus;

import dev.nexus.core.item.ItemParser;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Reads the default menus.yml of every module in the repository and checks what a server owner would otherwise only
 * find by opening each menu: layout size, characters without a definition, unknown presets, unreadable materials and
 * slots outside the menu. Every lint fails when it finds no files to read, so it cannot pass without checking anything.
 */
class MenuDefinitionsLintTest {

    @BeforeEach
    void start() {
        MockBukkit.mock();
    }

    @AfterEach
    void stop() {
        MockBukkit.unmock();
    }

    /** A module's name and the text of all its main Java sources. */
    private record Module(String name, String code) {
    }

    /** Actions every menu understands without a handler from the plugin. */
    private static final Set<String> BUILT_IN = Set.of("close", "back", "refresh", "previous-page", "next-page", "search",
            "clear-search", "confirm", "cancel");

    /** Menus a player leaves by choosing (or that only play an animation), so they have no close button. */
    private static final Set<String> NO_CLOSE = Set.of("NexusCrates:opening", "NexusDungeons:ready", "NexusLoot:needgreed",
            "NexusTrade:trade", "NexusMenus:menus.confirm");

    private static boolean hasClose(List<String> layout, ConfigurationSection own, ConfigurationSection preset) {
        for (ConfigurationSection items : new ConfigurationSection[]{own, preset}) {
            if (items == null) {
                continue;
            }
            for (String key : items.getKeys(false)) {
                ConfigurationSection def = items.getConfigurationSection(key);
                if (def == null || !"close".equals(def.getString("preset", def.getString("action")))) {
                    continue;
                }
                if (def.contains("slot") || def.contains("slots")
                        || key.length() == 1 && layout.stream().anyMatch(row -> row.indexOf(key.charAt(0)) >= 0)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String sourceOf(Path module) throws IOException {
        Path src = module.resolve("src/main/java");
        if (!Files.isDirectory(src)) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        try (Stream<Path> files = Files.walk(src)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                sb.append(Files.readString(f)).append('\n');
            }
        }
        return sb.toString();
    }

    /**
     * True when the code has the action as a string literal, or the start of one: several modules build names such as
     * {@code "dep" + amount} or {@code "upgrade-" + stat}.
     */
    private static boolean mentioned(String code, String action) {
        if (code.contains("\"" + action + "\"")) {
            return true;
        }
        String noDigits = action.replaceAll("\\d+$", "");
        int dash = action.lastIndexOf('-');
        String upToDash = dash > 0 ? action.substring(0, dash + 1) : null;
        return (!noDigits.isEmpty() && !noDigits.equals(action) && code.contains("\"" + noDigits))
                || (upToDash != null && code.contains("\"" + upToDash));
    }

    private static Path repoRoot() {
        Path here = new File("").getAbsoluteFile().toPath();
        Path root = Files.isDirectory(here.resolve("NexusCore")) ? here : here.getParent();
        assertTrue(root != null && Files.isDirectory(root.resolve("NexusMenus")), "module folders not found from " + here);
        return root;
    }

    /** The module folders of the repository. Only these are read, not other checkouts below the root. */
    private static List<Path> modules(Path root) throws IOException {
        try (Stream<Path> dirs = Files.list(root)) {
            return dirs.filter(p -> Files.isDirectory(p) && p.getFileName().toString().startsWith("Nexus")).sorted().toList();
        }
    }

    @Test
    void everyDefaultMenuIsWellFormed() throws IOException {
        Path root = repoRoot();
        YamlConfiguration shared = YamlConfiguration.loadConfiguration(root.resolve("NexusMenus/src/main/resources/menus.yml").toFile());
        ConfigurationSection presets = shared.getConfigurationSection("presets");
        ConfigurationSection layoutPresets = shared.getConfigurationSection("layout-presets");
        List<String> problems = new ArrayList<>();
        int menus = 0;
        int scanned = 0;
        for (Path module : modules(root)) {
            Path file = module.resolve("src/main/resources/menus.yml");
            if (!Files.isRegularFile(file)) {
                continue;
            }
            scanned++;
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file.toFile());
            menus += check(new Module(module.getFileName().toString(), sourceOf(module)), yaml, "", presets, layoutPresets, problems, 0);
        }
        assertTrue(scanned > 0, "no menus.yml found below " + root);
        System.out.println("menu lint: " + menus + " menus, " + problems.size() + " problems");
        problems.forEach(p -> System.out.println("  " + p));
        assertTrue(problems.isEmpty(), problems.size() + " menu definition problems:\n" + String.join("\n", problems));
    }

    private static int check(Module module, ConfigurationSection parent, String prefix, ConfigurationSection presets,
                             ConfigurationSection layoutPresets, List<String> problems, int depth) {
        int count = 0;
        if (depth > 3) {
            return 0;
        }
        for (String key : parent.getKeys(false)) {
            if (depth == 0 && Set.of("presets", "layout-presets", "sounds", "status").contains(key)) {
                continue;
            }
            ConfigurationSection child = parent.getConfigurationSection(key);
            if (child == null) {
                continue;
            }
            String path = prefix.isEmpty() ? key : prefix + "." + key;
            if (child.isList("layout") || child.isString("layout-preset")) {
                count++;
                checkMenu(module, path, child, presets, layoutPresets, problems);
            } else {
                count += check(module, child, path, presets, layoutPresets, problems, depth + 1);
            }
        }
        return count;
    }

    private static void checkMenu(Module module, String menuPath, ConfigurationSection menu, ConfigurationSection presets,
                                  ConfigurationSection layoutPresets, List<String> problems) {
        String id = module.name() + ":" + menuPath;
        List<String> layout = new ArrayList<>(menu.getStringList("layout"));
        ConfigurationSection items = menu.getConfigurationSection("items");
        Set<String> itemKeys = new java.util.HashSet<>(items == null ? Set.of() : items.getKeys(false));
        String lp = menu.getString("layout-preset");
        if (lp != null) {
            ConfigurationSection preset = layoutPresets == null ? null : layoutPresets.getConfigurationSection(lp);
            if (preset == null) {
                problems.add(id + ": layout-preset '" + lp + "' does not exist");
            } else {
                if (layout.isEmpty()) {
                    layout = preset.getStringList("layout");
                }
                if (preset.getConfigurationSection("items") != null) {
                    itemKeys.addAll(preset.getConfigurationSection("items").getKeys(false));
                }
            }
        }
        if (layout.isEmpty()) {
            return; // sized by 'rows', no layout to check
        }
        if (layout.size() > 6) {
            problems.add(id + ": layout has " + layout.size() + " rows (the menu shows 6)");
        }
        for (String row : layout) {
            if (row.length() > 9) {
                problems.add(id + ": row '" + row + "' is longer than 9 characters and is cut off");
            } else if (row.length() < 9) {
                problems.add(id + ": row '" + row + "' is shorter than 9 characters, the last slots stay empty");
            }
        }
        if (!NO_CLOSE.contains(id) && !hasClose(layout, items,
                lp == null || layoutPresets == null ? null : layoutPresets.getConfigurationSection(lp + ".items"))) {
            problems.add(id + ": no close button in the layout");
        }
        int rows = Math.min(6, layout.size());
        if (items != null) {
            for (String key : items.getKeys(false)) {
                ConfigurationSection def = items.getConfigurationSection(key);
                if (def == null) {
                    continue;
                }
                String preset = def.getString("preset");
                if (preset != null && (presets == null || !presets.isConfigurationSection(preset.toLowerCase()))) {
                    problems.add(id + ": item '" + key + "' uses unknown preset '" + preset + "'");
                }
                if (def.contains("material") && ItemParser.parseMaterial(def.getString("material")) == null) {
                    problems.add(id + ": item '" + key + "' has unknown material '" + def.getString("material") + "'");
                }
                if (preset == null && !def.contains("material") && !def.contains("slot") && key.length() == 1) {
                    problems.add(id + ": item '" + key + "' has no material or preset");
                }
                String action = def.getString("action", "").trim();
                if (!action.isEmpty() && !action.contains(":") && !BUILT_IN.contains(action.toLowerCase())
                        && !mentioned(module.code(), action)) {
                    problems.add(id + ": item '" + key + "' has action '" + action + "' that no code in the module mentions");
                }
                if (def.isInt("slot") && (def.getInt("slot") < 0 || def.getInt("slot") >= rows * 9)) {
                    problems.add(id + ": item '" + key + "' uses slot " + def.getInt("slot") + " outside the " + rows + "-row menu");
                }
                for (Object o : def.getList("slots", List.of())) {
                    if (o instanceof Number n && (n.intValue() < 0 || n.intValue() >= rows * 9)) {
                        problems.add(id + ": item '" + key + "' lists slot " + n + " outside the " + rows + "-row menu");
                    }
                }
            }
        }
    }

    /** YAML 1.1 reads an unquoted on, off, yes or no as a boolean, so a key written that way cannot be found by name. */
    @Test
    void noResourceFileUsesAnUnquotedBooleanWordAsAKey() throws IOException {
        Path root = repoRoot();
        java.util.regex.Pattern bad = java.util.regex.Pattern.compile("^\\s*(on|off|yes|no|On|Off|Yes|No|ON|OFF|YES|NO)\\s*:");
        List<String> found = new ArrayList<>();
        int scanned = 0;
        for (Path module : modules(root)) {
            Path resources = module.resolve("src/main/resources");
            if (!Files.isDirectory(resources)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(resources)) {
                for (Path f : files.filter(p -> p.getFileName().toString().endsWith(".yml")).toList()) {
                    scanned++;
                    List<String> lines = Files.readAllLines(f);
                    for (int i = 0; i < lines.size(); i++) {
                        if (bad.matcher(lines.get(i)).find()) {
                            found.add(root.relativize(f) + ":" + (i + 1) + "  " + lines.get(i).trim());
                        }
                    }
                }
            }
        }
        System.out.println("boolean key lint: " + scanned + " files, " + found.size() + " problems");
        assertTrue(scanned > 0, "no resource .yml files found below " + root);
        assertTrue(found.isEmpty(), "Quote these keys (\"on\": ...):\n" + String.join("\n", found));
    }

    /** A message key that a command sends but no messages.yml defines shows the player "Missing message: ...". */
    @Test
    void everyMessageKeyACommandSendsIsDefined() throws IOException {
        Path root = repoRoot();
        java.util.regex.Pattern call = java.util.regex.Pattern.compile(
                "\\b(?:reply|send)\\s*\\(\\s*(?:[A-Za-z_.()]+\\s*,\\s*)?\"([a-z][a-z0-9_-]*(?:\\.[a-z0-9_-]+)+)\"\\s*[,)]");
        Set<String> shared = new java.util.HashSet<>();
        for (String m : List.of("NexusCore", "NexusMenus")) {
            shared.addAll(YamlConfiguration.loadConfiguration(root.resolve(m + "/src/main/resources/messages.yml").toFile()).getKeys(true));
        }
        List<String> missing = new ArrayList<>();
        int scanned = 0;
        for (Path module : modules(root)) {
            Path messages = module.resolve("src/main/resources/messages.yml");
            Set<String> keys = Files.isRegularFile(messages)
                    ? YamlConfiguration.loadConfiguration(messages.toFile()).getKeys(true) : Set.of();
            Path src = module.resolve("src/main/java");
            if (!Files.isDirectory(src)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(src)) {
                for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                    scanned++;
                    java.util.regex.Matcher matcher = call.matcher(Files.readString(f));
                    while (matcher.find()) {
                        String key = matcher.group(1);
                        if (!keys.contains(key) && !shared.contains(key)) {
                            missing.add(module.getFileName() + " " + f.getFileName() + ": " + key);
                        }
                    }
                }
            }
        }
        assertTrue(scanned > 0, "no Java sources found below " + root);
        System.out.println("message lint: " + scanned + " files, " + missing.size() + " missing");
        missing.forEach(m -> System.out.println("  " + m));
        assertTrue(missing.isEmpty(), "Message keys that are sent but not defined:\n" + String.join("\n", missing));
    }
}
