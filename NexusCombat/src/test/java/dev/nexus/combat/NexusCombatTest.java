package dev.nexus.combat;

import dev.nexus.combat.menu.CombatMenu;
import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.teleport.TeleportResult;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.InventoryHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusCombatTest {

    private ServerMock server;
    private NexusCore core;
    private NexusCombat plugin;
    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final AtomicLong playtime = new AtomicLong(10_000);

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusCombat.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        plugin.combat().setClock(now::get);
        plugin.combat().setPlaytime(p -> playtime.get());
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
        org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
    }

    private PlayerMock join(String name) throws Exception {
        PlayerMock p = server.addPlayer(name);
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

    private EntityDamageByEntityEvent hit(org.bukkit.entity.Entity attacker, org.bukkit.entity.Entity victim) {
        @SuppressWarnings("deprecation")
        EntityDamageByEntityEvent e = new EntityDamageByEntityEvent(attacker, victim,
                EntityDamageEvent.DamageCause.ENTITY_ATTACK, 2.0);
        server.getPluginManager().callEvent(e);
        return e;
    }

    private boolean command(PlayerMock p, String line) {
        PlayerCommandPreprocessEvent e = new PlayerCommandPreprocessEvent(p, line);
        server.getPluginManager().callEvent(e);
        return e.isCancelled();
    }

    @Test
    void hitTagsBothPlayersAndExpires() throws Exception {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        assertFalse(hit(alice, bob).isCancelled());
        assertTrue(plugin.combat().isTagged(alice.getUniqueId()));
        assertTrue(plugin.combat().isTagged(bob.getUniqueId()));
        assertEquals(bob.getUniqueId(), plugin.combat().opponent(alice.getUniqueId()).orElseThrow());
        assertTrue(drain(alice).contains("You are in combat with Bob"));

        // A second hit while tagged restarts the timer without a new message.
        now.addAndGet(10_000);
        hit(bob, alice);
        assertEquals(15_000, plugin.combat().remainingMillis(alice.getUniqueId()));
        assertFalse(drain(alice).contains("You are in combat"));

        now.addAndGet(15_001);
        plugin.combat().tick();
        assertFalse(plugin.combat().isTagged(alice.getUniqueId()));
        assertTrue(drain(alice).contains("no longer in combat"));
    }

    @Test
    void cancelledHitsAndMobsDoNotTag() throws Exception {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        @SuppressWarnings("deprecation")
        EntityDamageByEntityEvent cancelled = new EntityDamageByEntityEvent(alice, bob,
                EntityDamageEvent.DamageCause.ENTITY_ATTACK, 2.0);
        cancelled.setCancelled(true);
        server.getPluginManager().callEvent(cancelled);
        assertFalse(plugin.combat().isTagged(alice.getUniqueId()));

        Zombie zombie = alice.getWorld().spawn(alice.getLocation(), Zombie.class);
        hit(zombie, alice);
        assertFalse(plugin.combat().isTagged(alice.getUniqueId()), "mob damage is off by default");
        plugin.settingsFile().set("combat.tag-on-mob-damage", true);
        plugin.settingsFile().save();
        plugin.reload();
        hit(zombie, alice);
        assertTrue(plugin.combat().isTagged(alice.getUniqueId()));
    }

    @Test
    void blacklistedCommandsAreBlockedWhileTagged() throws Exception {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        assertFalse(command(alice, "/spawn"));
        hit(alice, bob);
        drain(alice);
        assertTrue(command(alice, "/spawn"));
        assertTrue(command(alice, "/home base"));
        assertTrue(command(alice, "/minecraft:gamemode creative"));
        assertTrue(drain(alice).contains("You can't use /spawn in combat"));
        assertFalse(command(alice, "/msg Bob hi"));
        assertFalse(command(alice, "/homeless"), "only whole command names match");

        alice.addAttachment(plugin, "nexuscombat.bypass.commands", true);
        assertFalse(command(alice, "/spawn"));
    }

    @Test
    void whitelistModeOnlyAllowsListedCommands() throws Exception {
        plugin.settingsFile().set("while-tagged.command-mode", "whitelist");
        plugin.settingsFile().set("while-tagged.commands", java.util.List.of("msg", "r"));
        plugin.settingsFile().save();
        plugin.reload();
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        hit(alice, bob);
        assertFalse(command(alice, "/msg Bob help"));
        assertTrue(command(alice, "/warp shop"));
    }

    @Test
    void nexusTeleportsAreBlockedWhileTagged() throws Exception {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        Location dest = alice.getLocation().clone().add(50, 0, 0);
        core.teleports().setExecutor((p, loc) -> java.util.concurrent.CompletableFuture.completedFuture(p.teleport(loc)));
        hit(alice, bob);
        drain(alice);
        var result = core.teleports().teleport(alice, dest, new dev.nexus.core.teleport.TeleportRequest(0, false, false, false, null, "home"));
        server.getScheduler().performTicks(2);
        assertEquals(TeleportResult.BLOCKED, result.get(1, TimeUnit.SECONDS));
        assertTrue(drain(alice).contains("You can't teleport in combat"));
        assertNotEquals(dest.getBlockX(), alice.getLocation().getBlockX());

        plugin.combat().untag(alice, false);
        var ok = core.teleports().teleport(alice, dest, new dev.nexus.core.teleport.TeleportRequest(0, false, false, false, null, "home"));
        server.getScheduler().performTicks(2);
        assertEquals(TeleportResult.SUCCESS, ok.get(1, TimeUnit.SECONDS));
    }

    @Test
    void combatLoggingKillsAndBroadcasts() throws Exception {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        hit(alice, bob);
        drain(bob);
        server.getPluginManager().callEvent(new PlayerQuitEvent(alice, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertEquals(0.0, alice.getHealth());
        assertTrue(drain(bob).contains("Alice logged out during combat with Bob"));
        assertFalse(plugin.combat().isTagged(alice.getUniqueId()));

        // Kicked players are not punished by default.
        PlayerMock carl = join("Carl");
        hit(carl, bob);
        server.getPluginManager().callEvent(new PlayerQuitEvent(carl, Component.empty(), PlayerQuitEvent.QuitReason.KICKED));
        assertEquals(20.0, carl.getHealth());
    }

    @Test
    void pvpToggleBlocksFightsBothWays() throws Exception {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        settle();
        bob.performCommand("pvp off");
        settle();
        assertTrue(drain(bob).contains("PvP is now off"));
        assertTrue(hit(alice, bob).isCancelled());
        assertTrue(hit(bob, alice).isCancelled());
        assertFalse(plugin.combat().isTagged(alice.getUniqueId()));

        // The cooldown stops instant re-toggling.
        bob.performCommand("pvp on");
        assertTrue(drain(bob).contains("You can change your PvP again in"));
        now.addAndGet(61_000);
        bob.performCommand("pvp on");
        assertTrue(drain(bob).contains("PvP is now on"));
        assertFalse(hit(alice, bob).isCancelled());

        // Tagged players can't switch PvP off to escape.
        now.addAndGet(61_000);
        hit(alice, bob);
        drain(bob);
        bob.performCommand("pvp off");
        assertTrue(drain(bob).contains("can't change your PvP while in combat"));
        assertTrue(plugin.combat().pvpEnabled(bob));

        // The setting is stored and read back on the next join.
        plugin.combat().untag(bob, false);
        bob.performCommand("pvp off");
        settle();
        plugin.combat().forget(bob.getUniqueId());
        plugin.combat().load(bob);
        settle();
        assertFalse(plugin.combat().pvpEnabled(bob));
    }

    @Test
    void newPlayerProtectionAndStatusMenu() throws Exception {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        playtime.set(10 * 60); // 10 minutes played, protection is 30
        assertEquals(20, plugin.combat().protectionMinutesLeft(bob));
        assertTrue(hit(alice, bob).isCancelled());
        assertEquals(CombatService.Block.ATTACKER_PROTECTED, plugin.combat().canFight(alice, bob));

        // The menu shows the protection button; clicking it ends protection for that player only.
        alice.performCommand("combat");
        InventoryHolder holder = alice.getOpenInventory().getTopInventory().getHolder();
        assertInstanceOf(CombatMenu.class, holder);
        int protectionSlot = 15;
        assertEquals(org.bukkit.Material.TOTEM_OF_UNDYING, alice.getOpenInventory().getTopInventory().getItem(protectionSlot).getType());
        alice.simulateInventoryClick(alice.getOpenInventory(), ClickType.LEFT, protectionSlot);
        assertEquals(0, plugin.combat().protectionMinutesLeft(alice));
        assertEquals(CombatService.Block.VICTIM_PROTECTED, plugin.combat().canFight(alice, bob));

        // /pvp on ends protection too.
        bob.performCommand("pvp on");
        assertTrue(drain(bob).contains("protection has ended"));
        assertFalse(hit(alice, bob).isCancelled());
        assertTrue(plugin.combat().isTagged(bob.getUniqueId()));

        assertEquals("yes", core.placeholders().resolve(bob, "combat_tagged"));
        assertEquals("15", core.placeholders().resolve(bob, "combat_time_left"));
        assertEquals("on", core.placeholders().resolve(bob, "combat_pvp"));
    }
}
