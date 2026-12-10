package dev.nexus.pluginmanager;

import dev.nexus.pluginmanager.config.BackupException;
import dev.nexus.pluginmanager.config.BackupInfo;
import dev.nexus.pluginmanager.config.BackupManager;
import dev.nexus.pluginmanager.config.ConfigFileInfo;
import dev.nexus.pluginmanager.config.ConfigScanner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackupManagerTest {

    @TempDir
    Path temp;

    private Path plugin;
    private Path backups;
    private AtomicLong clock;
    private BackupManager manager;

    @BeforeEach
    void setUp() throws IOException {
        plugin = temp.resolve("plugins/Shop");
        backups = temp.resolve("plugins/NexusPluginManager/backups");
        Files.createDirectories(plugin.resolve("lang"));
        write("config.yml", "price: 5\nname: Shop\n");
        write("lang/en.yml", "hello: Hi\n");
        write("data.db", "binary-ish, not config");
        write("readme.md", "not a config extension");
        clock = new AtomicLong(1_800_000_000_000L);
        manager = new BackupManager(backups, 50, 64 * 1024, 1024 * 1024, clock::get);
    }

    private void write(String rel, String text) throws IOException {
        Path file = plugin.resolve(rel);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    private String read(String rel) throws IOException {
        return Files.readString(plugin.resolve(rel), StandardCharsets.UTF_8);
    }

    // ---- scanner ----

    @Test
    void scannerKeepsOnlyConfigFilesAndSkipsDataFolders() throws Exception {
        write("logs/old.yml", "x: 1");
        write("userdata/steve.yml", "x: 1");
        write("libs/lib.yml", "x: 1");
        write("Cache/c.yml", "x: 1");
        write("deep/a/b/c/d/e.yml", "too deep");
        ConfigScanner.Result r = ConfigScanner.scan(plugin, 50, 64 * 1024);
        List<String> paths = r.files().stream().map(ConfigFileInfo::path).toList();
        assertEquals(List.of("config.yml", "lang/en.yml"), paths);
        assertFalse(r.truncated());
        assertEquals(Files.size(plugin.resolve("config.yml")) + Files.size(plugin.resolve("lang/en.yml")), r.totalBytes());
    }

    @Test
    void scannerReportsTruncationAndSkipsBigFiles() throws Exception {
        write("big.yml", "x".repeat(100_000));
        assertTrue(ConfigScanner.scan(plugin, 50, 64 * 1024).files().stream().noneMatch(f -> f.path().equals("big.yml")));
        for (int i = 0; i < 5; i++) {
            write("many" + i + ".yml", "a: " + i);
        }
        ConfigScanner.Result r = ConfigScanner.scan(plugin, 3, 64 * 1024);
        assertEquals(3, r.files().size());
        assertTrue(r.truncated());
        assertTrue(ConfigScanner.scan(temp.resolve("nope"), 3, 10).files().isEmpty());
    }

    @Test
    void yamlValidationFindsBrokenFilesAndIgnoresOtherFormats() throws Exception {
        write("broken.yml", "key: [unclosed\n  - x");
        write("settings.json", "{ not even json");
        ConfigScanner.Result r = ConfigScanner.scan(plugin, 50, 64 * 1024);
        List<ConfigScanner.YamlProblem> problems = ConfigScanner.validateYaml(plugin, r.files());
        assertEquals(1, problems.size());
        assertEquals("broken.yml", problems.get(0).path());
        assertFalse(problems.get(0).message().isBlank());
    }

    // ---- create / list / verify ----

    @Test
    void createListAndVerify() throws Exception {
        BackupInfo info = manager.create("Shop", "1.2.3", plugin, "before tuning");
        assertEquals("20270115-080000-Shop", info.id());
        assertEquals(2, info.fileCount());
        assertEquals("1.2.3", info.pluginVersion());
        assertEquals("before tuning", info.note());
        assertTrue(Files.isRegularFile(backups.resolve(info.id() + ".zip")));
        assertTrue(manager.verify(info.id()).ok());
        assertEquals(2, manager.verify(info.id()).files());

        clock.addAndGet(5000);
        BackupInfo second = manager.create("Shop", "1.2.3", plugin, "");
        clock.addAndGet(0);
        BackupInfo same = manager.create("Shop", "1.2.3", plugin, "");
        assertEquals(second.id() + "-2", same.id(), "ids never collide");
        List<BackupInfo> all = manager.list(null);
        assertEquals(3, all.size());
        assertEquals(info.id(), all.get(2).id(), "newest first");
        assertEquals(3, manager.list("shop").size());
        assertTrue(manager.list("Other").isEmpty());
        assertTrue(manager.find(info.id()).isPresent());
    }

    @Test
    void createRefusesEmptyOversizedAndTooManyFiles() throws Exception {
        Path empty = temp.resolve("plugins/Empty");
        Files.createDirectories(empty);
        assertTrue(assertThrows(BackupException.class, () -> manager.create("Empty", "1", empty, "")).getMessage().contains("no configuration files"));
        BackupManager tiny = new BackupManager(backups, 50, 64 * 1024, 10, clock::get);
        assertTrue(assertThrows(BackupException.class, () -> tiny.create("Shop", "1", plugin, "")).getMessage().contains("over the limit"));
        BackupManager few = new BackupManager(backups, 1, 64 * 1024, 1024 * 1024, clock::get);
        assertTrue(assertThrows(BackupException.class, () -> few.create("Shop", "1", plugin, "")).getMessage().contains("more than 1"));
        assertTrue(manager.list(null).isEmpty(), "failed attempts leave nothing behind");
        try (var files = Files.list(backups)) {
            assertEquals(0, files.count());
        } catch (java.nio.file.NoSuchFileException e) {
            // the folder was never created, which is also fine
        }
    }

    @Test
    void verifyDetectsTamperingAndStrayEntries() throws Exception {
        BackupInfo info = manager.create("Shop", "1", plugin, "");
        Path zip = backups.resolve(info.id() + ".zip");
        Path tampered = backups.resolve("tampered.zip");
        rewrite(zip, tampered, "files/config.yml", "price: 9999\n", "files/extra.yml", "sneaky: true\n");
        BackupManager.VerifyResult result = manager.verify("tampered");
        assertFalse(result.ok());
        assertTrue(result.problems().stream().anyMatch(p -> p.contains("config.yml")), result.problems().toString());
        assertTrue(result.problems().stream().anyMatch(p -> p.contains("not in the manifest: files/extra.yml")), result.problems().toString());
        assertTrue(assertThrows(BackupException.class, () -> manager.plan("tampered", plugin)).getMessage().contains("failed verification"));
    }

    /** Copies a zip, replacing one entry's content and adding another. */
    private void rewrite(Path from, Path to, String replace, String newContent, String add, String addContent) throws IOException {
        try (var in = new java.util.zip.ZipFile(from.toFile()); OutputStream out = Files.newOutputStream(to); ZipOutputStream zip = new ZipOutputStream(out)) {
            var entries = in.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                zip.putNextEntry(new ZipEntry(e.getName()));
                zip.write(e.getName().equals(replace) ? newContent.getBytes(StandardCharsets.UTF_8) : in.getInputStream(e).readAllBytes());
                zip.closeEntry();
            }
            zip.putNextEntry(new ZipEntry(add));
            zip.write(addContent.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }

    // ---- restore ----

    @Test
    void planThenRestoreWritesOnlyWhatDiffersAndKeepsEverythingElse() throws Exception {
        BackupInfo info = manager.create("Shop", "1.0", plugin, "good state");
        write("config.yml", "price: 99\n");
        Files.delete(plugin.resolve("lang/en.yml"));
        write("extra.yml", "keep: me\n");
        clock.addAndGet(60_000);

        BackupManager.RestorePlan plan = manager.plan(info.id(), plugin);
        assertEquals(1, plan.count(BackupManager.Status.CHANGED));
        assertEquals(1, plan.count(BackupManager.Status.NEW));
        assertEquals(0, plan.count(BackupManager.Status.SAME));
        assertEquals("price: 99\n", read("config.yml"), "planning writes nothing");

        BackupManager.RestoreResult result = manager.restore(info.id(), plugin, "1.1");
        assertEquals(2, result.written());
        assertEquals("price: 5\nname: Shop\n", read("config.yml"));
        assertEquals("hello: Hi\n", read("lang/en.yml"));
        assertEquals("keep: me\n", read("extra.yml"), "files that are not in the backup are not touched");
        assertFalse(result.preRestoreBackup().isEmpty());
        BackupInfo pre = manager.find(result.preRestoreBackup()).orElseThrow();
        assertEquals("1.1", pre.pluginVersion());
        assertTrue(pre.note().contains(info.id()));
        assertEquals(manager.restore(info.id(), plugin, "1.1").written(), 0, "restoring again changes nothing");
        // The pre-restore backup really holds the old files.
        write("config.yml", "price: 0\n");
        manager.restore(pre.id(), plugin, "1.1");
        assertEquals("price: 99\n", read("config.yml"));
        try (var files = Files.list(plugin)) {
            assertTrue(files.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")), "no temporary files are left");
        }
    }

    @Test
    void restoringIntoAFreshFolderNeedsNoPreBackup() throws Exception {
        BackupInfo info = manager.create("Shop", "1.0", plugin, "");
        Path fresh = temp.resolve("plugins/ShopNew");
        BackupManager.RestoreResult result = manager.restore(info.id(), fresh, "1.0");
        assertEquals(2, result.written());
        assertEquals("", result.preRestoreBackup());
        assertEquals("price: 5\nname: Shop\n", Files.readString(fresh.resolve("config.yml")));
    }

    // ---- safety ----

    @Test
    void maliciousBackupsCannotWriteOutsideTheFolder() throws Exception {
        for (String evil : List.of("../evil.yml", "/etc/evil.yml", "a/../../evil.yml", "C:/evil.yml", "a\\b.yml", "./x.yml", "a//b.yml")) {
            Path zip = backups.resolve("evil.zip");
            Files.createDirectories(backups);
            String content = "x: 1\n";
            String manifest = "format: 1\nplugin: Shop\nplugin-version: '1'\ncreated: 1\nnote: ''\nfiles:\n  - path: \"" + evil.replace("\\", "\\\\")
                    + "\"\n    size: " + content.length() + "\n    sha256: " + sha(content) + "\n";
            try (OutputStream out = Files.newOutputStream(zip); ZipOutputStream z = new ZipOutputStream(out)) {
                z.putNextEntry(new ZipEntry("manifest.yml"));
                z.write(manifest.getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
                z.putNextEntry(new ZipEntry("files/" + evil));
                z.write(content.getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
            BackupManager.VerifyResult verified = manager.verify("evil");
            assertFalse(verified.ok(), evil);
            assertThrows(BackupException.class, () -> manager.restore("evil", plugin, "1"), evil);
            assertFalse(Files.exists(temp.resolve("plugins/evil.yml")) || Files.exists(temp.resolve("evil.yml")), evil);
        }
    }

    private static String sha(String text) throws Exception {
        return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void restoreRefusesToWriteThroughALink() throws Exception {
        BackupInfo info = manager.create("Shop", "1", plugin, "");
        Path outside = temp.resolve("outside");
        Files.createDirectories(outside);
        Files.delete(plugin.resolve("lang/en.yml"));
        Files.delete(plugin.resolve("lang"));
        try {
            Files.createSymbolicLink(plugin.resolve("lang"), outside);
        } catch (UnsupportedOperationException | IOException e) {
            return; // this file system cannot make links, so there is nothing to test
        }
        BackupException e = assertThrows(BackupException.class, () -> manager.restore(info.id(), plugin, "1"));
        assertTrue(e.getMessage().contains("link"), e.getMessage());
        assertFalse(Files.exists(outside.resolve("en.yml")));
    }

    @Test
    void idsAreValidatedAndDeleteOnlyTouchesTheBackupsFolder() throws Exception {
        BackupInfo info = manager.create("Shop", "1", plugin, "");
        for (String bad : List.of("../config", "a/b", "", "..", "x.zip/../..")) {
            assertThrows(BackupException.class, () -> manager.verify(bad), bad);
            assertThrows(BackupException.class, () -> manager.delete(bad), bad);
        }
        assertThrows(BackupException.class, () -> manager.verify("missing"));
        assertTrue(Files.exists(plugin.resolve("config.yml")));
        manager.delete(info.id());
        assertTrue(manager.list(null).isEmpty());
        assertThrows(BackupException.class, () -> manager.delete(info.id()));
    }

    @Test
    void foreignOrBrokenZipsAreNotListed() throws Exception {
        manager.create("Shop", "1", plugin, "");
        Files.writeString(backups.resolve("junk.zip"), "not a zip");
        try (OutputStream out = Files.newOutputStream(backups.resolve("other.zip")); ZipOutputStream z = new ZipOutputStream(out)) {
            z.putNextEntry(new ZipEntry("hello.txt"));
            z.write("hi".getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
        }
        assertEquals(1, manager.list(null).size());
        assertTrue(manager.find("junk").isEmpty());
    }
}
