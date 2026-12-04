package dev.nexus.core;

import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every Nexus plugin.yml must declare valid permissions: an invalid node is silently dropped by the server. */
class PluginYmlTest {

    @Test
    void everyPluginYmlHasValidPermissions() throws Exception {
        File root = new File("..").getCanonicalFile();
        File[] modules = root.listFiles(f -> f.isDirectory() && f.getName().startsWith("Nexus"));
        assertTrue(modules != null && modules.length >= 21, "modules not found from " + root);
        List<String> problems = new ArrayList<>();
        for (File module : modules) {
            File yml = new File(module, "src/main/resources/plugin.yml");
            if (!yml.isFile()) {
                problems.add(module.getName() + ": no plugin.yml");
                continue;
            }
            problems.addAll(check(module.getName(), Files.readString(yml.toPath())));
        }
        assertEquals(List.of(), problems);
    }

    @Test
    void aBrokenNodeIsFound() {
        String broken = """
                permissions:
                  a.admin:
                    default: op
                    children:
                      a.one: true
                      a.two:
                    description: misplaced
                    default: op
                """;
        assertTrue(!check("Test", broken).isEmpty());
    }

    /** Reads plugin.yml the way the server does (plain SnakeYAML, dots in keys are not paths). */
    @SuppressWarnings("unchecked")
    static List<String> check(String name, String text) {
        List<String> out = new ArrayList<>();
        Map<String, Object> yaml;
        try {
            yaml = new org.yaml.snakeyaml.Yaml().load(text);
        } catch (RuntimeException e) {
            out.add(name + ": plugin.yml does not parse: " + e.getMessage());
            return out;
        }
        Object permissions = yaml == null ? null : yaml.get("permissions");
        if (permissions == null) {
            return out;
        }
        try {
            // The same loader the server uses; it throws on a malformed node.
            Permission.loadPermissions((Map<?, ?>) permissions, "%s is invalid", PermissionDefault.OP);
        } catch (RuntimeException e) {
            out.add(name + ": " + e.getMessage() + (e.getCause() != null ? " (" + e.getCause().getMessage() + ")" : ""));
        }
        return out;
    }
}
