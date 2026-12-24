package dev.nexus.worlds;

import org.bukkit.Difficulty;
import org.bukkit.World;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

/** Parsing, confirmation timing and folder handling: no server involved. */
class PureLogicTest {

    @TempDir
    Path tmp;

    private static CreateArgs.Parsed parse(String... args) {
        return CreateArgs.parse(List.of(args), Difficulty.NORMAL, true);
    }

    @Test
    void createArgsUseDefaultsWhenNothingIsGiven() {
        var p = parse("Mining");
        assertTrue(p.ok());
        WorldSpec s = p.spec();
        assertEquals("mining", s.name());
        assertEquals(WorldKind.NORMAL, s.kind());
        assertEquals(World.Environment.NORMAL, s.environment());
        assertEquals(Difficulty.NORMAL, s.difficulty());
        assertNull(s.seed());
        assertTrue(s.structures());
    }

    @Test
    void createArgsReadEveryOption() {
        var s = parse("arena", "type=flat", "env=nether", "seed=-42", "difficulty=hard", "structures=false").spec();
        assertEquals(WorldKind.FLAT, s.kind());
        assertEquals(World.Environment.NETHER, s.environment());
        assertEquals(-42L, s.seed());
        assertEquals(Difficulty.HARD, s.difficulty());
        assertFalse(s.structures());
        assertEquals(WorldKind.LARGE_BIOMES, parse("a1", "type=large-biomes").spec().kind());
        assertEquals(World.Environment.THE_END, parse("a1", "env=end").spec().environment());
    }

    @Test
    void textSeedsAreHashedAndRandomMeansNone() {
        assertEquals((long) "hello".hashCode(), parse("a1", "seed=hello").spec().seed());
        assertNull(parse("a1", "seed=random").spec().seed());
    }

    @Test
    void createArgsReportWhatIsWrong() {
        assertEquals("bad-type", parse("a1", "type=hilly").error());
        assertEquals("bad-environment", parse("a1", "env=sky").error());
        assertEquals("bad-difficulty", parse("a1", "difficulty=brutal").error());
        assertEquals("bad-option", parse("a1", "structures=maybe").error());
        assertEquals("bad-option", parse("a1", "colour=red").error());
        assertEquals("bad-option", parse("a1", "flat").error());
        assertEquals("usage", CreateArgs.parse(List.of(), Difficulty.NORMAL, true).error());
    }

    @Test
    void nameRuleAllowsOnlyPlainNames() {
        for (String ok : new String[]{"ab", "mining_world", "end-2", "0test"}) {
            assertTrue(WorldSpec.NAME.matcher(ok).matches(), ok);
        }
        for (String bad : new String[]{"a", "-no", "_no", "Upper", "has space", "../x", "a/b", "a".repeat(33), "dot.name", ""}) {
            assertFalse(WorldSpec.NAME.matcher(bad).matches(), bad);
        }
    }

    @Test
    void confirmationExpiresAndIsSingleUse() {
        AtomicLong now = new AtomicLong(1000);
        PendingConfirms c = new PendingConfirms(now::get);
        c.arm("Anna", PendingConfirms.Action.DELETE, "mining", null, 30);
        assertTrue(c.take("ANNA", "other").isEmpty(), "wrong world does not confirm");
        var taken = c.take("anna", "mining");
        assertTrue(taken.isPresent());
        assertEquals(PendingConfirms.Action.DELETE, taken.get().action());
        assertTrue(c.take("anna", "mining").isEmpty(), "used up");
        c.arm("Anna", PendingConfirms.Action.REGENERATE, "mining", 7L, 30);
        now.addAndGet(30_001);
        assertTrue(c.take("anna", "mining").isEmpty(), "expired");
    }

    @Test
    void confirmationBelongsToOneSender() {
        PendingConfirms c = new PendingConfirms(() -> 0);
        c.arm("anna", PendingConfirms.Action.DELETE, "mining", null, 30);
        assertTrue(c.take("ben", "mining").isEmpty());
        assertTrue(c.take("anna", "mining").isPresent());
    }

    private Path sampleWorld(String name) throws IOException {
        Path w = Files.createDirectories(tmp.resolve("levels").resolve(name).resolve("region"));
        Files.writeString(w.resolve("r.0.0.mca"), "chunk data");
        Files.writeString(w.getParent().resolve("level.dat"), "level");
        Files.writeString(w.getParent().resolve("session.lock"), "lock");
        return w.getParent();
    }

    @Test
    void backupHoldsTheWorldWithoutTheLockFile() throws IOException {
        Path folder = sampleWorld("mining");
        Path zip = tmp.resolve("backups").resolve("mining-20261222-120000.zip");
        assertEquals(2, WorldFiles.backup(folder, zip));
        try (ZipFile z = new ZipFile(zip.toFile())) {
            assertNotNull(z.getEntry("level.dat"));
            assertNotNull(z.getEntry("region/r.0.0.mca"));
            assertNull(z.getEntry("session.lock"));
        }
        assertFalse(Files.exists(zip.resolveSibling(zip.getFileName() + ".part")));
    }

    @Test
    void backupOfAMissingFolderFailsAndLeavesNothingBehind() {
        Path zip = tmp.resolve("backups").resolve("gone-20261222-120000.zip");
        assertThrows(IOException.class, () -> WorldFiles.backup(tmp.resolve("nowhere"), zip));
        assertFalse(Files.exists(zip));
    }

    @Test
    void deleteOnlyRemovesAPlainWorldFolderDirectlyInTheRoot() throws IOException {
        sampleWorld("mining");
        Path root = tmp.resolve("levels");
        Path outside = Files.createDirectories(tmp.resolve("important"));
        Files.writeString(outside.resolve("keep.txt"), "x");
        assertFalse(WorldFiles.deleteWorldFolder(root, "../important"));
        assertFalse(WorldFiles.deleteWorldFolder(root, "Mining"));
        assertFalse(WorldFiles.deleteWorldFolder(root, ""));
        assertTrue(Files.exists(outside.resolve("keep.txt")));
        assertTrue(Files.exists(root.resolve("mining")));
        assertTrue(WorldFiles.deleteWorldFolder(root, "mining"));
        assertFalse(Files.exists(root.resolve("mining")));
        assertTrue(WorldFiles.deleteWorldFolder(root, "mining"), "already gone counts as done");
    }

    @Test
    void deleteDoesNotFollowALinkOutOfTheRoot() throws IOException {
        Path root = Files.createDirectories(tmp.resolve("levels"));
        Path outside = Files.createDirectories(tmp.resolve("important"));
        Files.writeString(outside.resolve("keep.txt"), "x");
        try {
            Files.createSymbolicLink(root.resolve("linked"), outside);
        } catch (UnsupportedOperationException | IOException e) {
            return; // no symlinks on this file system
        }
        assertFalse(WorldFiles.deleteWorldFolder(root, "linked"));
        assertTrue(Files.exists(outside.resolve("keep.txt")));
    }

    @Test
    void pruneKeepsTheNewestBackups() throws IOException {
        Path dir = Files.createDirectories(tmp.resolve("backups"));
        for (int d = 1; d <= 6; d++) {
            Files.writeString(dir.resolve("mining-2026120" + d + "-100000.zip"), "z");
        }
        Files.writeString(dir.resolve("other-20261201-100000.zip"), "z");
        Files.writeString(dir.resolve("mining-copy-20261201-100000.zip"), "z");
        assertEquals(6, WorldFiles.backupsOf(dir, "mining").size());
        WorldFiles.prune(dir, "mining", 3);
        List<Path> left = WorldFiles.backupsOf(dir, "mining");
        assertEquals(3, left.size());
        assertEquals("mining-20261206-100000.zip", left.getFirst().getFileName().toString());
        assertTrue(Files.exists(dir.resolve("other-20261201-100000.zip")));
        assertTrue(Files.exists(dir.resolve("mining-copy-20261201-100000.zip")));
    }
}
