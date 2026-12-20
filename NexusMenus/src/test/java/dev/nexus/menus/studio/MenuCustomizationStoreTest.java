package dev.nexus.menus.studio;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MenuCustomizationStoreTest {

    @TempDir
    Path dir;

    private MenuCustomizationStore store() {
        MenuCustomizationStore s = new MenuCustomizationStore(dir, Logger.getLogger("test"));
        s.load();
        return s;
    }

    private static MenuCustomization titled(String title) {
        return MenuCustomization.EMPTY.withTitle(title);
    }

    @Test
    void savedCustomizationSurvivesARestart() throws IOException {
        MenuCustomizationStore a = store();
        a.save("NexusHomes", "menus.homes", titled("<gold>My homes").withRows(4));
        MenuCustomizationStore b = store();
        assertEquals("<gold>My homes", b.find("NexusHomes", "menus.homes").orElseThrow().title());
        assertTrue(b.isCustomized("NexusHomes", "menus.homes"));
        assertFalse(b.isCustomized("NexusHomes", "menus.other"));
    }

    @Test
    void everySaveBacksUpThePreviousFileAndOnlyTheNewestTenAreKept() throws IOException {
        MenuCustomizationStore s = store();
        for (int i = 0; i < MenuCustomizationStore.KEEP_BACKUPS + 5; i++) {
            s.save("P", "menu", titled("v" + i));
        }
        List<Path> backups = s.backups("P", "menu");
        assertEquals(MenuCustomizationStore.KEEP_BACKUPS, backups.size());
        // Newest backup holds the version before the last save.
        String newest = Files.readString(backups.get(0));
        assertTrue(newest.contains("v" + (MenuCustomizationStore.KEEP_BACKUPS + 3)), newest);
    }

    @Test
    void resetRemovesTheFileButKeepsABackupThatRestoreBringsBack() throws IOException {
        MenuCustomizationStore s = store();
        s.save("P", "menu", titled("keep me"));
        s.reset("P", "menu");
        assertFalse(s.isCustomized("P", "menu"));
        assertFalse(Files.exists(dir.resolve("customizations/P/menu.yml")));
        MenuCustomization back = s.restore("P", "menu", 0);
        assertEquals("keep me", back.title());
        assertEquals("keep me", store().find("P", "menu").orElseThrow().title());
    }

    @Test
    void savingAnEmptyCustomizationRemovesTheFile() throws IOException {
        MenuCustomizationStore s = store();
        s.save("P", "menu", titled("x"));
        s.save("P", "menu", MenuCustomization.EMPTY);
        assertFalse(Files.exists(dir.resolve("customizations/P/menu.yml")));
    }

    @Test
    void aBrokenFileIsReportedAndIgnoredButNotDeleted() throws IOException {
        Path file = dir.resolve("customizations/P/bad.yml");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "schema: 1\nrows: 99\n");
        Path garbage = dir.resolve("customizations/P/garbage.yml");
        Files.writeString(garbage, "title: [unclosed\n");
        Path future = dir.resolve("customizations/P/future.yml");
        Files.writeString(future, "schema: 5\n");
        Files.writeString(dir.resolve("customizations/P/ok.yml"), "schema: 1\ntitle: fine\n");
        MenuCustomizationStore s = store();
        Map<String, String> errors = s.errors();
        assertEquals(3, errors.size(), errors.toString());
        assertTrue(errors.containsKey("P:bad") && errors.containsKey("P:garbage") && errors.containsKey("P:future"));
        assertTrue(s.find("P", "bad").isEmpty());
        assertEquals("fine", s.find("P", "ok").orElseThrow().title());
        assertTrue(Files.exists(file) && Files.exists(garbage) && Files.exists(future), "files stay for the owner to fix");
        // A later good save clears the error.
        s.save("P", "bad", titled("fixed"));
        assertFalse(s.errors().containsKey("P:bad"));
    }

    @Test
    void namesThatCouldEscapeTheFolderAreRefused() {
        MenuCustomizationStore s = store();
        assertThrows(IllegalArgumentException.class, () -> s.save("..", "menu", titled("x")));
        assertThrows(IllegalArgumentException.class, () -> s.save("P", "../../etc/passwd", titled("x")));
        assertThrows(IllegalArgumentException.class, () -> s.save("P", "a/b", titled("x")));
        assertThrows(IllegalArgumentException.class, () -> s.reset("P", ""));
        assertFalse(MenuCustomizationStore.safeName("a..b"));
        assertTrue(MenuCustomizationStore.safeName("menus.homes"));
    }

    @Test
    void restoreRefusesAnUnusableBackup() throws IOException {
        MenuCustomizationStore s = store();
        s.save("P", "menu", titled("one"));
        s.save("P", "menu", titled("two"));
        Path newest = s.backups("P", "menu").get(0);
        Files.writeString(newest, "rows: 12\n");
        IOException e = assertThrows(IOException.class, () -> s.restore("P", "menu", 0));
        assertTrue(e.getMessage().contains("not a valid"), e.getMessage());
        assertEquals("two", s.find("P", "menu").orElseThrow().title(), "the current customisation is untouched");
        assertThrows(IOException.class, () -> s.restore("P", "menu", 99));
    }

    @Test
    void concurrentSavesNeverLeaveAHalfWrittenFile() throws Exception {
        MenuCustomizationStore s = store();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<?>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < 64; i++) {
                int n = i;
                futures.add(pool.submit(() -> {
                    s.save("P", "menu", titled("writer " + n).withRows(1 + n % 6));
                    return null;
                }));
            }
            for (Future<?> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }
        MenuCustomizationStore reread = store();
        assertTrue(reread.errors().isEmpty(), reread.errors().toString());
        assertTrue(reread.find("P", "menu").orElseThrow().title().startsWith("writer "));
        try (var files = Files.list(dir.resolve("customizations/P"))) {
            assertEquals(List.of("menu.yml"), files.map(p -> p.getFileName().toString()).toList(), "no temp files left behind");
        }
    }

    @Test
    void exportedFileCanBeImportedElsewhere() throws IOException {
        MenuCustomizationStore a = store();
        a.save("NexusHomes", "menus.homes", titled("<gold>Homes").withRows(4));
        String name = a.export("NexusHomes", "menus.homes");
        assertEquals("NexusHomes.menus.homes.yml", name);
        assertEquals(List.of(name), a.exportNames());

        // A second server: its own folder, the file copied over by hand.
        Path other = dir.resolve("other");
        Files.createDirectories(other.resolve("exports"));
        Files.copy(dir.resolve("exports").resolve(name), other.resolve("exports").resolve(name));
        MenuCustomizationStore b = new MenuCustomizationStore(other, Logger.getLogger("test"));
        MenuCustomizationStore.Exported read = b.readExport(name);
        assertEquals("NexusHomes", read.plugin());
        assertEquals("menus.homes", read.menu());
        assertEquals(titled("<gold>Homes").withRows(4), read.customization());
        b.save(read.plugin(), read.menu(), read.customization());
        assertTrue(b.isCustomized("NexusHomes", "menus.homes"));
    }

    @Test
    void importRefusesBadNamesMissingFilesAndUnlabelledFiles() throws IOException {
        MenuCustomizationStore s = store();
        assertThrows(IOException.class, () -> s.readExport("../secret.yml"));
        assertThrows(IOException.class, () -> s.readExport("a/b.yml"));
        assertThrows(IOException.class, () -> s.readExport("missing.yml"));
        assertThrows(IOException.class, () -> s.export("P", "menu"), "nothing saved to export");
        Files.createDirectories(dir.resolve("exports"));
        Files.writeString(dir.resolve("exports/nolabel.yml"), "schema: 1\ntitle: x\n");
        assertTrue(assertThrows(IOException.class, () -> s.readExport("nolabel.yml")).getMessage().contains("does not name"));
        Files.writeString(dir.resolve("exports/bad.yml"), "plugin: P\nmenu: m\nrows: 40\n");
        assertTrue(assertThrows(IOException.class, () -> s.readExport("bad.yml")).getMessage().contains("not a valid"));
        Files.writeString(dir.resolve("exports/evil.yml"), "plugin: ../x\nmenu: m\ntitle: t\n");
        assertThrows(IOException.class, () -> s.readExport("evil.yml"));
    }
}
