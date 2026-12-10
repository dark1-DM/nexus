package dev.nexus.pluginmanager.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Configuration backups as zip files. Each zip holds {@code manifest.yml} (plugin, version, time, and the size and
 * SHA-256 of every file) and the files under {@code files/}. Restoring checks every file against the manifest and
 * every path against the target folder before anything is written; it only writes files, it never deletes any.
 * The class is synchronous and thread-safe for independent backups; callers run it off the main thread.
 */
public final class BackupManager {

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9._-]{1,120}");
    private static final int MANIFEST_LIMIT = 1024 * 1024;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private final Path folder;
    private final int maxFiles;
    private final long maxFileBytes;
    private final long maxTotalBytes;
    private final LongSupplier clock;

    /** What a restore would do to one file. */
    public enum Status { NEW, CHANGED, SAME }

    /** One file of a restore plan. */
    public record PlannedFile(String path, long size, Status status) {
    }

    /** What a restore would do, computed without writing anything. */
    public record RestorePlan(BackupInfo backup, List<PlannedFile> files) {
        public long count(Status status) {
            return files.stream().filter(f -> f.status() == status).count();
        }
    }

    /** What a restore did. */
    public record RestoreResult(int written, int unchanged, String preRestoreBackup) {
    }

    /** The outcome of checking a backup against its manifest. */
    public record VerifyResult(boolean ok, int files, List<String> problems) {
    }

    /**
     * @param folder        where backups are kept
     * @param maxFiles      most files in one backup
     * @param maxFileBytes  largest single file included
     * @param maxTotalBytes largest total size of one backup
     * @param clock         time source in epoch milliseconds
     */
    public BackupManager(Path folder, int maxFiles, long maxFileBytes, long maxTotalBytes, LongSupplier clock) {
        this.folder = folder;
        this.maxFiles = maxFiles;
        this.maxFileBytes = maxFileBytes;
        this.maxTotalBytes = maxTotalBytes;
        this.clock = clock;
    }

    public Path folder() {
        return folder;
    }

    // ---- create ----

    /** Zips the configuration files of {@code dataFolder}. */
    public BackupInfo create(String plugin, String pluginVersion, Path dataFolder, String note) throws BackupException {
        ConfigScanner.Result scan = ConfigScanner.scan(dataFolder, maxFiles, maxFileBytes);
        if (scan.files().isEmpty()) {
            throw new BackupException("no configuration files were found in the data folder of " + plugin);
        }
        if (scan.truncated()) {
            throw new BackupException(plugin + " has more than " + maxFiles + " configuration files; nothing was backed up");
        }
        if (scan.totalBytes() > maxTotalBytes) {
            throw new BackupException("the configuration of " + plugin + " is " + (scan.totalBytes() / 1024) + " KB, over the limit of "
                    + (maxTotalBytes / 1024) + " KB; nothing was backed up");
        }
        long now = clock.getAsLong();
        try {
            Files.createDirectories(folder);
            restrict(folder, true);
            String safe = plugin.replaceAll("[^A-Za-z0-9._-]", "_");
            String base = STAMP.format(Instant.ofEpochMilli(now)) + "-" + safe;
            String id = base;
            for (int n = 2; Files.exists(folder.resolve(id + ".zip")); n++) {
                id = base + "-" + n;
            }
            Path temp = folder.resolve(id + ".zip.tmp");
            Path target = folder.resolve(id + ".zip");
            List<Map<String, Object>> manifestFiles = new ArrayList<>();
            try (OutputStream out = Files.newOutputStream(temp); ZipOutputStream zip = new ZipOutputStream(out)) {
                for (ConfigFileInfo info : scan.files()) {
                    byte[] data = Files.readAllBytes(dataFolder.resolve(info.path()));
                    zip.putNextEntry(new ZipEntry("files/" + info.path()));
                    zip.write(data);
                    zip.closeEntry();
                    manifestFiles.add(Map.of("path", info.path(), "size", (long) data.length, "sha256", sha256(data)));
                }
                YamlConfiguration manifest = new YamlConfiguration();
                manifest.set("format", 1);
                manifest.set("plugin", plugin);
                manifest.set("plugin-version", pluginVersion);
                manifest.set("created", now);
                manifest.set("note", note == null ? "" : note);
                manifest.set("files", manifestFiles);
                zip.putNextEntry(new ZipEntry("manifest.yml"));
                zip.write(manifest.saveToString().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            move(temp, target);
            restrict(target, false);
            return new BackupInfo(id, plugin, pluginVersion, now, note == null ? "" : note, manifestFiles.size(), Files.size(target));
        } catch (IOException e) {
            throw new BackupException("could not write the backup: " + e.getMessage(), e);
        }
    }

    // ---- list / find ----

    /** Backups, newest first; {@code plugin} filters by plugin name (case-insensitive) when not null. */
    public List<BackupInfo> list(String plugin) {
        List<BackupInfo> out = new ArrayList<>();
        if (!Files.isDirectory(folder)) {
            return out;
        }
        try (Stream<Path> stream = Files.list(folder)) {
            for (Path file : stream.filter(p -> p.getFileName().toString().endsWith(".zip")).toList()) {
                String id = file.getFileName().toString();
                id = id.substring(0, id.length() - 4);
                try {
                    BackupInfo info = read(id);
                    if (plugin == null || info.plugin().equalsIgnoreCase(plugin)) {
                        out.add(info);
                    }
                } catch (BackupException e) {
                    // A zip that is not one of ours (or is damaged) is not listed; verify names it when asked.
                }
            }
        } catch (IOException e) {
            return out;
        }
        out.sort(Comparator.comparingLong(BackupInfo::created).reversed().thenComparing(BackupInfo::id));
        return out;
    }

    /** The backup with this id, if its manifest can be read. */
    public Optional<BackupInfo> find(String id) {
        try {
            return Optional.of(read(id));
        } catch (BackupException e) {
            return Optional.empty();
        }
    }

    private Path zipPath(String id) throws BackupException {
        if (id == null || !ID.matcher(id).matches() || id.contains("..")) {
            throw new BackupException("'" + id + "' is not a valid backup id");
        }
        Path path = folder.resolve(id + ".zip").normalize();
        if (!path.getParent().equals(folder.normalize()) || !Files.isRegularFile(path)) {
            throw new BackupException("no backup called " + id);
        }
        return path;
    }

    private BackupInfo read(String id) throws BackupException {
        Path path = zipPath(id);
        try (ZipFile zip = new ZipFile(path.toFile())) {
            ConfigurationSection manifest = manifest(zip);
            return new BackupInfo(id, manifest.getString("plugin", ""), String.valueOf(manifest.get("plugin-version", "")),
                    manifest.getLong("created"), manifest.getString("note", ""), manifest.getMapList("files").size(), Files.size(path));
        } catch (IOException e) {
            throw new BackupException("backup " + id + " is not readable: " + e.getMessage(), e);
        }
    }

    private static YamlConfiguration manifest(ZipFile zip) throws BackupException, IOException {
        ZipEntry entry = zip.getEntry("manifest.yml");
        if (entry == null || entry.getSize() > MANIFEST_LIMIT) {
            throw new BackupException("the zip has no usable manifest.yml");
        }
        try (InputStream in = zip.getInputStream(entry)) {
            byte[] data = in.readNBytes(MANIFEST_LIMIT + 1);
            if (data.length > MANIFEST_LIMIT) {
                throw new BackupException("manifest.yml is too large");
            }
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(new String(data, StandardCharsets.UTF_8));
            if (yaml.getString("plugin", "").isBlank() || !yaml.isList("files")) {
                throw new BackupException("manifest.yml is incomplete");
            }
            return yaml;
        } catch (InvalidConfigurationException e) {
            throw new BackupException("manifest.yml is not valid YAML", e);
        }
    }

    // ---- verify ----

    /** Checks every file in the zip against the manifest (presence, size, SHA-256) and every path for safety. */
    public VerifyResult verify(String id) throws BackupException {
        Path path = zipPath(id);
        List<String> problems = new ArrayList<>();
        int count = 0;
        try (ZipFile zip = new ZipFile(path.toFile())) {
            ConfigurationSection manifest = manifest(zip);
            Set<String> listed = new HashSet<>();
            for (Map<?, ?> file : manifest.getMapList("files")) {
                String rel = String.valueOf(file.get("path"));
                listed.add("files/" + rel);
                count++;
                if (!safeRelative(rel)) {
                    problems.add("unsafe path in manifest: " + rel);
                    continue;
                }
                ZipEntry entry = zip.getEntry("files/" + rel);
                if (entry == null) {
                    problems.add("missing from the zip: " + rel);
                    continue;
                }
                long size = file.get("size") instanceof Number n ? n.longValue() : -1;
                if (size < 0 || size > maxFileBytes || entry.getSize() != size) {
                    problems.add("size does not match the manifest: " + rel);
                    continue;
                }
                byte[] data = readEntry(zip, entry, size);
                if (!sha256(data).equals(String.valueOf(file.get("sha256")))) {
                    problems.add("content does not match its checksum: " + rel);
                }
            }
            zip.stream().map(ZipEntry::getName).filter(n -> !n.equals("manifest.yml") && !listed.contains(n))
                    .forEach(n -> problems.add("not in the manifest: " + n));
        } catch (IOException e) {
            throw new BackupException("backup " + id + " is not readable: " + e.getMessage(), e);
        }
        return new VerifyResult(problems.isEmpty(), count, problems);
    }

    // ---- restore ----

    /** What restoring into {@code target} would do. The backup is verified first; nothing is written. */
    public RestorePlan plan(String id, Path target) throws BackupException {
        VerifyResult verified = verify(id);
        if (!verified.ok()) {
            throw new BackupException("backup " + id + " failed verification: " + verified.problems().get(0));
        }
        BackupInfo info = read(id);
        List<PlannedFile> files = new ArrayList<>();
        try (ZipFile zip = new ZipFile(zipPath(id).toFile())) {
            for (Map<?, ?> file : manifest(zip).getMapList("files")) {
                String rel = String.valueOf(file.get("path"));
                Path destination = safeTarget(target, rel);
                long size = ((Number) file.get("size")).longValue();
                Status status = Status.NEW;
                if (Files.isRegularFile(destination, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    status = Files.size(destination) == size && sha256(Files.readAllBytes(destination)).equals(String.valueOf(file.get("sha256")))
                            ? Status.SAME : Status.CHANGED;
                }
                files.add(new PlannedFile(rel, size, status));
            }
        } catch (IOException e) {
            throw new BackupException("could not compare with the current files: " + e.getMessage(), e);
        }
        return new RestorePlan(info, files);
    }

    /**
     * Writes the backup's files into {@code target}. Before anything changes, the current files are saved as a new
     * backup (if there are any). Files not in the backup are left alone. Each file is written to a temporary name and
     * moved into place.
     */
    public RestoreResult restore(String id, Path target, String currentPluginVersion) throws BackupException {
        RestorePlan plan = plan(id, target);
        if (plan.count(Status.NEW) + plan.count(Status.CHANGED) == 0) {
            return new RestoreResult(0, plan.files().size(), "");
        }
        String pre = "";
        if (Files.isDirectory(target)) {
            try {
                pre = create(plan.backup().plugin(), currentPluginVersion, target, "automatic backup before restoring " + id).id();
            } catch (BackupException e) {
                if (plan.count(Status.CHANGED) > 0) {
                    throw new BackupException("could not save the current files first (" + e.getMessage() + "); nothing was restored");
                }
            }
        }
        int written = 0;
        try (ZipFile zip = new ZipFile(zipPath(id).toFile())) {
            for (PlannedFile file : plan.files()) {
                if (file.status() == Status.SAME) {
                    continue;
                }
                Path destination = safeTarget(target, file.path());
                byte[] data = readEntry(zip, zip.getEntry("files/" + file.path()), file.size());
                Files.createDirectories(destination.getParent());
                Path temp = destination.resolveSibling(destination.getFileName() + ".nexuspm.tmp");
                Files.write(temp, data);
                move(temp, destination);
                written++;
            }
        } catch (IOException e) {
            throw new BackupException("restore stopped part-way after " + written + " file(s): " + e.getMessage()
                    + (pre.isEmpty() ? "" : ". The previous files are saved in backup " + pre), e);
        }
        return new RestoreResult(written, plan.files().size() - written, pre);
    }

    // ---- delete ----

    /** Deletes one backup file from the backups folder. */
    public void delete(String id) throws BackupException {
        Path path = zipPath(id);
        try {
            Files.delete(path);
        } catch (IOException e) {
            throw new BackupException("could not delete " + id + ": " + e.getMessage(), e);
        }
    }

    // ---- helpers ----

    /** True for a plain relative path with forward slashes and no way out of its folder. */
    static boolean safeRelative(String rel) {
        if (rel == null || rel.isEmpty() || rel.length() > 400 || rel.startsWith("/") || rel.contains("\\") || rel.contains("\0")
                || rel.contains(":")) {
            return false;
        }
        for (String part : rel.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) {
                return false;
            }
        }
        return true;
    }

    /** The file inside {@code root} for a relative path; refuses anything that would leave it or pass through a link. */
    static Path safeTarget(Path root, String rel) throws BackupException {
        if (!safeRelative(rel)) {
            throw new BackupException("refusing unsafe path '" + rel + "'");
        }
        Path base = root.toAbsolutePath().normalize();
        Path destination = base.resolve(rel).normalize();
        if (!destination.startsWith(base) || destination.equals(base)) {
            throw new BackupException("refusing path outside the plugin folder: " + rel);
        }
        Path current = base;
        for (Path part : base.relativize(destination)) {
            current = current.resolve(part);
            if (Files.isSymbolicLink(current)) {
                throw new BackupException("refusing to write through a link: " + rel);
            }
        }
        return destination;
    }

    private byte[] readEntry(ZipFile zip, ZipEntry entry, long expected) throws IOException, BackupException {
        if (entry == null || expected < 0 || expected > maxFileBytes) {
            throw new BackupException("a file in the backup is missing or too large");
        }
        try (InputStream in = zip.getInputStream(entry)) {
            byte[] data = in.readNBytes((int) expected + 1);
            if (data.length != expected) {
                throw new BackupException("a file in the backup does not have its recorded size");
            }
            return data;
        }
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Owner-only permissions where the file system supports them; backups may hold tokens and passwords. */
    private static void restrict(Path path, boolean directory) {
        try {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(directory ? "rwx------" : "rw-------"));
        } catch (UnsupportedOperationException | IOException e) {
            // Not a POSIX file system; the operating system's own permissions apply.
        }
    }

    static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is part of every Java runtime", e);
        }
    }
}
