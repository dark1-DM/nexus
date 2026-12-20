package dev.nexus.holograms;

import dev.nexus.core.NexusCore;
import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusHologramsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusHolograms plugin;
    private HologramService holo;
    private org.bukkit.World world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        // MockBukkit does not load chunks by itself; the plugin only draws in loaded chunks.
        world.loadChunk(0, 0);
        world.loadChunk(0, -1);
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusHolograms.class);
        holo = plugin.holograms();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        server.getScheduler().performTicks(2);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
    }

    private List<TextDisplay> texts() {
        return new ArrayList<>(world.getEntitiesByClass(TextDisplay.class));
    }

    private String plain(TextDisplay d) {
        return dev.nexus.core.message.TextFormatter.plain(d.text());
    }

    @Test
    void createAddsEntitiesAndDeleteRemovesThem() {
        assertEquals(HologramService.Result.OK, holo.create("spawn", new Location(world, 0, 70, 0), "<gold>Welcome"));
        assertEquals(HologramService.Result.OK, holo.addLine("spawn", Line.text("second")));
        assertEquals(2, texts().size());
        assertEquals("Welcome", plain(texts().stream().filter(t -> plain(t).startsWith("W")).findFirst().orElseThrow()));
        holo.delete("spawn");
        assertEquals(0, texts().size());
        assertNull(holo.get("spawn"));
    }

    @Test
    void rejectsBadInput() {
        Location at = new Location(world, 0, 70, 0);
        assertEquals(HologramService.Result.BAD_NAME, holo.create("bad name", at, "x"));
        assertEquals(HologramService.Result.BAD_NAME, holo.create("", at, "x"));
        assertEquals(HologramService.Result.OK, holo.create("a", at, "x"));
        assertEquals(HologramService.Result.EXISTS, holo.create("A", at, "x"));
        assertEquals(HologramService.Result.BAD_LINE, holo.removeLine("a", 0), "the last line stays");
        assertEquals(HologramService.Result.BAD_LINE, holo.setLine("a", 5, Line.text("y")));
        assertEquals(HologramService.Result.BAD_LINE, holo.addLine("a", Line.text("x".repeat(401))));
        assertEquals(HologramService.Result.UNKNOWN, holo.addLine("zzz", Line.text("y")));
        assertEquals(HologramService.Result.BAD_VALUE, holo.setPermission("a", "no spaces allowed"));
        assertEquals(HologramService.Result.BAD_VALUE, holo.setInterval("a", -1));
        for (int i = 1; i < HologramService.MAX_LINES; i++) {
            assertEquals(HologramService.Result.OK, holo.addLine("a", Line.text("l" + i)));
        }
        assertEquals(HologramService.Result.TOO_MANY, holo.addLine("a", Line.text("one more")));
    }

    @Test
    void linesCanBeInsertedSwappedAndRemoved() {
        holo.create("a", new Location(world, 0, 70, 0), "one");
        holo.addLine("a", Line.text("three"));
        assertEquals(HologramService.Result.OK, holo.insertLine("a", 1, Line.text("two")));
        assertEquals(List.of("one", "two", "three"), holo.get("a").lines().stream().map(Line::content).toList());
        holo.swapLines("a", 0, 2);
        assertEquals("three", holo.get("a").lines().getFirst().content());
        holo.removeLine("a", 0);
        assertEquals(2, holo.get("a").lines().size());
        assertEquals(2, texts().size());
    }

    @Test
    void holograms_survive_a_reload_from_the_database() throws Exception {
        holo.create("keep", new Location(world, 5, 70, 5), "hello");
        holo.addLine("keep", Line.item("DIAMOND"));
        holo.setPermission("keep", "some.perm");
        holo.setInterval("keep", 40);
        holo.setPersonal("keep", true);
        holo.hideFor("keep", java.util.UUID.nameUUIDFromBytes("x".getBytes()), true);
        settle();
        holo.stop();
        holo.loadFromStore();
        Hologram h = holo.get("keep");
        assertNotNull(h);
        assertEquals(2, h.lines().size());
        assertEquals(Line.Type.ITEM, h.lines().get(1).type());
        assertEquals("some.perm", h.permission());
        assertEquals(40, h.updateTicks());
        assertTrue(h.personal());
        assertEquals(1, h.hiddenFor().size());
        assertEquals(5.0, h.location().x());
    }

    @Test
    void textRefreshesWhenAPlaceholderChanges() {
        AtomicInteger counter = new AtomicInteger();
        core.placeholders().register("htest", (p, params) -> String.valueOf(counter.get()));
        holo.create("live", new Location(world, 0, 70, 0), "n=%nexus_htest_v%");
        holo.setInterval("live", 20);
        assertEquals("n=0", plain(texts().getFirst()));
        counter.set(7);
        server.getScheduler().performTicks(25);
        assertEquals("n=7", plain(texts().getFirst()));
    }

    @Test
    void zeroIntervalNeverRefreshes() {
        AtomicInteger counter = new AtomicInteger();
        core.placeholders().register("htest", (p, params) -> String.valueOf(counter.get()));
        holo.create("still", new Location(world, 0, 70, 0), "n=%nexus_htest_v%");
        holo.setInterval("still", 0);
        counter.set(3);
        server.getScheduler().performTicks(100);
        assertEquals("n=0", plain(texts().getFirst()));
    }

    @Test
    void personalHologramsGetOneCopyPerNearbyViewer() {
        PlayerMock a = server.addPlayer("Alice");
        PlayerMock b = server.addPlayer("Bob");
        a.teleport(new Location(world, 0, 70, 0));
        b.teleport(new Location(world, 1, 70, 0));
        core.placeholders().register("htest", (p, params) -> p == null ? "?" : p.getName());
        holo.create("me", new Location(world, 0, 71, 0), "hi %nexus_htest_name%");
        holo.setPersonal("me", true);
        server.getScheduler().performTicks(12);
        List<String> seen = texts().stream().map(this::plain).sorted().toList();
        assertEquals(List.of("hi Alice", "hi Bob"), seen);
        b.teleport(new Location(world, 500, 70, 500));
        server.getScheduler().performTicks(12);
        assertEquals(List.of("hi Alice"), texts().stream().map(this::plain).toList());
    }

    @Test
    void stopRemovesEveryEntityAndDisableIsClean() {
        holo.create("a", new Location(world, 0, 70, 0), "x");
        holo.addLine("a", Line.text("y"));
        assertEquals(2, holo.spawnedEntities());
        holo.stop();
        assertEquals(0, world.getEntitiesByClass(Display.class).size());
        MockBukkit.getMock().getPluginManager().disablePlugin(plugin);
        assertEquals(0, world.getEntitiesByClass(Display.class).size());
    }

    @Test
    void disabledHologramIsNotDrawn() {
        holo.create("a", new Location(world, 0, 70, 0), "x");
        holo.setEnabled("a", false);
        assertEquals(0, texts().size());
        holo.setEnabled("a", true);
        assertEquals(1, texts().size());
    }

    @Test
    void importsDecentHologramsFiles() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(new java.io.StringReader("""
                location: world:10.5:64.0:-3.5
                enabled: true
                display-range: 32
                pages:
                - lines:
                  - content: '&aTop line'
                    height: 0.3
                  - content: '#ICON: DIAMOND_SWORD'
                    height: 0.5
                """));
        List<String> skipped = new ArrayList<>();
        Hologram h = DecentImporter.read("imported", y, skipped);
        assertNotNull(h, skipped.toString());
        assertEquals(2, h.lines().size());
        assertEquals(Line.text("&aTop line"), h.lines().get(0));
        assertEquals(Line.item("DIAMOND_SWORD"), h.lines().get(1));
        assertEquals(32, h.viewDistance());
        assertEquals(HologramService.Result.OK, holo.add(h));
        assertEquals(2, holo.spawnedEntities());
    }

    @Test
    void importSkipsBrokenFiles() {
        List<String> skipped = new ArrayList<>();
        assertNull(DecentImporter.read("nolocation", new YamlConfiguration(), skipped));
        assertNull(DecentImporter.read("badnum", YamlConfiguration.loadConfiguration(new java.io.StringReader("location: w:a:b:c")), skipped));
        assertEquals(2, skipped.size());
    }

    @Test
    void commandsCreateAndDelete() {
        PlayerMock admin = server.addPlayer("Admin");
        admin.addAttachment(plugin, "nexusholograms.admin", true);
        admin.setOp(true);
        admin.performCommand("holo create demo <red>Hello there");
        assertNotNull(holo.get("demo"));
        admin.performCommand("holo addline demo second line");
        assertEquals(2, holo.get("demo").lines().size());
        assertEquals("second line", holo.get("demo").lines().get(1).content());
        admin.performCommand("holo removeline demo 2");
        assertEquals(1, holo.get("demo").lines().size());
        admin.performCommand("holo delete demo");
        assertNull(holo.get("demo"));
    }

    @Test
    void nonAdminsCannotUseTheCommand() {
        PlayerMock p = server.addPlayer("Plain");
        p.performCommand("holo create nope text");
        assertNull(holo.get("nope"));
    }

    @Test
    void editorMenuOpens() {
        PlayerMock admin = server.addPlayer("Admin");
        admin.setOp(true);
        holo.create("demo", new Location(world, 0, 70, 0), "x");
        new dev.nexus.holograms.menu.HologramEditorMenu(plugin, "demo").open(admin);
        assertNotNull(admin.getOpenInventory().getTopInventory());
        assertTrue(admin.getOpenInventory().getTopInventory().getHolder(false) instanceof dev.nexus.holograms.menu.HologramEditorMenu);
    }

    @Test
    void itemLineParsing() {
        assertNotNull(HologramView.parseItem("diamond"));
        assertNotNull(HologramView.parseItem("head:Notch"));
        assertNull(HologramView.parseItem("not_a_material"));
        assertNull(HologramView.parseItem("air"));
    }
}
