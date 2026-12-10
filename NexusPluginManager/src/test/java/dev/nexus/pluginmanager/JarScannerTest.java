package dev.nexus.pluginmanager;

import dev.nexus.pluginmanager.scan.JarScanner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JarScannerTest {

    @TempDir
    File folder;

    private void jar(String file, Map<String, String> entries) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(new File(folder, file).toPath()))) {
            for (var e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
    }

    @Test
    void readsPluginYmlWithRequiredDependencies() throws Exception {
        jar("Alpha.jar", Map.of("plugin.yml", "name: Alpha\nversion: 1.2.3\nmain: a.B\ndepend: [Core, Other]\nsoftdepend: [Soft]\n"));
        JarScanner.Result r = JarScanner.scan(folder);
        assertEquals(1, r.jars().size());
        JarDescriptor d = r.jars().get(0);
        assertEquals("Alpha", d.name());
        assertEquals("1.2.3", d.version());
        assertEquals("plugin.yml", d.descriptor());
        assertEquals(java.util.List.of("Core", "Other"), d.hardDepends());
        assertTrue(r.unreadable().isEmpty());
    }

    @Test
    void paperDescriptorWinsAndOptionalDependenciesAreSkipped() throws Exception {
        jar("Crates.jar", Map.of(
                "paper-plugin.yml", "name: Crates\nversion: '7.2.0'\nmain: c.D\ndependencies:\n  server:\n    nightcore:\n      load: BEFORE\n      required: true\n    Vault:\n      load: BEFORE\n      required: false\n    Implicit:\n      load: BEFORE\n",
                "plugin.yml", "name: Other\nversion: 0\nmain: c.D\n"));
        JarDescriptor d = JarScanner.scan(folder).jars().get(0);
        assertEquals("Crates", d.name());
        assertEquals("paper-plugin.yml", d.descriptor());
        assertTrue(d.hardDepends().containsAll(java.util.List.of("nightcore", "Implicit")), d.hardDepends().toString());
        assertEquals(2, d.hardDepends().size());
    }

    @Test
    void brokenOrDescriptorlessJarsAreReportedAsUnreadable() throws Exception {
        Files.writeString(new File(folder, "Broken.jar").toPath(), "this is not a zip");
        jar("NoDescriptor.jar", Map.of("readme.txt", "hi"));
        jar("NoName.jar", Map.of("plugin.yml", "version: 1\nmain: a.B\n"));
        jar("BadYaml.jar", Map.of("plugin.yml", "name: [unclosed\n"));
        JarScanner.Result r = JarScanner.scan(folder);
        assertTrue(r.jars().isEmpty());
        assertEquals(java.util.List.of("BadYaml.jar", "Broken.jar", "NoDescriptor.jar", "NoName.jar"),
                r.unreadable().stream().sorted().toList());
    }

    @Test
    void oversizedDescriptorIsRejectedAndOtherFilesIgnored() throws Exception {
        jar("Huge.jar", Map.of("plugin.yml", "name: Huge\nversion: 1\n" + "# pad\n".repeat(300_000)));
        Files.writeString(new File(folder, "notes.txt").toPath(), "name: NotAJar");
        new File(folder, "SubFolder.jar").mkdir();
        JarScanner.Result r = JarScanner.scan(folder);
        assertTrue(r.jars().isEmpty());
        assertEquals(java.util.List.of("Huge.jar"), r.unreadable());
    }

    @Test
    void missingFolderGivesAnEmptyResult() {
        JarScanner.Result r = JarScanner.scan(new File(folder, "does-not-exist"));
        assertTrue(r.jars().isEmpty() && r.unreadable().isEmpty());
        assertTrue(JarScanner.scan(null).jars().isEmpty());
    }
}
