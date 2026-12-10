package dev.nexus.pluginmanager.integration;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Records of executed integration test runs, loaded from {@code verified-integrations.yml}. The file is written by the
 * live test run, never by hand and never by this plugin at runtime. An integration is shown as fully tested only when
 * a record exists for exactly the installed plugin version, with no failed checks, covering every check the adapter
 * makes today.
 */
public final class VerifiedRegistry {

    /** One recorded run. */
    public record Record(String pluginVersion, String server, String date, int passed, int failed) {
    }

    private final Map<String, List<Record>> records = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    /** An empty registry (nothing is fully tested). */
    public VerifiedRegistry() {
    }

    /** Loads a registry from a resource stream; unreadable data gives an empty registry rather than an error. */
    public static VerifiedRegistry load(InputStream stream) {
        VerifiedRegistry registry = new VerifiedRegistry();
        if (stream == null) {
            return registry;
        }
        try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(reader);
            ConfigurationSection verified = yaml.getConfigurationSection("verified");
            if (verified == null) {
                return registry;
            }
            for (String id : verified.getKeys(false)) {
                List<Record> list = new ArrayList<>();
                for (Map<?, ?> entry : verified.getMapList(id)) {
                    list.add(new Record(String.valueOf(entry.get("plugin-version")), String.valueOf(entry.get("server")),
                            String.valueOf(entry.get("date")), number(entry.get("checks-passed")),
                            number(entry.get("checks-failed"))));
                }
                registry.records.put(id, list);
            }
        } catch (IOException | RuntimeException e) {
            return new VerifiedRegistry();
        }
        return registry;
    }

    private static int number(Object value) {
        return value instanceof Number n ? n.intValue() : -1;
    }

    /** Adds a record (used by tests; the shipped file is produced by the live test run). */
    public void add(String id, Record record) {
        records.computeIfAbsent(id, k -> new ArrayList<>()).add(record);
    }

    /**
     * The record that proves {@code id} at {@code version}, if any: same version, no failures, and at least
     * {@code checkCount} checks passed.
     */
    public java.util.Optional<Record> proof(String id, String version, int checkCount) {
        return records.getOrDefault(id, List.of()).stream()
                .filter(r -> r.pluginVersion().equals(version) && r.failed() == 0 && r.passed() >= checkCount)
                .findFirst();
    }

    /** The versions that have any record, for the "tested on X, you run Y" note. */
    public List<String> testedVersions(String id) {
        return records.getOrDefault(id, List.of()).stream().map(Record::pluginVersion).distinct().toList();
    }
}
