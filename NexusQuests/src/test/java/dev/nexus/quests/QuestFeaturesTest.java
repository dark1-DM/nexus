package dev.nexus.quests;

import dev.nexus.core.NexusCore;
import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.quests.menu.NpcMenu;
import net.citizensnpcs.api.CitizensAPI;
import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Villager;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.metadata.FixedMetadataValue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 4 quest features: story chains, NPCs, repeatable quests, new objectives, quest levels, editor, migration. */
class QuestFeaturesTest {

    private static final String QUESTS = """
            quests:
              intro:
                type: story
                category: combat
                name: "Intro"
                npc: "7"
                quest-xp: 100
                objectives:
                  - { type: KILL, target: ZOMBIE, amount: 2 }
                rewards: { money: 100 }
                next: second
              second:
                type: story
                name: "Second"
                npc: "7"
                quest-xp: 50
                objectives:
                  - { type: NPC, target: Guide, amount: 1 }
                rewards: { money: 50 }
              bread:
                type: repeatable
                name: "Bread"
                cooldown: 60
                max-completions: 2
                objectives:
                  - { type: COLLECT, target: BREAD, amount: 4, take: true }
                rewards: { money: 10 }
              trip:
                type: permanent
                name: "Trip"
                objectives:
                  - { type: VISIT, location: { world: world, x: 100, y: 64, z: 100, radius: 5 } }
              counter:
                type: permanent
                name: "Counter"
                objectives:
                  - { type: COMPLETE, amount: 2 }
              veteran:
                type: permanent
                name: "Veteran"
                min-level: 2
                objectives:
                  - { type: KILL, target: ZOMBIE, amount: 1 }
              off:
                type: permanent
                name: "Off"
                enabled: false
                objectives:
                  - { type: KILL, amount: 1 }
            """;

    private ServerMock server;
    private NexusCore core;
    private NexusQuests plugin;
    private TestEconomy economy;
    private World world;
    private final AtomicLong now = new AtomicLong(1_800_000_000_000L);

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        plugin = MockBukkit.load(NexusQuests.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        plugin.quests().setClock(now::get);
        Files.writeString(plugin.questsFile().file().toPath(), QUESTS);
        plugin.settingsFile().set("daily.count", 0);
        plugin.settingsFile().set("weekly.count", 0);
        plugin.settingsFile().save();
        plugin.reload();
        CitizensAPI.REGISTRY.npcs.clear();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        for (int i = 0; i < 3; i++) {
            org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
            server.getScheduler().performTicks(2);
        }
    }

    private PlayerMock join(String name) throws Exception {
        PlayerMock p = server.addPlayer(name);
        p.setGameMode(GameMode.SURVIVAL);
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

    private String run(PlayerMock p, String command) throws Exception {
        p.performCommand(command);
        settle();
        return drain(p);
    }

    private PlayerQuests data(PlayerMock p) {
        return plugin.quests().data(p.getUniqueId());
    }

    private Quest quest(String id) {
        return plugin.catalog().get(id);
    }

    private QuestProgress row(PlayerMock p, String id) {
        Quest q = quest(id);
        return data(p).get(id, plugin.quests().periodOf(q.category(), data(p)));
    }

    private void kill(PlayerMock p) {
        LivingEntity z = (LivingEntity) world.spawnEntity(new Location(world, 0, 64, 0), EntityType.ZOMBIE);
        z.setKiller(p);
        server.getPluginManager().callEvent(new EntityDeathEvent(z, DamageSource.builder(DamageType.GENERIC).build(), new ArrayList<>()));
    }

    private Villager npc(String name, Integer citizensId) {
        Villager v = (Villager) world.spawnEntity(new Location(world, 5, 64, 5), EntityType.VILLAGER);
        v.customName(Component.text(name));
        v.setMetadata("NPC", new FixedMetadataValue(plugin, true));
        if (citizensId != null) {
            CitizensAPI.REGISTRY.npcs.put(v.getUniqueId(), new CitizensAPI.Npc(citizensId));
        }
        return v;
    }

    private void rightClick(PlayerMock p, Villager v) {
        server.getPluginManager().callEvent(new PlayerInteractEntityEvent(p, v, EquipmentSlot.HAND));
        server.getScheduler().performTicks(1);
    }

    private int slot(PlayerMock p, String text) {
        var inv = p.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack it = inv.getItem(i);
            if (it != null && it.getItemMeta() != null && it.getItemMeta().displayName() != null
                    && TextFormatter.plain(it.getItemMeta().displayName()).contains(text)) {
                return i;
            }
        }
        throw new AssertionError("no item named " + text);
    }

    private void click(PlayerMock p, String text) {
        p.simulateInventoryClick(p.getOpenInventory(), org.bukkit.event.inventory.ClickType.LEFT, slot(p, text));
        server.getScheduler().performTicks(1);
    }

    private String lore(PlayerMock p, String text) {
        ItemStack it = p.getOpenInventory().getTopInventory().getItem(slot(p, text));
        StringBuilder sb = new StringBuilder();
        if (it.getItemMeta().lore() != null) {
            it.getItemMeta().lore().forEach(c -> sb.append(TextFormatter.plain(c)).append('\n'));
        }
        return sb.toString();
    }

    private void citizens() {
        MockBukkit.createMockPlugin("Citizens");
        core.integrations().detect();
    }

    @Test
    void loadsTypesKeysAndSkipsDisabledQuests() {
        assertEquals(6, plugin.catalog().all().size(), "'off' has enabled: false");
        Quest intro = quest("intro");
        assertEquals(QuestCategory.STORY, intro.category());
        assertEquals("combat", intro.group());
        assertTrue(intro.needsAccept(), "NPC quests are accepted");
        assertTrue(intro.turnInAtNpc());
        assertTrue(quest("second").requires().contains("intro"), "'next' makes the next quest require this one");
        assertEquals(QuestCategory.REPEATABLE, quest("bread").category());
        assertEquals(60, quest("bread").cooldownSeconds());
        assertEquals(2, quest("bread").maxCompletions());
        assertEquals(2, quest("veteran").minLevel());
        assertFalse(quest("trip").needsAccept());
    }

    @Test
    void storyChainWithCitizensNpcAcceptTurnInAndNext() throws Exception {
        citizens();
        PlayerMock p = join("Alice");
        Quest intro = quest("intro");
        assertTrue(plugin.quests().active(p, QuestCategory.STORY).isEmpty(), "not accepted yet");
        assertEquals(java.util.List.of(intro), plugin.quests().available(p, QuestCategory.STORY));
        assertEquals(QuestResult.AT_NPC, plugin.quests().accept(p, intro, false, false), "must be accepted at the NPC");
        assertTrue(run(p, "quests accept intro").contains("quest giver"));
        kill(p);
        assertNull(row(p, "intro"), "kills before accepting don't count");

        Villager guide = npc("Guide", 7);
        assertEquals("7", core.integrations().npcId(guide));
        rightClick(p, guide);
        NpcMenu menu = assertInstanceOf(NpcMenu.class, p.getOpenInventory().getTopInventory().getHolder());
        assertNotNull(menu);
        assertTrue(lore(p, "Intro").contains("accept"), "available footer");
        click(p, "Intro");
        assertNotNull(row(p, "intro"), "accepted from the NPC menu");
        assertTrue(drain(p).contains("Intro"));
        assertTrue(lore(p, "Intro").contains("give up"), "in progress, can be abandoned");
        assertEquals(QuestResult.ALREADY_ACTIVE, plugin.quests().accept(p, intro, true, false));
        kill(p);
        kill(p);
        assertTrue(row(p, "intro").isCompleted());
        assertTrue(drain(p).contains("quest giver"), "completed message says to return to the NPC");
        assertEquals(QuestResult.AT_NPC, plugin.quests().claim(p, intro, false), "turned in at the NPC only");
        assertEquals(1, data(p).completions("intro"));
        assertEquals(100, data(p).xp());
        assertEquals(2, plugin.quests().level(data(p)), "100 XP = level 2 with '100 * level'");
        double before = economy.getBalance(p);

        rightClick(p, guide);
        assertTrue(row(p, "intro").isClaimed(), "auto turn-in at the NPC");
        assertEquals(before + 100, economy.getBalance(p), 0.001);
        assertNotNull(row(p, "second"), "next quest in the chain was accepted");
        assertTrue(drain(p).contains("Second"));
        // The second quest's objective is to talk to the NPC named Guide (by name, Citizens id 7).
        rightClick(p, guide);
        assertTrue(row(p, "second").isClaimed(), "talked to, completed and handed in at once");
        assertEquals(before + 150, economy.getBalance(p), 0.001);
        assertEquals(QuestResult.ALREADY_CLAIMED, plugin.quests().accept(p, quest("second"), true, false), "story quests are done once");
    }

    @Test
    void npcByNameWithoutCitizensAndAbandon() throws Exception {
        plugin.settingsFile().set("npcs.accept-anywhere", true);
        PlayerMock p = join("Alice");
        Quest intro = quest("intro");
        assertEquals(QuestResult.ACCEPTED, plugin.quests().accept(p, intro, false, false), "accept-anywhere");
        kill(p);
        assertEquals(1, row(p, "intro").count(0));
        assertTrue(run(p, "quests abandon intro").contains("Intro"));
        assertNull(row(p, "intro"), "progress removed");
        settle();
        // The row is gone from the database as well.
        p.disconnect();
        settle();
        var f = plugin.quests().load(p.getUniqueId());
        settle();
        f.get(5, TimeUnit.SECONDS);
        assertNull(plugin.quests().data(p.getUniqueId()).get("intro", QuestService.PERMANENT));
    }

    @Test
    void repeatableCollectTakesItemsAndHonoursCooldownAndLimit() throws Exception {
        PlayerMock p = join("Alice");
        Quest bread = quest("bread");
        assertTrue(plugin.quests().active(p, QuestCategory.REPEATABLE).contains(bread));
        p.getInventory().addItem(ItemStack.of(Material.BREAD, 3));
        plugin.quests().updateCollect(p);
        assertEquals(3, plugin.quests().progress(data(p), bread).count(0));
        p.getInventory().addItem(ItemStack.of(Material.BREAD, 3));
        plugin.quests().updateCollect(p);
        assertTrue(plugin.quests().progress(data(p), bread).isCompleted());
        // Dropping the bread before claiming: the reward needs the items.
        p.getInventory().clear();
        assertEquals(QuestResult.NOT_COMPLETED, plugin.quests().claim(p, bread, false));
        p.getInventory().addItem(ItemStack.of(Material.BREAD, 6));
        assertEquals(QuestResult.CLAIMED, plugin.quests().claim(p, bread, false));
        assertEquals(2, p.getInventory().all(Material.BREAD).values().stream().mapToInt(ItemStack::getAmount).sum(), "4 taken");
        assertEquals(10, economy.getBalance(p), 0.001);
        assertEquals(1, data(p).completions("bread"));

        now.addAndGet(30_000);
        plugin.quests().active(p, QuestCategory.REPEATABLE);
        assertTrue(plugin.quests().progress(data(p), bread).isClaimed(), "still on cooldown");
        assertTrue(plugin.quests().cooldownLeft(data(p), bread) > 0);
        now.addAndGet(31_000);
        plugin.quests().active(p, QuestCategory.REPEATABLE);
        assertFalse(plugin.quests().progress(data(p), bread).isCompleted(), "restarted after the cooldown");
        p.getInventory().addItem(ItemStack.of(Material.BREAD, 2));
        plugin.quests().updateCollect(p);
        assertEquals(QuestResult.CLAIMED, plugin.quests().claim(p, bread, false));
        assertEquals(2, data(p).completions("bread"));
        now.addAndGet(120_000);
        assertFalse(plugin.quests().active(p, QuestCategory.REPEATABLE).contains(bread), "max-completions reached");
    }

    @Test
    void visitObjectiveAndCompleteObjective() throws Exception {
        PlayerMock p = join("Alice");
        Location from = new Location(world, 0, 64, 0);
        server.getPluginManager().callEvent(new PlayerMoveEvent(p, from, new Location(world, 50, 64, 50)));
        assertFalse(plugin.quests().progress(data(p), quest("trip")).isCompleted());
        p.teleport(new Location(world, 102, 64, 99));
        server.getPluginManager().callEvent(new PlayerMoveEvent(p, from, p.getLocation()));
        assertTrue(plugin.quests().progress(data(p), quest("trip")).isCompleted(), "within 5 blocks of 100 64 100");
        assertEquals(1, plugin.quests().progress(data(p), quest("counter")).count(0), "COMPLETE counts any quest");
        plugin.quests().forceComplete(p, quest("veteran"));
        assertTrue(plugin.quests().progress(data(p), quest("counter")).isCompleted());
    }

    @Test
    void teleportingIntoAVisitAreaCounts() throws Exception {
        PlayerMock p = join("Alice");
        Location from = new Location(world, 0, 64, 0);
        Location to = new Location(world, 100, 64, 101);
        p.teleport(to);
        server.getPluginManager().callEvent(new org.bukkit.event.player.PlayerTeleportEvent(p, from, to));
        server.getScheduler().performTicks(1);
        assertTrue(plugin.quests().progress(data(p), quest("trip")).isCompleted(), "a teleport is not a move event");
    }

    @Test
    void questLevelsUnlockQuestsAndPersist() throws Exception {
        PlayerMock p = join("Alice");
        Quest veteran = quest("veteran");
        assertFalse(plugin.quests().active(p, QuestCategory.PERMANENT).contains(veteran));
        assertTrue(plugin.quests().locked(p, QuestCategory.PERMANENT).contains(veteran));
        kill(p);
        assertNull(data(p).get("veteran", QuestService.PERMANENT), "locked quests don't track");
        server.dispatchCommand(server.getConsoleSender(), "quests xp Alice 150");
        String msgs = drain(p);
        assertTrue(msgs.contains("level 2") || msgs.contains("Level 2"), msgs);
        assertTrue(msgs.contains("Veteran"), "unlock notice");
        assertEquals(2, plugin.quests().level(data(p)));
        assertEquals(50, plugin.quests().xpInLevel(data(p)));
        assertTrue(plugin.quests().active(p, QuestCategory.PERMANENT).contains(veteran));
        assertEquals("2", core.placeholders().resolve(p, "quests_level"));
        plugin.quests().forceComplete(p, quest("trip"));
        plugin.quests().forceComplete(p, quest("veteran"));
        assertEquals("3", core.placeholders().resolve(p, "quests_completions"), "trip, veteran and counter (2 quests done)");
        p.disconnect();
        settle();
        var f = plugin.quests().load(p.getUniqueId());
        settle();
        PlayerQuests again = f.get(5, TimeUnit.SECONDS);
        assertEquals(150, again.xp(), "quest XP is saved");
        String top = run(server.addPlayer("Bob"), "quests top");
        assertTrue(top.contains("Alice") && top.contains("3"), top);
        assertEquals(2, again.completions("trip") + again.completions("veteran"), "completion counts are saved");
    }

    @Test
    void bossBarProgressWhenEnabled() throws Exception {
        plugin.settingsFile().set("notify.bossbar.enabled", true);
        plugin.settingsFile().set("notify.bossbar.seconds", 2);
        plugin.settingsFile().set("npcs.accept-anywhere", true);
        PlayerMock p = join("Alice");
        plugin.quests().accept(p, quest("intro"), false, false);
        kill(p);
        assertEquals(1, p.getBossBars().size(), "progress shown on a boss bar");
        var bar = p.getBossBars().iterator().next();
        assertEquals(0.5f, bar.progress(), 0.001f, "1 of 2 zombies");
        assertTrue(TextFormatter.plain(bar.name()).contains("Intro") || !TextFormatter.plain(bar.name()).isEmpty());
        server.getScheduler().performTicks(41);
        assertTrue(p.getBossBars().isEmpty(), "hidden after notify.bossbar.seconds");
    }

    @Test
    void editorCreatesAndChangesQuests() throws Exception {
        QuestEditor ed = plugin.editor();
        assertTrue(ed.create("gather", QuestCategory.REPEATABLE));
        assertFalse(ed.create("gather", QuestCategory.REPEATABLE), "id taken");
        assertFalse(ed.create("Bad Id!", QuestCategory.STORY));
        assertTrue(ed.addObjective("gather", "MINE 20 IRON_ORE DEEPSLATE_IRON_ORE"));
        assertFalse(ed.addObjective("gather", "FLY 3"), "unknown type");
        assertFalse(ed.addObjective("gather", "MINE -1 STONE"));
        assertTrue(ed.addVisit("gather", "world", 1, 64, 1, 4));
        assertTrue(ed.setNumber("gather", "cooldown", 120));
        assertTrue(ed.setNumber("gather", "quest-xp", 30));
        assertTrue(ed.setNumber("gather", "rewards.money", 75));
        assertFalse(ed.setNumber("gather", "nonsense", 1));
        assertTrue(ed.setNext("intro", "gather"));
        assertFalse(ed.setNext("gather", "missing"));
        assertTrue(ed.setNpc("gather", "Guide"));
        assertTrue(ed.setObjectiveAmount("gather", 1, 25));
        Quest g = quest("gather");
        assertNotNull(g, "rebuilt at once");
        assertEquals(3, g.objectives().size(), "the starter objective, MINE and VISIT");
        assertEquals(ObjectiveType.MINE, g.objectives().get(1).type());
        assertEquals(25, g.objectives().get(1).amount());
        assertEquals(ObjectiveType.VISIT, g.objectives().get(2).type());
        assertEquals(120, g.cooldownSeconds());
        assertEquals(30, g.questXp());
        assertTrue(g.hasNpc());
        assertEquals("gather", quest("intro").next());
        assertTrue(ed.removeObjective("gather", 0));
        assertEquals(2, quest("gather").objectives().size());
        assertTrue(ed.setType("gather", QuestCategory.STORY));
        assertEquals(QuestCategory.STORY, quest("gather").category());
        assertTrue(ed.setEnabled("gather", false));
        assertNull(quest("gather"));
        assertTrue(ed.delete("gather"));
        // Written to quests.yml, other quests are kept.
        String file = Files.readString(plugin.questsFile().file().toPath());
        assertFalse(file.contains("gather:"));
        assertTrue(file.contains("bread:"));
        PlayerMock admin = join("Admin");
        admin.setOp(true);
        admin.performCommand("quests editor");
        assertInstanceOf(dev.nexus.quests.menu.QuestEditorMenu.class, admin.getOpenInventory().getTopInventory().getHolder());
        click(admin, "Bread");
        assertInstanceOf(dev.nexus.quests.menu.QuestEditMenu.class, admin.getOpenInventory().getTopInventory().getHolder());
        assertTrue(TextFormatter.plain(admin.getOpenInventory().getTopInventory().getItem(slot(admin, "Cooldown")).getItemMeta().displayName()).contains("60"));
        click(admin, "Type");
        assertEquals(QuestCategory.PERMANENT, quest("bread").category(), "type cycles to the next one");
        click(admin, "State");
        assertNull(quest("bread"), "switched off");
        click(admin, "State");
        assertNotNull(quest("bread"));
        PlayerMock pleb = join("Pleb");
        assertTrue(run(pleb, "quests editor").contains("permission"));
    }

    @Test
    void migrationV2BackfillsCompletionsFromOldRows() throws Exception {
        DatabaseService db = core.database();
        String progress = db.table("quest_progress");
        String stats = db.table("quest_stats");
        String players = db.table("quest_players");
        String uuid = UUID.randomUUID().toString();
        // Simulate a database from before this update: only v1, with completed rows.
        db.run(c -> {
            try (var st = c.createStatement()) {
                st.execute("DROP TABLE " + stats);
                st.execute("DROP TABLE " + players);
                st.execute("UPDATE " + db.table("schema_versions") + " SET version = 1 WHERE namespace = 'quests'");
                st.execute("INSERT INTO " + progress + " VALUES ('" + uuid + "', 'intro', 'P', '2', 1, 1)");
                st.execute("INSERT INTO " + progress + " VALUES ('" + uuid + "', 'bread', 'D2026-01-01', '4', 1, 1)");
                st.execute("INSERT INTO " + progress + " VALUES ('" + uuid + "', 'bread', 'D2026-01-02', '4', 1, 0)");
                st.execute("INSERT INTO " + progress + " VALUES ('" + uuid + "', 'trip', 'P', '0', 0, 0)");
            }
        });
        QuestRepository repo = new QuestRepository(db);
        QuestRepository.Loaded loaded = repo.loadAll(UUID.fromString(uuid), java.util.List.of("P")).get(5, TimeUnit.SECONDS);
        assertEquals(2, loaded.rows().size(), "old rows are kept");
        java.util.Map<String, Integer> counts = new java.util.HashMap<>();
        loaded.stats().forEach(s -> counts.put(s.quest(), s.completions()));
        assertEquals(1, counts.get("intro"));
        assertEquals(2, counts.get("bread"));
        assertNull(counts.get("trip"), "not completed");
        assertEquals(0, loaded.xp());
        // Running the migrations again changes nothing.
        new QuestRepository(db);
        assertEquals(3, repo.loadAll(UUID.fromString(uuid), java.util.List.of("P")).get(5, TimeUnit.SECONDS)
                .stats().stream().mapToInt(QuestRepository.StatRow::completions).sum());
    }
}
