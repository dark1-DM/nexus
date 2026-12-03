package dev.nexus.combat;

import dev.nexus.combat.event.CombatLogEvent;
import dev.nexus.combat.event.CombatTagEvent;
import dev.nexus.combat.event.CombatUntagEvent;
import dev.nexus.combat.zone.SafeZoneSource;
import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Villager;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 4 combat features: safe zones (config and external), entry blocking, logout bodies, events, item rules. */
class CombatFeaturesTest {

    private ServerMock server;
    private NexusCore core;
    private NexusCombat plugin;
    private World world;
    private final AtomicLong now = new AtomicLong(1_000_000L);

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusCombat.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        plugin.combat().setClock(now::get);
        plugin.combat().setPlaytime(p -> 100_000);
        // Spawn: a box from -10,0,-10 to 10,100,10. Market: 5 blocks around 100,64,100.
        plugin.settingsFile().raw().createSection("safe-zones.zones.spawn", Map.of("world", "world",
                "from", List.of(-10, 0, -10), "to", List.of(10, 100, 10)));
        plugin.settingsFile().raw().createSection("safe-zones.zones.market", Map.of("world", "world",
                "x", 100, "y", 64, "z", 100, "radius", 5));
        plugin.settingsFile().save();
        plugin.reload();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        for (int i = 0; i < 2; i++) {
            org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
            server.getScheduler().performTicks(2);
        }
    }

    private PlayerMock join(String name, double x, double z) throws Exception {
        PlayerMock p = server.addPlayer(name);
        p.teleport(new Location(world, x, 64, z));
        settle();
        drain(p);
        return p;
    }

    private static String drain(PlayerMock player) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = player.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private static String bars(PlayerMock player) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = player.nextActionBar()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private EntityDamageByEntityEvent hit(Entity attacker, Entity victim) {
        @SuppressWarnings("deprecation")
        EntityDamageByEntityEvent e = new EntityDamageByEntityEvent(attacker, victim, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 2.0);
        server.getPluginManager().callEvent(e);
        return e;
    }

    private PlayerMoveEvent move(PlayerMock p, double x, double z) {
        PlayerMoveEvent e = new PlayerMoveEvent(p, p.getLocation(), new Location(world, x, 64, z));
        server.getPluginManager().callEvent(e);
        if (!e.isCancelled()) {
            p.teleport(e.getTo());
        }
        return e;
    }

    private void setConfig(String path, Object value) {
        plugin.settingsFile().set(path, value);
        plugin.settingsFile().save();
        plugin.reload();
    }

    @Test
    void configZonesBoxAndSphere() {
        assertEquals("spawn", plugin.zones().zoneAt(new Location(world, 10.9, 100.5, -10)), "corners included");
        assertNull(plugin.zones().zoneAt(new Location(world, 11, 64, 0)));
        assertEquals("market", plugin.zones().zoneAt(new Location(world, 103, 64, 103)));
        assertNull(plugin.zones().zoneAt(new Location(world, 105, 64, 105)));
        World other = server.addSimpleWorld("nether");
        assertNull(plugin.zones().zoneAt(new Location(other, 0, 64, 0)), "other world");
    }

    @Test
    void noPvpInOrIntoSafeZones() throws Exception {
        PlayerMock inside = join("Inside", 0, 0);
        PlayerMock outside = join("Outside", 30, 0);
        PlayerMock other = join("Other", 32, 0);
        assertTrue(hit(outside, inside).isCancelled(), "hitting into a safe zone");
        assertTrue(hit(inside, outside).isCancelled(), "hitting out of a safe zone");
        assertFalse(plugin.combat().isTagged(inside.getUniqueId()));
        assertTrue(bars(inside).contains("No PvP in spawn"));
        assertFalse(hit(outside, other).isCancelled(), "fine outside");
        setConfig("safe-zones.block-pvp", false);
        assertFalse(hit(outside, inside).isCancelled());
        setConfig("safe-zones.enabled", false);
        assertFalse(plugin.combat().settings().safeZones());
        assertFalse(hit(outside, inside).isCancelled());
    }

    @Test
    void taggedPlayersCannotEnterSafeZones() throws Exception {
        PlayerMock alice = join("Alice", 30, 0);
        PlayerMock bob = join("Bob", 32, 0);
        assertFalse(move(alice, 12, 0).isCancelled(), "not tagged: can walk anywhere");
        assertFalse(move(alice, 30, 0).isCancelled());
        hit(bob, alice);
        drain(alice);
        assertFalse(move(alice, 12, 0).isCancelled());
        assertTrue(move(alice, 10, 0).isCancelled(), "into spawn while tagged");
        assertTrue(bars(alice).contains("can't enter a safe zone"));
        assertEquals(12, alice.getLocation().getBlockX(), "stays outside");
        assertFalse(move(alice, 12.5, 0.5).isCancelled(), "moving inside the same block is not checked");

        // Ender pearls and commands into a safe zone are blocked too; leaving is fine.
        PlayerTeleportEvent pearl = new PlayerTeleportEvent(alice, alice.getLocation(), new Location(world, 101, 64, 100),
                PlayerTeleportEvent.TeleportCause.ENDER_PEARL);
        server.getPluginManager().callEvent(pearl);
        assertTrue(pearl.isCancelled());

        alice.addAttachment(plugin, "nexuscombat.bypass.safezone", true);
        assertFalse(move(alice, 10, 0).isCancelled(), "bypass permission");
        assertFalse(move(alice, 30, 0).isCancelled(), "leaving a safe zone is always allowed");

        now.addAndGet(16_000);
        plugin.combat().tick();
        PlayerMock carl = join("Carl", 40, 0);
        hit(bob, carl);
        setConfig("safe-zones.block-entry-while-tagged", false);
        assertFalse(move(carl, 10, 0).isCancelled());
    }

    @Test
    void externalSourcesLikeWorldGuardAndErrorsSwitchThemOff() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        plugin.zones().addSource(new SafeZoneSource() {
            @Override
            public String name() {
                return "TestRegions";
            }

            @Override
            public String zoneAt(Location l) {
                calls.incrementAndGet();
                return l.getBlockX() >= 500 ? "arena-lobby" : null;
            }
        });
        PlayerMock a = join("A", 500, 0);
        PlayerMock b = join("B", 300, 0);
        assertTrue(hit(b, a).isCancelled(), "external region is a safe zone");
        assertTrue(calls.get() > 0);
        assertEquals("arena-lobby", core.placeholders().resolve(a, "combat_safezone"));
        a.setOp(true);
        a.performCommand("combat zones");
        String list = drain(a);
        assertTrue(list.contains("spawn") && list.contains("market") && list.contains("TestRegions") && list.contains("arena-lobby"), list);

        plugin.zones().addSource(new SafeZoneSource() {
            @Override
            public String name() {
                return "Broken";
            }

            @Override
            public String zoneAt(Location l) {
                throw new IllegalStateException("boom");
            }
        });
        assertNull(plugin.zones().zoneAt(new Location(world, 300, 64, 0)));
        assertEquals(1, plugin.zones().sources().size(), "broken source removed after its first error");
    }

    @Test
    void worldGuardIsOptional() {
        // WorldGuard is not installed here: no external source, plugin still runs.
        assertTrue(plugin.zones().sources().isEmpty());
        assertTrue(plugin.isEnabled());
    }

    @Test
    void tagEventsCanCancelAndChangeLength() throws Exception {
        PlayerMock alice = join("Alice", 30, 0);
        PlayerMock bob = join("Bob", 32, 0);
        AtomicBoolean cancel = new AtomicBoolean(true);
        List<CombatUntagEvent.Reason> untags = new ArrayList<>();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onTag(CombatTagEvent e) {
                if (e.getPlayer().equals(alice)) {
                    e.setCancelled(cancel.get());
                    e.setSeconds(40);
                }
            }

            @EventHandler
            public void onUntag(CombatUntagEvent e) {
                untags.add(e.reason());
            }
        }, plugin);
        hit(alice, bob);
        assertFalse(plugin.combat().isTagged(alice.getUniqueId()), "cancelled");
        assertTrue(plugin.combat().isTagged(bob.getUniqueId()));
        cancel.set(false);
        hit(alice, bob);
        assertEquals(40_000, plugin.combat().remainingMillis(alice.getUniqueId()));
        alice.setHealth(0);
        assertTrue(untags.contains(CombatUntagEvent.Reason.DEATH), untags.toString());
        plugin.combat().untag(bob, true, CombatUntagEvent.Reason.ADMIN);
        assertTrue(untags.contains(CombatUntagEvent.Reason.ADMIN));
    }

    @Test
    void mobTagLengthAndShorterTagsNeverCutLongerOnes() throws Exception {
        setConfig("combat.tag-on-mob-damage", true);
        setConfig("combat.mob-tag-seconds", 5);
        PlayerMock alice = join("Alice", 30, 0);
        PlayerMock bob = join("Bob", 32, 0);
        Zombie z = world.spawn(new Location(world, 31, 64, 0), Zombie.class);
        hit(z, alice);
        assertEquals(5_000, plugin.combat().remainingMillis(alice.getUniqueId()));
        hit(bob, alice);
        assertEquals(15_000, plugin.combat().remainingMillis(alice.getUniqueId()));
        hit(z, alice);
        assertEquals(15_000, plugin.combat().remainingMillis(alice.getUniqueId()), "a mob hit doesn't shorten a PvP tag");
    }

    @Test
    void combatLogEventCanCancelAndShutdownNeverPunishes() throws Exception {
        PlayerMock alice = join("Alice", 30, 0);
        PlayerMock bob = join("Bob", 32, 0);
        hit(alice, bob);
        plugin.setStoppingCheck(() -> true);
        server.getPluginManager().callEvent(new PlayerQuitEvent(alice, Component.empty(), PlayerQuitEvent.QuitReason.KICKED));
        assertEquals(20.0, alice.getHealth(), "server shutting down");
        plugin.setStoppingCheck(() -> false);

        PlayerMock carl = join("Carl", 34, 0);
        hit(carl, bob);
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onLog(CombatLogEvent e) {
                e.setCancelled(e.getPlayer().getName().equals("Carl"));
            }
        }, plugin);
        server.getPluginManager().callEvent(new PlayerQuitEvent(carl, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertEquals(20.0, carl.getHealth(), "cancelled by another plugin");
    }

    @Test
    void logoutBodyKilledDropsItemsAndPlayerLosesThem() throws Exception {
        setConfig("combat-log.npc.enabled", true);
        setConfig("combat-log.npc.seconds", 30);
        PlayerMock alice = join("Alice", 30, 0);
        PlayerMock bob = join("Bob", 32, 0);
        alice.getInventory().setItem(0, ItemStack.of(Material.DIAMOND_SWORD));
        alice.getInventory().setItem(EquipmentSlot.CHEST, ItemStack.of(Material.IRON_CHESTPLATE));
        alice.getInventory().addItem(ItemStack.of(Material.GOLDEN_APPLE, 5));
        hit(bob, alice);
        drain(bob);
        server.getPluginManager().callEvent(new PlayerQuitEvent(alice, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertEquals(20.0, alice.getHealth(), "not killed at once");
        assertTrue(drain(bob).contains("Their body stays for 30s"));
        Entity body = plugin.npcs().body(alice.getUniqueId());
        assertNotNull(body);
        assertTrue(body instanceof Villager);
        assertTrue(TextFormatter.plain(body.customName()).contains("Alice"));
        assertFalse(((LivingEntity) body).hasAI());
        assertEquals(Material.IRON_CHESTPLATE, ((LivingEntity) body).getEquipment().getChestplate().getType(), "wears their armour");
        assertFalse(body.isPersistent(), "never saved with the world");

        ((LivingEntity) body).setKiller(bob);
        List<ItemStack> drops = new ArrayList<>(List.of(ItemStack.of(Material.EMERALD)));
        EntityDeathEvent death = new EntityDeathEvent((LivingEntity) body, DamageSource.builder(DamageType.PLAYER_ATTACK).build(), drops);
        server.getPluginManager().callEvent(death);
        assertTrue(death.getDrops().stream().noneMatch(i -> i.getType() == Material.EMERALD), "the mob's own drops are removed");
        assertTrue(death.getDrops().stream().anyMatch(i -> i.getType() == Material.DIAMOND_SWORD));
        assertTrue(death.getDrops().stream().anyMatch(i -> i.getType() == Material.GOLDEN_APPLE && i.getAmount() == 5));
        assertTrue(death.getDrops().stream().anyMatch(i -> i.getType() == Material.IRON_CHESTPLATE));
        assertTrue(drain(bob).contains("Bob killed Alice's body"));
        assertFalse(plugin.npcs().hasBody(alice.getUniqueId()));
        settle();
        assertTrue(core.players().getData(alice.getUniqueId(), CombatService.DATA_NS, LogoutNpcs.KILLED_KEY).get(5, TimeUnit.SECONDS).isPresent(),
                "saved, so it also works after a restart");

        // Alice comes back: her items are gone.
        server.getPluginManager().callEvent(new org.bukkit.event.player.PlayerJoinEvent(alice, Component.empty()));
        settle();
        assertTrue(alice.getInventory().isEmpty());
        assertTrue(drain(alice).contains("your body was killed"));
        settle();
        assertTrue(core.players().getData(alice.getUniqueId(), CombatService.DATA_NS, LogoutNpcs.KILLED_KEY).get(5, TimeUnit.SECONDS).isEmpty());
    }

    @Test
    void logoutBodySurvivesOrPlayerReturnsFirst() throws Exception {
        setConfig("combat-log.npc.enabled", true);
        setConfig("combat-log.npc.seconds", 10);
        PlayerMock alice = join("Alice", 30, 0);
        PlayerMock bob = join("Bob", 32, 0);
        alice.getInventory().addItem(ItemStack.of(Material.DIAMOND, 3));
        hit(bob, alice);
        server.getPluginManager().callEvent(new PlayerQuitEvent(alice, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
        Entity body = plugin.npcs().body(alice.getUniqueId());
        assertNotNull(body);
        server.getScheduler().performTicks(201);
        assertFalse(plugin.npcs().hasBody(alice.getUniqueId()), "removed after npc.seconds");
        assertTrue(body.isDead() || !body.isValid());

        PlayerMock carl = join("Carl", 34, 0);
        carl.getInventory().addItem(ItemStack.of(Material.EMERALD, 2));
        hit(bob, carl);
        server.getPluginManager().callEvent(new PlayerQuitEvent(carl, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertTrue(plugin.npcs().hasBody(carl.getUniqueId()));
        server.getPluginManager().callEvent(new org.bukkit.event.player.PlayerJoinEvent(carl, Component.empty()));
        settle();
        assertFalse(plugin.npcs().hasBody(carl.getUniqueId()), "came back first: body removed");
        assertTrue(carl.getInventory().contains(Material.EMERALD, 2));
        assertTrue(drain(carl).contains("body survived"));
    }

    @Test
    void blockedItemsPearlCooldownAndBossBarStyle() throws Exception {
        setConfig("while-tagged.ender-pearl-cooldown-seconds", 10);
        setConfig("display.bossbar", true);
        setConfig("display.bossbar-color", "blue");
        setConfig("display.bossbar-style", "notched_10");
        PlayerMock alice = join("Alice", 30, 0);
        PlayerMock bob = join("Bob", 32, 0);
        ItemStack chorus = ItemStack.of(Material.CHORUS_FRUIT);
        PlayerItemConsumeEvent eat = new PlayerItemConsumeEvent(alice, chorus, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(eat);
        assertFalse(eat.isCancelled(), "not tagged");
        hit(bob, alice);
        eat = new PlayerItemConsumeEvent(alice, chorus, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(eat);
        assertTrue(eat.isCancelled(), "chorus fruit blocked while tagged");

        var pearl = alice.launchProjectile(org.bukkit.entity.EnderPearl.class);
        server.getPluginManager().callEvent(new org.bukkit.event.entity.ProjectileLaunchEvent(pearl));
        server.getScheduler().performTicks(1);
        assertEquals(200, alice.getCooldown(Material.ENDER_PEARL));

        plugin.combat().tick();
        assertEquals(1, alice.getBossBars().size());
        BossBar bar = alice.getBossBars().iterator().next();
        assertEquals(BossBar.Color.BLUE, bar.color());
        assertEquals(BossBar.Overlay.NOTCHED_10, bar.overlay());
    }
}
