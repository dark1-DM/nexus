package dev.nexus.pluginmanager.config;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Finds the configuration files in a plugin's data folder and checks YAML syntax. Everything here only reads.
 * Only text configuration formats are included; databases, jars, logs, caches and per-player data folders are skipped
 * because they are not configuration and can be huge.
 */
public final class ConfigScanner {

    /** File extensions treated as configuration. */
    public static final Set<String> EXTENSIONS = Set.of("yml", "yaml", "json", "properties", "conf", "toml", "txt", "xml", "cfg", "ini");

    /** Folder names (any case) that are never entered. */
    public static final Set<String> SKIPPED_FOLDERS = Set.of("backups", "backup", "logs", "log", "libs", "lib", "cache", "temp", "tmp",
            "playerdata", "userdata", "players", "database", "databases", "storage", "worlds", "schematics");

    private static final int MAX_DEPTH = 4;

    /** The scan result. */
    public record Result(List<ConfigFileInfo> files, long totalBytes, boolean truncated) {
    }

    private ConfigScanner() {
    }

    /**
     * Lists configuration files under {@code root}.
     *
     * @param maxFiles     stop after this many files
     * @param maxFileBytes files larger than this are left out
     */
    public static Result scan(Path root, int maxFiles, long maxFileBytes) {
        List<ConfigFileInfo> files = new ArrayList<>();
        long[] total = {0};
        boolean[] truncated = {false};
        if (root == null || !Files.isDirectory(root)) {
            return new Result(files, 0, false);
        }
        try {
            Files.walkFileTree(root, Set.of(), MAX_DEPTH, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (!dir.equals(root) && (attrs.isSymbolicLink()
                            || SKIPPED_FOLDERS.contains(dir.getFileName().toString().toLowerCase(Locale.ROOT)))) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (!attrs.isRegularFile() || attrs.isSymbolicLink() || attrs.size() > maxFileBytes || !isConfig(file)) {
                        return FileVisitResult.CONTINUE;
                    }
                    if (files.size() >= maxFiles) {
                        truncated[0] = true;
                        return FileVisitResult.TERMINATE;
                    }
                    files.add(new ConfigFileInfo(relative(root, file), attrs.size(), attrs.lastModifiedTime().toMillis()));
                    total[0] += attrs.size();
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            // A folder that cannot be read gives whatever was listed so far.
        }
        files.sort(Comparator.comparing(ConfigFileInfo::path, String.CASE_INSENSITIVE_ORDER));
        return new Result(files, total[0], truncated[0]);
    }

    static boolean isConfig(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        return dot > 0 && EXTENSIONS.contains(name.substring(dot + 1));
    }

    static String relative(Path root, Path file) {
        return root.relativize(file).toString().replace('\\', '/');
    }

    /** A YAML file that does not parse. */
    public record YamlProblem(String path, String message) {
    }

    /**
     * Parses every {@code .yml} / {@code .yaml} file in the list and returns the ones that fail. Other formats are not
     * checked. Files are only read.
     */
    public static List<YamlProblem> validateYaml(Path root, List<ConfigFileInfo> files) {
        List<YamlProblem> problems = new ArrayList<>();
        for (ConfigFileInfo info : files) {
            String lower = info.path().toLowerCase(Locale.ROOT);
            if (!lower.endsWith(".yml") && !lower.endsWith(".yaml")) {
                continue;
            }
            try {
                String text = Files.readString(root.resolve(info.path()), StandardCharsets.UTF_8);
                new YamlConfiguration().loadFromString(text);
            } catch (InvalidConfigurationException e) {
                problems.add(new YamlProblem(info.path(), firstLine(e.getMessage())));
            } catch (IOException | RuntimeException e) {
                problems.add(new YamlProblem(info.path(), "could not be read: " + firstLine(e.getMessage())));
            }
        }
        return problems;
    }

    private static String firstLine(String message) {
        if (message == null) {
            return "unknown error";
        }
        String line = message.lines().findFirst().orElse(message).strip();
        return line.length() > 160 ? line.substring(0, 160) + "..." : line;
    }
}
