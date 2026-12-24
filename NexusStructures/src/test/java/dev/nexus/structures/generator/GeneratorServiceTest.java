package dev.nexus.structures.generator;

import dev.nexus.core.NexusCore;
import dev.nexus.structures.NexusStructures;
import dev.nexus.structures.PlaceResult;
import dev.nexus.structures.Placement;
import dev.nexus.structures.menu.GeneratorMenu;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/** Generating, saving and placing through the plugin, the command and the menu. */
@Timeout(120)
class GeneratorServiceTest {

    private ServerMock server;
    private NexusCore core;
    private NexusStructures plugin;
    private GeneratorService generators;
    private World world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusStructures.class);
        generators = plugin.generators();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        server.getScheduler().performTicks(3);
        core.database().awaitQueued(5000);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private <T> T await(CompletableFuture<T> f) {
        for (int i = 0; i < 600 && !f.isDone(); i++) {
            core.database().awaitQueued(5000);
            server.getScheduler().performTicks(1);
            try {
                Thread.sleep(2);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        assertTrue(f.isDone(), "did not finish");
        return f.join();
    }

    private PlayerMock player(String name, boolean op) {
        PlayerMock p = server.addPlayer(name);
        p.teleport(new Location(world, 100, 64, 100));
        p.setOp(op);
        return p;
    }

    private void settle() {
        for (int i = 0; i < 50; i++) {
            core.database().awaitQueued(5000);
            server.getScheduler().performTicks(1);
            try {
                Thread.sleep(2);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Test
    void aHouseIsGeneratedSavedPlacedAndUndone() throws Exception {
        PlayerMock p = player("builder", true);
        world.getBlockAt(100, 63, 100).setType(Material.DIRT);
        GeneratorService.Built built = await(generators.prepare(p, "house", Map.of("width", "9", "depth", "7", "palette", "stone"), null));
        assertFalse(built.reused());
        assertNotNull(plugin.service().templates().get(built.loaded().id()), "the design is a normal template now");
        assertEquals("generated", built.loaded().meta().category());
        PlaceResult r = await(generators.place(p, built, new Location(world, 100, 64, 100), 0, 0, false));
        assertTrue(r.ok(), r.status() + " " + r.detail());
        Placement placed = plugin.service().placement(r.placementId()).orElseThrow();
        assertEquals(9, placed.width());
        assertEquals(7, placed.depth());
        // centred on x=100,z=100 with the ground row one below the feet: the foundation course is at y=63
        int minX = placed.x();
        int minZ = placed.z();
        assertEquals(63, placed.y());
        assertEquals(Material.STONE_BRICKS, world.getBlockAt(minX, 64, minZ + 3).getType(), "a wall");
        assertEquals(Material.OAK_DOOR, world.getBlockAt(minX + 4, 64, minZ).getType(), "the front door");
        assertEquals(Material.AIR, world.getBlockAt(minX + 4, 65, minZ + 3).getType(), "hollow inside");
        assertTrue(await(plugin.service().undo(placed.id())));
        assertEquals(Material.DIRT, world.getBlockAt(100, 63, 100).getType(), "undo puts the old block back");
        assertEquals(Material.AIR, world.getBlockAt(minX, 64, minZ + 3).getType());
    }

    @Test
    void theSameDesignIsMadeOnceAndReused() throws Exception {
        PlayerMock p = player("ops", true);
        GeneratorService.Built a = await(generators.prepare(p, "tower", Map.of(), null));
        GeneratorService.Built b = await(generators.prepare(p, "tower", Map.of("size", "7"), null));
        assertFalse(a.reused());
        assertTrue(b.reused());
        assertEquals(a.loaded().id(), b.loaded().id());
        assertEquals(1, generators.generated());
        assertThrows(GeneratorException.class, () -> generators.prepare(p, "tower", Map.of("height", "30"), a.loaded().id()), "a custom id that exists is refused");
        GeneratorService.Built named = await(generators.prepare(p, "tower", Map.of("height", "30"), "north-tower"));
        assertEquals("north-tower", named.loaded().id());
        assertEquals(2, generators.generated());
        GeneratorException bad = assertThrows(GeneratorException.class, () -> generators.prepare(p, "tower", Map.of(), "Bad Id"));
        assertEquals("bad-id", bad.code());
    }

    @Test
    void playersAreHeldToTheLowerLimitAndTheCooldownAndAdminsAreNot() throws Exception {
        PlayerMock player = player("player", false);
        player.addAttachment(plugin, GeneratorService.PERMISSION, true);
        plugin.settingsFile().set("generators.max-volume", 5000);
        GeneratorException big = assertThrows(GeneratorException.class, () -> generators.prepare(player, "tower", Map.of("size", "15", "height", "40"), null));
        assertEquals("too-big", big.code());
        assertDoesNotThrow(() -> await(generators.prepare(player, "tower", Map.of("size", "5", "height", "8"), null)));
        GeneratorException wait = assertThrows(GeneratorException.class, () -> generators.prepare(player, "house", Map.of(), null));
        assertEquals("cooldown", wait.code());
        assertTrue(generators.cooldownLeft(player) > 0);
        PlayerMock admin = player("admin", true);
        assertDoesNotThrow(() -> await(generators.prepare(admin, "tower", Map.of("size", "15", "height", "40"), null)));
        assertDoesNotThrow(() -> await(generators.prepare(admin, "house", Map.of(), null)), "admins do not wait");
        plugin.settingsFile().set("generators.enabled", false);
        assertEquals("disabled", assertThrows(GeneratorException.class, () -> generators.prepare(admin, "house", Map.of(), null)).code());
    }

    @Test
    void aBuildThatFailsDoesNotStartTheWait() throws Exception {
        PlayerMock player = player("unlucky", false);
        player.addAttachment(plugin, GeneratorService.PERMISSION, true);
        // A file where the templates folder should be makes the save fail.
        java.io.File folder = new java.io.File(plugin.getDataFolder(), "templates");
        java.nio.file.Path moved = plugin.getDataFolder().toPath().resolve("templates-away");
        java.nio.file.Files.move(folder.toPath(), moved);
        java.nio.file.Files.writeString(folder.toPath(), "not a folder");
        CompletableFuture<GeneratorService.Built> failed = generators.prepare(player, "house", Map.of("width", "11"), null);
        for (int i = 0; i < 600 && !failed.isDone(); i++) {
            core.database().awaitQueued(5000);
            server.getScheduler().performTicks(1);
            Thread.sleep(2);
        }
        assertTrue(failed.isCompletedExceptionally(), "the save could not be made");
        assertEquals(0, generators.cooldownLeft(player), "nothing was built, so there is nothing to wait for");
        java.nio.file.Files.delete(folder.toPath());
        java.nio.file.Files.move(moved, folder.toPath());
        assertDoesNotThrow(() -> await(generators.prepare(player, "house", Map.of("width", "11"), null)));
        assertTrue(generators.cooldownLeft(player) > 0, "a build that worked still starts the wait");
    }

    @Test
    void theCommandGeneratesPlacesAndSaves() {
        PlayerMock p = player("cmd", true);
        p.performCommand("structure generate house width=9 depth=5 palette=sandstone");
        settle();
        assertEquals(Material.SMOOTH_SANDSTONE, world.getBlockAt(96, 64, 100).getType(), "the west wall stands next to the player");
        p.performCommand("structure generate wall length=12 height=5 save id=south-wall");
        settle();
        assertNotNull(plugin.service().templates().get("south-wall"));
        assertEquals(1, plugin.service().placements().size(), "save only: nothing more was placed");
        p.performCommand("structure generate house width=4");
        settle();
        boolean sawReason = false;
        String line;
        while ((line = p.nextMessage()) != null) {
            sawReason |= line.contains("Out of range");
        }
        assertTrue(sawReason, "a bad setting is explained");
        assertEquals(1, plugin.service().placements().size());
    }

    @Test
    void playersWithoutThePermissionAreTurnedAway() {
        PlayerMock p = player("nobody", false);
        p.performCommand("structure generate house");
        settle();
        assertEquals(0, plugin.service().placements().size());
        assertEquals(0, generators.generated());
    }

    @Test
    void theMenuChangesSettingsAndBuilds() {
        PlayerMock p = player("gui", true);
        p.performCommand("structure generate");
        assertInstanceOf(GeneratorMenu.class, p.getOpenInventory().getTopInventory().getHolder());
        GeneratorMenu menu = (GeneratorMenu) p.getOpenInventory().getTopInventory().getHolder();
        // layout row 2 is "#t#ppppp#": slot 10 is the type, slots 12 to 16 are width, depth, floors, roof, palette of the house
        assertTrue(menu.performClick(p, 12), "width goes from 9 to 11");
        assertTrue(menu.performClick(p, 14), "floors go from 1 to 2");
        assertInstanceOf(GeneratorMenu.class, p.getOpenInventory().getTopInventory().getHolder(), "the menu stays open while settings change");
        assertTrue(menu.performClick(p, 41), "slot 41 is the build button");
        settle();
        Placement placed = plugin.service().placements().stream().findFirst().orElseThrow();
        assertEquals(11, placed.width());
        assertEquals(7, placed.depth());
        assertEquals("generated", plugin.service().templates().get(placed.template()).meta().category());
        assertEquals(13, plugin.service().templates().get(placed.template()).template().sizeY(), "two floors are 8 high, plus the plate row and 4 roof rows");
    }

    @Test
    void theListNamesEveryGenerator() {
        PlayerMock p = player("lister", true);
        p.performCommand("structure generators");
        StringBuilder all = new StringBuilder();
        String line;
        while ((line = p.nextMessage()) != null) {
            all.append(line).append('\n');
        }
        for (String id : new String[]{"house", "tower", "wall"}) {
            assertTrue(all.toString().contains(id), id + " is listed");
        }
    }

    @Test
    void anotherPluginCanAddAGenerator() throws Exception {
        generators.registry().register(new BuildingGenerator() {
            @Override
            public String id() {
                return "pillar";
            }

            @Override
            public String name() {
                return "Pillar";
            }

            @Override
            public String description() {
                return "One column.";
            }

            @Override
            public Material icon() {
                return Material.STONE_BRICK_WALL;
            }

            @Override
            public java.util.List<Spec> specs() {
                return java.util.List.of(Spec.number("height", "Height", Material.LADDER, 1, 20, 1, 5));
            }

            @Override
            public int[] size(Params p) {
                return new int[]{1, p.number("height"), 1};
            }

            @Override
            public dev.nexus.structures.Template build(Params p, Palette palette) {
                return new dev.nexus.structures.Template.Builder(1, p.number("height"), 1).fill(0, 0, 0, 0, p.number("height") - 1, 0, palette.pillar()).build();
            }

            @Override
            public String title(Params p) {
                return "Pillar " + p.number("height");
            }
        });
        PlayerMock p = player("api", true);
        GeneratorService.Built built = await(generators.prepare(p, "pillar", Map.of("height", "3"), null));
        PlaceResult r = await(generators.place(p, built, new Location(world, 10, 64, 10), 0, 0, false));
        assertTrue(r.ok(), r.detail());
        assertEquals(Material.OAK_LOG, world.getBlockAt(10, 65, 10).getType());
    }
}
