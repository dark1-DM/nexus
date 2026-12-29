package dev.nexus.permissions;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A node misspelled in roles.yml gives a rank that silently lacks a permission. */
class RoleTemplateNodesTest {

    private static final Pattern NUMBERED = Pattern.compile("(.+\\.)\\d+");

    @Test
    void everyNodeOfTheShippedRolesExists() throws IOException {
        Path here = new File("").getAbsoluteFile().toPath();
        Path root = Files.isDirectory(here.resolve("NexusCore")) ? here : here.getParent();
        Set<String> declared = new HashSet<>();
        java.util.Map<String, Set<String>> children = new java.util.HashMap<>();
        StringBuilder sources = new StringBuilder();
        List<Path> modules;
        try (Stream<Path> dirs = Files.list(root)) {
            modules = dirs.filter(p -> p.getFileName().toString().startsWith("Nexus") && Files.isDirectory(p.resolve("src/main"))).toList();
        }
        for (Path module : modules) {
            File plugin = module.resolve("src/main/resources/plugin.yml").toFile();
            if (plugin.isFile()) {
                YamlConfiguration yaml = new YamlConfiguration();
                yaml.options().pathSeparator('/');
                try {
                    yaml.load(plugin);
                } catch (org.bukkit.configuration.InvalidConfigurationException e) {
                    throw new AssertionError(plugin + " is not valid", e);
                }
                if (yaml.isConfigurationSection("permissions")) {
                    declared.addAll(yaml.getConfigurationSection("permissions").getKeys(false));
                    for (String node : yaml.getConfigurationSection("permissions").getKeys(false)) {
                        var kids = yaml.getConfigurationSection("permissions/" + node + "/children");
                        if (kids != null) {
                            children.put(node, kids.getKeys(false));
                        }
                    }
                }
            }
            try (Stream<Path> files = Files.walk(module.resolve("src/main"))) {
                for (Path f : files.filter(p -> p.toString().endsWith(".java")
                        || p.toString().endsWith(".yml") && !p.endsWith("roles.yml")).toList()) {
                    sources.append(Files.readString(f)).append('\n');
                }
            }
        }
        assertTrue(declared.size() > 100, "plugin.yml files not found below " + root);

        YamlConfiguration roles = YamlConfiguration.loadConfiguration(root.resolve("NexusPermissions/src/main/resources/roles.yml").toFile());
        List<String> unknown = new ArrayList<>();
        for (String role : roles.getConfigurationSection("templates").getKeys(false)) {
            for (String node : roles.getStringList("templates." + role + ".permissions")) {
                // Nodes named in a config file (a kit, a rank reward) and numbered limits are not in any plugin.yml.
                var numbered = NUMBERED.matcher(node);
                boolean known = node.equals("@admin") || declared.contains(node) || sources.indexOf("\"" + node + "\"") >= 0
                        || numbered.matches() && sources.indexOf("\"" + numbered.group(1) + "\"") >= 0;
                if (!known) {
                    unknown.add(role + ": " + node);
                }
            }
        }
        assertFalse(roles.getConfigurationSection("templates").getKeys(false).isEmpty());

        // The escalation guard only lets someone create a role whose every permission they hold themselves.
        java.util.ArrayDeque<String> open = new java.util.ArrayDeque<>(roles.getStringList("templates.owner.permissions"));
        declared.stream().filter(n -> n.matches("nexus[a-z]+\\.admin")).forEach(open::add);
        Set<String> owner = new HashSet<>();
        while (!open.isEmpty()) {
            String node = open.pop();
            if (owner.add(node)) {
                open.addAll(children.getOrDefault(node, Set.of()));
            }
        }
        for (String role : roles.getConfigurationSection("templates").getKeys(false)) {
            for (String node : roles.getStringList("templates." + role + ".permissions")) {
                assertTrue(node.equals("@admin") || owner.contains(node), "an Owner could not create " + role + ": lacks " + node);
            }
        }
        assertTrue(unknown.isEmpty(), "Unknown permission nodes in roles.yml: " + unknown);
    }
}
