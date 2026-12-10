package dev.nexus.pluginmanager.scan;

import dev.nexus.pluginmanager.JarDescriptor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Reads the descriptor of every jar in a plugins folder. Jars are only opened for reading; nothing is extracted,
 * loaded or executed. A descriptor larger than {@value #MAX_DESCRIPTOR_BYTES} bytes is treated as unreadable.
 */
public final class JarScanner {

    static final int MAX_DESCRIPTOR_BYTES = 1024 * 1024;

    /** The outcome of one scan. */
    public record Result(List<JarDescriptor> jars, List<String> unreadable) {
    }

    private JarScanner() {
    }

    /** Scans {@code pluginsFolder} (not its subfolders), the same place the server loads plugins from. */
    public static Result scan(File pluginsFolder) {
        List<JarDescriptor> jars = new ArrayList<>();
        List<String> unreadable = new ArrayList<>();
        File[] files = pluginsFolder == null ? null : pluginsFolder.listFiles(
                f -> f.isFile() && f.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".jar"));
        if (files == null) {
            return new Result(jars, unreadable);
        }
        Arrays.sort(files, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
        for (File file : files) {
            Optional<JarDescriptor> descriptor = read(file);
            if (descriptor.isPresent()) {
                jars.add(descriptor.get());
            } else {
                unreadable.add(file.getName());
            }
        }
        return new Result(jars, unreadable);
    }

    /** Reads one jar; empty when it has no usable descriptor. {@code paper-plugin.yml} wins over {@code plugin.yml}. */
    static Optional<JarDescriptor> read(File file) {
        try (ZipFile zip = new ZipFile(file)) {
            for (String descriptorName : new String[]{"paper-plugin.yml", "plugin.yml"}) {
                ZipEntry entry = zip.getEntry(descriptorName);
                if (entry == null) {
                    continue;
                }
                String text = readLimited(zip, entry);
                if (text == null) {
                    return Optional.empty();
                }
                YamlConfiguration yaml = new YamlConfiguration();
                yaml.loadFromString(text);
                String name = yaml.getString("name", "");
                if (name.isBlank()) {
                    return Optional.empty();
                }
                return Optional.of(new JarDescriptor(file.getName(), name.strip(), String.valueOf(yaml.get("version", "")),
                        descriptorName, hardDepends(yaml, descriptorName)));
            }
            return Optional.empty();
        } catch (IOException | InvalidConfigurationException | RuntimeException e) {
            return Optional.empty();
        }
    }

    private static String readLimited(ZipFile zip, ZipEntry entry) throws IOException {
        if (entry.getSize() > MAX_DESCRIPTOR_BYTES) {
            return null;
        }
        try (InputStream in = zip.getInputStream(entry)) {
            byte[] data = in.readNBytes(MAX_DESCRIPTOR_BYTES + 1);
            return data.length > MAX_DESCRIPTOR_BYTES ? null : new String(data, StandardCharsets.UTF_8);
        }
    }

    /**
     * Required plugins. {@code plugin.yml}: the {@code depend} list. {@code paper-plugin.yml}: entries under
     * {@code dependencies.server} whose {@code required} is true (the default when omitted).
     */
    private static List<String> hardDepends(YamlConfiguration yaml, String descriptorName) {
        List<String> out = new ArrayList<>();
        if (descriptorName.equals("plugin.yml")) {
            out.addAll(yaml.getStringList("depend"));
            return out;
        }
        ConfigurationSection server = yaml.getConfigurationSection("dependencies.server");
        if (server != null) {
            for (String dep : server.getKeys(false)) {
                ConfigurationSection options = server.getConfigurationSection(dep);
                if (options == null || options.getBoolean("required", true)) {
                    out.add(dep);
                }
            }
        }
        return out;
    }
}
