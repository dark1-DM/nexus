package dev.nexus.achievements;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.progress.CustomProgress;
import dev.nexus.core.progress.NexusProgressEvent;
import dev.nexus.core.progress.ProgressType;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(90)
class NexusAchievementsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusAchievements plugin;
    private AchievementService service;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusAchievements.class);
        service = plugin.service();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(3);
    }

    private PlayerMock join(String name) {
        PlayerMock p = server.addPlayer(name);
        for (int i = 0; i < 20 && !service.loaded(p.getUniqueId()); i++) {
            settle();
        }
        assertTrue(service.loaded(p.getUniqueId()));
        drain(p);
        return p;
    }

    private static String drain(PlayerMock p) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = p.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private void fire(PlayerMock p, ProgressType type, String key, int amount, boolean placed) {
        server.getPluginManager().callEvent(new NexusProgressEvent(p, type, key, amount, p.getLocation(), placed, null));
    }

    @Test
    void catalogLoadsAndSkipsBrokenEntries() {
        assertEquals(5, service.catalog().size());
        assertEquals(List.of("combat", "mining", "farming"), service.catalog().categories());
        plugin.settingsFile(); // config present
        assertNotNull(service.catalog().get("first-blood"));
        assertEquals(50, service.catalog().get("zombie-hunter").amount());
    }

    @Test
    void killingAZombieUnlocksTheFirstAchievementAndPaysTheReward() {
        PlayerMock p = join("Alice");
        fire(p, ProgressType.MOB_KILL, "SKELETON", 1, false);
        assertFalse(service.done(p.getUniqueId(), "first-blood"), "wrong mob");
        fire(p, ProgressType.MOB_KILL, "ZOMBIE", 1, false);
        assertTrue(service.done(p.getUniqueId(), "first-blood"));
        assertTrue(drain(p).contains("Achievement unlocked: First Blood"));
        assertEquals(1, p.getLevel(), "reward given (money is checked live with NexusEconomy)");
        fire(p, ProgressType.MOB_KILL, "ZOMBIE", 1, false);
        assertEquals(1, p.getLevel(), "no second reward");
    }

    @Test
    void progressCountsUpAndPrerequisitesGateIt() {
        PlayerMock p = join("Alice");
        for (int i = 0; i < 3; i++) {
            fire(p, ProgressType.MOB_KILL, "ZOMBIE", 1, false);
        }
        // zombie-hunter requires first-blood, which was done by the first kill, so the next kills count
        assertEquals(2, service.progress(p.getUniqueId(), "zombie-hunter"));
        for (int i = 0; i < 48; i++) {
            fire(p, ProgressType.MOB_KILL, "ZOMBIE", 1, false);
        }
        assertTrue(service.done(p.getUniqueId(), "zombie-hunter"));
    }

    @Test
    void placedBlocksDoNotCountAndWildcardsMatch() {
        PlayerMock p = join("Alice");
        for (int i = 0; i < 100; i++) {
            fire(p, ProgressType.BLOCK_BREAK, "DIAMOND_ORE", 1, true);
        }
        assertEquals(0, service.progress(p.getUniqueId(), "deep-digger"), "player-placed blocks are ignored");
        for (int i = 0; i < 60; i++) {
            fire(p, ProgressType.BLOCK_BREAK, "IRON_ORE", 1, false);
        }
        for (int i = 0; i < 40; i++) {
            fire(p, ProgressType.BLOCK_BREAK, "ANCIENT_DEBRIS", 1, false);
        }
        assertTrue(service.done(p.getUniqueId(), "deep-digger"));
        fire(p, ProgressType.BLOCK_BREAK, "STONE", 1, false);
        assertEquals(100, service.progress(p.getUniqueId(), "deep-digger"));
    }

    @Test
    void progressSurvivesQuitAndRejoin() {
        PlayerMock p = join("Alice");
        UUID id = p.getUniqueId();
        fire(p, ProgressType.FISH, "COD", 4, false);
        fire(p, ProgressType.MOB_KILL, "ZOMBIE", 1, false);
        p.disconnect();
        settle();
        settle();
        assertFalse(service.loaded(id));
        server.addPlayer(new PlayerMock(server, "Alice", id));
        for (int i = 0; i < 20 && !service.loaded(id); i++) {
            settle();
        }
        assertEquals(4, service.progress(id, "angler"));
        assertTrue(service.done(id, "first-blood"));
    }

    @Test
    void titlesAreChosenOnlyWhenEarnedAndOwnedHere() {
        PlayerMock p = join("Alice");
        UUID id = p.getUniqueId();
        assertFalse(service.selectTitle(p, "first-blood"), "not earned yet");
        assertEquals("", service.titleText(id));
        service.grant(p, "first-blood");
        assertTrue(service.selectTitle(p, "first-blood"));
        assertEquals("<red>Slayer", service.titleText(id));
        assertEquals("Slayer", TextFormatter.plain(service.titleComponent(id)));
        assertEquals("", service.badge(id), "no badge chosen yet");
        assertTrue(service.selectBadge(p, "first-blood"));
        assertEquals("⚔", service.badge(id));
        service.revoke(id, "first-blood");
        assertEquals("", service.titleText(id), "a revoked achievement takes the title away");
        assertEquals("", service.badge(id));
        assertFalse(service.selectTitle(p, "zombie-hunter"));
    }

    @Test
    void chosenTitleIsSavedAndReadableForOfflinePlayers() throws Exception {
        PlayerMock p = join("Alice");
        UUID id = p.getUniqueId();
        service.grant(p, "first-blood");
        service.selectTitle(p, "first-blood");
        service.selectBadge(p, "first-blood");
        p.disconnect();
        settle();
        settle();
        var summary = service.summary(id);
        for (int i = 0; i < 20 && !summary.isDone(); i++) {
            settle();
        }
        var s = summary.get();
        assertEquals(1, s.completed());
        assertEquals(5, s.total());
        assertEquals("<red>Slayer", s.title());
        assertEquals("⚔", s.badge());
    }

    @Test
    void customProgressFromOtherPluginsCounts() {
        plugin.settingsFile();
        var file = server.getPluginManager().getPlugin("NexusAchievements");
        assertNotNull(file);
        // a CUSTOM achievement in the catalog
        var def = plugin.nexus().configs().load(plugin, "achievements.yml");
        def.set("achievements.dungeon.name", "Dungeon Crawler");
        def.set("achievements.dungeon.type", "CUSTOM");
        def.set("achievements.dungeon.keys", List.of("nexusdungeons:floor_cleared"));
        def.set("achievements.dungeon.amount", 2);
        service.update(AchievementCatalog.load(def, plugin.getLogger()), true);
        PlayerMock p = join("Alice");
        CustomProgress.fire(p, "nexusdungeons:floor_cleared", 1, p.getLocation());
        assertFalse(service.done(p.getUniqueId(), "dungeon"));
        CustomProgress.fire(p, "nexusdungeons:floor_cleared", 1, p.getLocation());
        assertTrue(service.done(p.getUniqueId(), "dungeon"));
    }

    @Test
    void unlockFiresAnEventAndAnnouncesToOthers() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        List<String> seen = new ArrayList<>();
        server.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void on(AchievementUnlockedEvent e) {
                seen.add(e.player().getName() + ":" + e.achievement().id());
            }
        }, plugin);
        service.grant(a, "angler");
        assertEquals(List.of("Alice:angler"), seen);
        assertTrue(drain(b).contains("Alice unlocked Angler"));
        assertFalse(service.grant(a, "angler"), "already done");
        assertFalse(service.grant(a, "nope"));
    }

    @Test
    void hiddenAchievementsStayOutOfTheMenuUntilDone() {
        PlayerMock p = join("Alice");
        new dev.nexus.achievements.menu.AchievementsMenu(plugin, dev.nexus.achievements.menu.AchievementsMenu.Mode.ALL).open(p);
        settle();
        assertEquals(4, countItems(p), "five minus the hidden one");
        service.grant(p, "secret-garden");
        new dev.nexus.achievements.menu.AchievementsMenu(plugin, dev.nexus.achievements.menu.AchievementsMenu.Mode.ALL).open(p);
        settle();
        assertEquals(5, countItems(p));
    }

    private int countItems(PlayerMock p) {
        int n = 0;
        for (var item : p.getOpenInventory().getTopInventory().getContents()) {
            if (item != null && item.getType() != org.bukkit.Material.AIR && item.getType() != org.bukkit.Material.BLACK_STAINED_GLASS_PANE
                    && item.getType() != org.bukkit.Material.GRAY_STAINED_GLASS_PANE && item.getType() != org.bukkit.Material.PURPLE_STAINED_GLASS_PANE
                    && item.getType() != org.bukkit.Material.BLUE_STAINED_GLASS_PANE && item.getType() != org.bukkit.Material.BOOK
                    && item.getType() != org.bukkit.Material.NAME_TAG && item.getType() != org.bukkit.Material.BARRIER
                    && item.getType() != org.bukkit.Material.ARROW) {
                n++;
            }
        }
        return n;
    }

    @Test
    void commandsWork() {
        PlayerMock p = join("Alice");
        p.performCommand("achievements title first-blood");
        assertTrue(drain(p).contains("not earned"));
        server.getConsoleSender();
        p.addAttachment(plugin, "nexusachievements.admin", true);
        p.performCommand("achievements grant Alice first-blood");
        assertTrue(service.done(p.getUniqueId(), "first-blood"));
        drain(p);
        p.performCommand("achievements title first-blood");
        assertEquals("<red>Slayer", service.titleText(p.getUniqueId()));
        p.performCommand("achievements title none");
        assertEquals("", service.titleText(p.getUniqueId()));
        p.performCommand("achievements progress Alice angler 3");
        assertEquals(3, service.progress(p.getUniqueId(), "angler"));
        p.performCommand("achievements revoke Alice first-blood");
        assertFalse(service.done(p.getUniqueId(), "first-blood"));
        drain(p);
        p.performCommand("achievements info nonexistent");
        assertTrue(drain(p).contains("no achievement"));
    }

    @Test
    void adminCommandsNeedThePermission() {
        PlayerMock p = join("Alice");
        p.performCommand("achievements grant Alice angler");
        assertFalse(service.done(p.getUniqueId(), "angler"));
    }

    @Test
    void capabilityIsProvided() {
        assertTrue(core.capabilities().has("social.achievements"));
        assertNotNull(server.getServicesManager().load(AchievementService.class));
        assertNotNull(new Location(null, 0, 0, 0));
    }
}
