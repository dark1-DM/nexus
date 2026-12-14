package dev.nexus.npc;

import dev.nexus.core.NexusCore;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.Location;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mannequin;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusNPCTest {

    private ServerMock server;
    private NexusCore core;
    private NexusNPC plugin;
    private NpcService npcs;
    private org.bukkit.World world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        world.loadChunk(0, 0);
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusNPC.class);
        npcs = plugin.npcs();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        core.teleports().setExecutor((p, l) -> {
            p.teleport(l);
            return java.util.concurrent.CompletableFuture.completedFuture(true);
        });
        plugin.settingsFile().set("click-cooldown-ms", 0);
        server.getScheduler().performTicks(2);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(3);
    }

    private Location at() {
        return new Location(world, 5, 65, 5);
    }

    private List<String> messages(PlayerMock p) {
        List<String> out = new ArrayList<>();
        net.kyori.adventure.text.Component c;
        while ((c = p.nextComponentMessage()) != null) {
            out.add(dev.nexus.core.message.TextFormatter.plain(c));
        }
        return out;
    }

    @Test
    void actionLinesParse() {
        assertNull(NpcAction.parse("say hi"));
        assertNull(NpcAction.parse("[nonsense] x"));
        assertNull(NpcAction.parse("[console]"));
        assertNull(NpcAction.parse("[console@wiggle] say hi"));
        assertNull(NpcAction.parse("[wait] abc"));
        assertNull(NpcAction.parse("[wait] 5000"));
        assertNull(NpcAction.parse("[teleport] world 1 2"));
        assertNull(NpcAction.parse("[console] " + "x".repeat(300)));
        NpcAction a = NpcAction.parse("[Player@Right] spawn");
        assertEquals(NpcAction.Type.PLAYER, a.type());
        assertEquals(NpcAction.Click.RIGHT, a.click());
        assertEquals("[player@right] spawn", a.line());
        assertNotNull(NpcAction.parse("[teleport] world 1 64 2"));
        assertNotNull(NpcAction.parse("[teleport] world:nether"));
        assertTrue(NpcAction.parse("[console@shift] x").matches(NpcAction.Click.LEFT, true));
        assertFalse(NpcAction.parse("[console@shift] x").matches(NpcAction.Click.LEFT, false));
        assertFalse(NpcAction.parse("[console@left] x").matches(NpcAction.Click.RIGHT, false));
    }

    @Test
    void playerNpcIsAMannequinAndMobNpcHasNoAi() {
        assertEquals(NpcService.Result.OK, npcs.create("guide", at(), Npc.Kind.PLAYER, null, "<gold>Guide"));
        assertEquals(NpcService.Result.OK, npcs.create("cow", at(), Npc.Kind.MOB, EntityType.COW, "Cow"));
        Entity guide = npcs.entityOf(npcs.get("guide"));
        Entity cow = npcs.entityOf(npcs.get("cow"));
        assertInstanceOf(Mannequin.class, guide);
        assertEquals(EntityType.COW, cow.getType());
        assertTrue(guide.isInvulnerable());
        assertTrue(((org.bukkit.entity.LivingEntity) cow).hasAI() == false);
        assertEquals("Guide", dev.nexus.core.message.TextFormatter.plain(guide.customName()));
        assertSame(npcs.get("guide"), npcs.of(guide));
    }

    @Test
    void badInputIsRejected() {
        assertEquals(NpcService.Result.BAD_ID, npcs.create("bad id", at(), Npc.Kind.PLAYER, null, "x"));
        assertEquals(NpcService.Result.OK, npcs.create("a", at(), Npc.Kind.PLAYER, null, "x"));
        assertEquals(NpcService.Result.EXISTS, npcs.create("A", at(), Npc.Kind.PLAYER, null, "x"));
        assertEquals(NpcService.Result.BAD_VALUE, npcs.create("w", at(), Npc.Kind.MOB, EntityType.ENDER_DRAGON, "x"));
        assertEquals(NpcService.Result.BAD_VALUE, npcs.create("p", at(), Npc.Kind.MOB, EntityType.PLAYER, "x"));
        assertEquals(NpcService.Result.BAD_VALUE, npcs.setSkin("a", "not a valid skin!"));
        assertEquals(NpcService.Result.OK, npcs.setSkin("a", "Notch"));
        assertEquals(NpcService.Result.OK, npcs.setSkin("a", "texture:abc:def"));
        assertEquals(NpcService.Result.BAD_VALUE, npcs.setSkin("a", "texture:onlyvalue"));
        assertEquals(NpcService.Result.BAD_VALUE, npcs.addAction("a", "say hi"));
        assertEquals(NpcService.Result.BAD_VALUE, npcs.setPermission("a", "no spaces"));
        assertEquals(NpcService.Result.BAD_VALUE, npcs.setGear("a", 0, "not_an_item"));
        assertEquals(NpcService.Result.OK, npcs.setGear("a", 0, "diamond_sword"));
        assertEquals("DIAMOND_SWORD", npcs.get("a").gear()[Npc.HAND]);
        assertEquals(NpcService.Result.UNKNOWN, npcs.delete("nope"));
        for (int i = 0; i < NpcService.MAX_ACTIONS; i++) {
            assertEquals(NpcService.Result.OK, npcs.addAction("a", "[message] " + i));
        }
        assertEquals(NpcService.Result.TOO_MANY, npcs.addAction("a", "[message] more"));
    }

    @Test
    void clickRunsMatchingActionsOnly() {
        npcs.create("a", at(), Npc.Kind.PLAYER, null, "A");
        npcs.addAction("a", "[message@right] right %player%");
        npcs.addAction("a", "[message@left] left");
        npcs.addAction("a", "[message] both");
        PlayerMock p = server.addPlayer("Alice");
        messages(p);
        npcs.click(p, npcs.get("a"), NpcAction.Click.RIGHT);
        assertEquals(List.of("right Alice", "both"), messages(p));
        npcs.click(p, npcs.get("a"), NpcAction.Click.LEFT);
        assertEquals(List.of("left", "both"), messages(p));
    }

    @Test
    void waitDelaysTheFollowingActions() {
        npcs.create("a", at(), Npc.Kind.PLAYER, null, "A");
        npcs.addAction("a", "[message] first");
        npcs.addAction("a", "[wait] 20");
        npcs.addAction("a", "[message] second");
        PlayerMock p = server.addPlayer("Alice");
        messages(p);
        npcs.click(p, npcs.get("a"), NpcAction.Click.RIGHT);
        assertEquals(List.of("first"), messages(p));
        server.getScheduler().performTicks(25);
        assertEquals(List.of("second"), messages(p));
    }

    @Test
    void permissionIsRequiredToUseAnNpc() {
        npcs.create("vip", at(), Npc.Kind.PLAYER, null, "VIP");
        npcs.setPermission("vip", "server.vip");
        npcs.addAction("vip", "[message] welcome");
        PlayerMock p = server.addPlayer("Alice");
        messages(p);
        npcs.click(p, npcs.get("vip"), NpcAction.Click.RIGHT);
        assertFalse(messages(p).contains("welcome"));
        p.addAttachment(plugin, "server.vip", true);
        npcs.click(p, npcs.get("vip"), NpcAction.Click.RIGHT);
        assertTrue(messages(p).contains("welcome"));
    }

    @Test
    void clicksAreRateLimitedPerPlayer() {
        plugin.settingsFile().set("click-cooldown-ms", 10_000);
        npcs.create("a", at(), Npc.Kind.PLAYER, null, "A");
        npcs.addAction("a", "[message] hit");
        PlayerMock p = server.addPlayer("Alice");
        messages(p);
        npcs.click(p, npcs.get("a"), NpcAction.Click.RIGHT);
        npcs.click(p, npcs.get("a"), NpcAction.Click.RIGHT);
        assertEquals(List.of("hit"), messages(p));
    }

    @Test
    void realClickEventsReachTheNpc() {
        npcs.create("a", at(), Npc.Kind.PLAYER, null, "A");
        npcs.addAction("a", "[message@right] r");
        npcs.addAction("a", "[message@left] l");
        Entity e = npcs.entityOf(npcs.get("a"));
        PlayerMock p = server.addPlayer("Alice");
        messages(p);
        PlayerInteractEntityEvent right = new PlayerInteractEntityEvent(p, e, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(right);
        assertTrue(right.isCancelled());
        assertEquals(List.of("r"), messages(p));
        // the off-hand copy of a click is cancelled and ignored
        PlayerInteractEntityEvent off = new PlayerInteractEntityEvent(p, e, EquipmentSlot.OFF_HAND);
        server.getPluginManager().callEvent(off);
        assertTrue(off.isCancelled());
        assertEquals(List.of(), messages(p));
        // a real server never builds a damage event for an invulnerable entity, so the left click comes from the attack event
        PrePlayerAttackEntityEvent attack = new PrePlayerAttackEntityEvent(p, e, false);
        server.getPluginManager().callEvent(attack);
        assertTrue(attack.isCancelled());
        assertEquals(List.of("l"), messages(p));
        EntityDamageByEntityEvent left = new EntityDamageByEntityEvent(p, e, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 5.0);
        server.getPluginManager().callEvent(left);
        assertTrue(left.isCancelled());
        assertEquals(List.of(), messages(p));
    }

    @Test
    void npcsTakeNoDamage() {
        npcs.create("a", at(), Npc.Kind.MOB, EntityType.VILLAGER, "A");
        Entity e = npcs.entityOf(npcs.get("a"));
        EntityDamageEvent fall = new EntityDamageEvent(e, EntityDamageEvent.DamageCause.FALL, 10.0);
        server.getPluginManager().callEvent(fall);
        assertTrue(fall.isCancelled());
    }

    @Test
    void teleportActionMovesThePlayer() {
        server.addSimpleWorld("nether");
        npcs.create("t", at(), Npc.Kind.PLAYER, null, "T");
        npcs.addAction("t", "[teleport] nether 10 70 20");
        PlayerMock p = server.addPlayer("Alice");
        npcs.click(p, npcs.get("t"), NpcAction.Click.RIGHT);
        assertEquals("nether", p.getWorld().getName());
        assertEquals(10, p.getLocation().getBlockX());
        assertEquals(20, p.getLocation().getBlockZ());
    }

    @Test
    void menuActionOpensADialogOrRunsTheMenuCommand() {
        npcs.create("m", at(), Npc.Kind.PLAYER, null, "M");
        npcs.addAction("m", "[menu] welcome");
        PlayerMock p = server.addPlayer("Alice");
        npcs.click(p, npcs.get("m"), NpcAction.Click.RIGHT);
        assertTrue(p.getOpenInventory().getTopInventory().getHolder(false) instanceof dev.nexus.npc.menu.DialogMenu);
        p.closeInventory();
        messages(p);
        plugin.openMenu(p, "nonexistent");
        assertFalse(messages(p).isEmpty(), "an unknown menu is reported");
    }

    @Test
    void npcsSurviveAReload() throws Exception {
        npcs.create("keep", at(), Npc.Kind.MOB, EntityType.WOLF, "<red>Doggo");
        npcs.setPermission("keep", "a.b");
        npcs.setLook("keep", false);
        npcs.setAnimation("keep", Npc.Animation.SWING, 9);
        npcs.setCitizens("keep", "12");
        npcs.setGear("keep", Npc.HEAD, "iron_helmet");
        npcs.addAction("keep", "[console@shift] say %player%");
        settle();
        npcs.stop();
        npcs.loadFromStore();
        npcs.start();
        Npc n = npcs.get("keep");
        assertNotNull(n);
        assertEquals(Npc.Kind.MOB, n.kind());
        assertEquals(EntityType.WOLF, n.mobType());
        assertEquals("<red>Doggo", n.displayName());
        assertEquals("a.b", n.permission());
        assertFalse(n.lookAtPlayers());
        assertEquals(Npc.Animation.SWING, n.animation());
        assertEquals(9, n.animationSeconds());
        assertEquals("12", n.citizensId());
        assertEquals("IRON_HELMET", n.gear()[Npc.HEAD]);
        assertEquals(List.of("[console@shift] say %player%"), n.actions());
        assertSame(n, npcs.boundTo("12"));
        assertNotNull(npcs.entityOf(n), "the entity is drawn again after a reload");
    }

    @Test
    void deleteAndDisableRemoveTheEntity() {
        npcs.create("a", at(), Npc.Kind.PLAYER, null, "A");
        assertEquals(1, world.getEntitiesByClass(Mannequin.class).size());
        npcs.setEnabled("a", false);
        assertEquals(0, world.getEntitiesByClass(Mannequin.class).size());
        npcs.setEnabled("a", true);
        assertEquals(1, world.getEntitiesByClass(Mannequin.class).size());
        npcs.delete("a");
        assertEquals(0, world.getEntitiesByClass(Mannequin.class).size());
    }

    @Test
    void movingAnNpcMovesItsEntity() {
        npcs.create("a", at(), Npc.Kind.PLAYER, null, "A");
        npcs.move("a", new Location(world, 9, 65, 9));
        assertEquals(9, npcs.entityOf(npcs.get("a")).getLocation().getBlockX());
        assertEquals(1, world.getEntitiesByClass(Mannequin.class).size());
    }

    @Test
    void disablingThePluginRemovesEveryEntity() {
        npcs.create("a", at(), Npc.Kind.PLAYER, null, "A");
        npcs.create("b", at(), Npc.Kind.MOB, EntityType.COW, "B");
        MockBukkit.getMock().getPluginManager().disablePlugin(plugin);
        assertEquals(0, world.getEntitiesByClass(Mannequin.class).size());
        assertEquals(0, world.getEntitiesByClass(org.bukkit.entity.Cow.class).size());
    }

    @Test
    void npcsLookAtTheNearestPlayer() {
        npcs.create("a", at(), Npc.Kind.MOB, EntityType.VILLAGER, "A");
        PlayerMock p = server.addPlayer("Alice");
        p.teleport(new Location(world, 5, 65, 9));
        server.getScheduler().performTicks(8);
        Entity e = npcs.entityOf(npcs.get("a"));
        assertEquals(0f, Math.abs(e.getLocation().getYaw()), 5f, "facing +z is yaw 0");
        p.teleport(new Location(world, 1, 65, 5));
        server.getScheduler().performTicks(8);
        assertEquals(90f, e.getLocation().getYaw(), 5f, "facing -x (west) is yaw 90 in Minecraft");
    }

    @Test
    void importsCitizensNpcs() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(new java.io.StringReader("""
                npc:
                  '3':
                    name: Bob
                    traits:
                      type: PLAYER
                      location: {world: world, x: 1.5, y: 64.0, z: 2.5, yaw: 90.0, pitch: 0.0}
                      skintrait: {skinName: Notch}
                  '4':
                    name: Cow
                    traits:
                      type: COW
                      location: {world: world, x: 3.0, y: 64.0, z: 3.0}
                  '5':
                    name: Broken
                    traits:
                      type: PLAYER
                  '6':
                    name: Dragon
                    traits:
                      type: ENDER_DRAGON
                      location: {world: world, x: 3.0, y: 64.0, z: 3.0}
                """));
        List<String> skipped = new ArrayList<>();
        var root = y.getConfigurationSection("npc");
        Npc bob = CitizensImporter.read("3", root.getConfigurationSection("3"), skipped);
        assertEquals("citizens-3", bob.id());
        assertEquals("Notch", bob.skin());
        assertEquals("3", bob.citizensId());
        assertEquals(90f, bob.location().yaw());
        assertEquals(Npc.Kind.MOB, CitizensImporter.read("4", root.getConfigurationSection("4"), skipped).kind());
        assertNull(CitizensImporter.read("5", root.getConfigurationSection("5"), skipped));
        assertNull(CitizensImporter.read("6", root.getConfigurationSection("6"), skipped));
        assertEquals(2, skipped.size());
    }

    @Test
    void commandsWorkForAdminsOnly() {
        PlayerMock admin = server.addPlayer("Admin");
        admin.setOp(true);
        admin.performCommand("nexusnpc create shopkeeper villager");
        assertNotNull(npcs.get("shopkeeper"));
        assertEquals(Npc.Kind.MOB, npcs.get("shopkeeper").kind());
        admin.performCommand("nexusnpc addaction shopkeeper [player@right] shop");
        assertEquals(List.of("[player@right] shop"), npcs.get("shopkeeper").actions());
        admin.performCommand("nexusnpc name shopkeeper <green>Shop keeper");
        assertEquals("<green>Shop keeper", npcs.get("shopkeeper").displayName());
        admin.performCommand("nexusnpc delete shopkeeper");
        assertNull(npcs.get("shopkeeper"));
        PlayerMock plain = server.addPlayer("Plain");
        plain.performCommand("nexusnpc create sneaky");
        assertNull(npcs.get("sneaky"));
    }

    @Test
    void editorAndListMenusOpen() {
        PlayerMock admin = server.addPlayer("Admin");
        admin.setOp(true);
        npcs.create("a", at(), Npc.Kind.PLAYER, null, "A");
        new dev.nexus.npc.menu.NpcEditorMenu(plugin, "a").open(admin);
        assertTrue(admin.getOpenInventory().getTopInventory().getHolder(false) instanceof dev.nexus.npc.menu.NpcEditorMenu);
        new dev.nexus.npc.menu.NpcListMenu(plugin).open(admin);
        assertTrue(admin.getOpenInventory().getTopInventory().getHolder(false) instanceof dev.nexus.npc.menu.NpcListMenu);
    }
}
