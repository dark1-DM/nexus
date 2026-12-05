package dev.nexus.skills;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.progress.NexusProgressEvent;
import dev.nexus.core.progress.ProgressType;
import dev.nexus.skills.event.SkillLevelUpEvent;
import dev.nexus.skills.event.SkillXpGainEvent;
import dev.nexus.skills.menu.SkillMenu;
import dev.nexus.skills.menu.SkillsMenu;
import dev.nexus.skills.menu.StatsMenu;
import dev.nexus.skills.menu.TopMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Item;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.permissions.PermissionAttachment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusSkillsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusSkills plugin;
    private TestEconomy economy;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        plugin = MockBukkit.load(NexusSkills.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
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

    private void progress(PlayerMock p, ProgressType type, String key, int amount, boolean placed) {
        server.getPluginManager().callEvent(new NexusProgressEvent(p, type, key, amount, p.getLocation(), placed, null));
    }

    private Skill skill(String id) {
        return plugin.catalog().get(id);
    }

    private PlayerSkills.Entry entry(PlayerMock p, String skill) {
        return plugin.skills().data(p.getUniqueId()).get(skill);
    }

    private static Inventory top(PlayerMock p) {
        return p.getOpenInventory().getTopInventory();
    }

    private static String name(ItemStack item) {
        return item == null || item.getItemMeta() == null || item.getItemMeta().displayName() == null
                ? "" : TextFormatter.plain(item.getItemMeta().displayName());
    }

    private static String lore(ItemStack item) {
        if (item == null || item.getItemMeta() == null || item.lore() == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        item.lore().forEach(l -> sb.append(TextFormatter.plain(l)).append(" / "));
        return sb.toString();
    }

    private ItemStack find(PlayerMock p, String text) {
        Inventory inv = top(p);
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                return inv.getItem(i);
            }
        }
        return null;
    }

    private void click(PlayerMock p, String text) {
        Inventory inv = top(p);
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, i);
                server.getScheduler().performTicks(1);
                return;
            }
        }
        throw new AssertionError("no item named " + text);
    }

    @Test
    void nineDefaultSkillsLoad() {
        assertEquals(List.of("mining", "farming", "combat", "fishing", "excavation", "foraging", "woodcutting", "archery", "defense"),
                plugin.catalog().ids());
        Skill mining = skill("mining");
        assertEquals(100, mining.maxLevel());
        assertEquals(100, mining.xpFor(1)); // 100 + 25 * 0
        assertEquals(Math.round(100 + 25 * Math.pow(4, 1.5)), mining.xpFor(5));
        assertNotNull(mining.bonus(BonusType.DOUBLE_DROPS));
    }

    @Test
    void xpComesFromProgressEventsAndPlacedBlocksPayNothing() throws Exception {
        PlayerMock p = join("Miner");
        progress(p, ProgressType.BLOCK_BREAK, "IRON_ORE", 1, false);
        progress(p, ProgressType.BLOCK_BREAK, "DEEPSLATE_DIAMOND_ORE", 1, false);
        progress(p, ProgressType.BLOCK_BREAK, "DIAMOND_ORE", 1, true); // placed by a player
        progress(p, ProgressType.BLOCK_BREAK, "OAK_LOG", 1, false);
        assertEquals(50, entry(p, "mining").total(), 1e-9);
        assertEquals(5, entry(p, "woodcutting").total(), 1e-9);
        assertEquals(2, entry(p, "mining").actions());
        // Creative players get nothing.
        p.setGameMode(org.bukkit.GameMode.CREATIVE);
        progress(p, ProgressType.BLOCK_BREAK, "IRON_ORE", 1, false);
        assertEquals(50, entry(p, "mining").total(), 1e-9);
    }

    @Test
    void perAmountSourcesAndDamageTakenForDefense() throws Exception {
        PlayerMock p = join("Tank");
        progress(p, ProgressType.DAMAGE_TAKEN, "ZOMBIE", 6, false);
        assertEquals(12, entry(p, "defense").total(), 1e-9);
        progress(p, ProgressType.PROJECTILE_HIT, "SKELETON", 1, false);
        assertEquals(6, entry(p, "archery").total(), 1e-9);
    }

    @Test
    void levelUpGivesRewardsFiresEventAndKeepsLeftoverXp() throws Exception {
        PlayerMock p = join("Climber");
        List<Integer> levels = new ArrayList<>();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void on(SkillLevelUpEvent e) {
                levels.add(e.getLevel());
            }
        }, plugin);
        Skill mining = skill("mining");
        // Level 1->5 needs xpFor(1..4); give exactly that plus 7.
        long need = mining.xpFor(1) + mining.xpFor(2) + mining.xpFor(3) + mining.xpFor(4);
        plugin.skills().addXp(p, mining, need + 7, "TEST", false);
        PlayerSkills.Entry e = entry(p, "mining");
        assertEquals(5, e.level());
        assertEquals(7, e.xp(), 1e-6);
        assertEquals(List.of(2, 3, 4, 5), levels);
        assertEquals(250, economy.getBalance(p), 1e-9); // every-5 reward
        String chat = drain(p);
        assertTrue(chat.contains("reached level 5"), chat);
    }

    @Test
    void xpGainEventCanChangeOrCancelXp() throws Exception {
        PlayerMock p = join("Elf");
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void on(SkillXpGainEvent e) {
                if (e.getSkill().equals("woodcutting")) {
                    e.setAmount(e.getAmount() * 2);
                } else if (e.getSkill().equals("mining")) {
                    e.setCancelled(true);
                }
            }
        }, plugin);
        progress(p, ProgressType.BLOCK_BREAK, "OAK_LOG", 1, false);
        progress(p, ProgressType.BLOCK_BREAK, "IRON_ORE", 1, false);
        assertEquals(10, entry(p, "woodcutting").total(), 1e-9);
        assertEquals(0, entry(p, "mining").total(), 1e-9);
    }

    @Test
    void boostPermissionAndGlobalMultiplier() throws Exception {
        PlayerMock p = join("Booster");
        PermissionAttachment a = p.addAttachment(plugin);
        a.setPermission("nexusskills.boost.50", true);
        progress(p, ProgressType.BLOCK_BREAK, "IRON_ORE", 1, false);
        assertEquals(15, entry(p, "mining").total(), 1e-9);
        plugin.settingsFile().set("xp.multiplier", 2.0);
        progress(p, ProgressType.BLOCK_BREAK, "IRON_ORE", 1, false);
        assertEquals(45, entry(p, "mining").total(), 1e-9);
    }

    @Test
    void levelsAreSavedAndLoadedAgain() throws Exception {
        PlayerMock p = join("Saver");
        plugin.skills().setLevel(p, skill("combat"), 12);
        plugin.skills().addXp(p, skill("combat"), 40, "TEST", false);
        p.disconnect();
        settle();
        assertFalse(plugin.skills().isLoaded(p.getUniqueId()));
        PlayerSkills loaded = plugin.skills().repository().load(p.getUniqueId()).get(5, TimeUnit.SECONDS);
        assertEquals(12, loaded.level("combat"));
        assertEquals(40, loaded.get("combat").xp(), 1e-9);
        p.reconnect();
        settle();
        assertEquals(12, plugin.skills().level(p.getUniqueId(), skill("combat")));
    }

    @Test
    void doubleDropsDuplicateTheBlocksDrops() throws Exception {
        PlayerMock p = join("Lucky");
        plugin.skills().setLevel(p, skill("mining"), 40); // 20 % chance
        plugin.skills().setRandom(() -> 5.0);              // roll 5 < 20 -> doubled
        Block block = p.getWorld().getBlockAt(10, 64, 10);
        block.setType(Material.IRON_ORE);
        server.getPluginManager().callEvent(new NexusProgressEvent(p, ProgressType.BLOCK_BREAK, "IRON_ORE", 1,
                block.getLocation(), false, null));
        Item drop = p.getWorld().dropItem(block.getLocation(), new ItemStack(Material.RAW_IRON, 1));
        List<Item> items = new ArrayList<>(List.of(drop));
        server.getPluginManager().callEvent(new BlockDropItemEvent(block, block.getState(), p, items));
        assertEquals(2, drop.getItemStack().getAmount());
        // A miss (roll 50 >= 20) leaves drops alone.
        plugin.skills().setRandom(() -> 50.0);
        server.getPluginManager().callEvent(new NexusProgressEvent(p, ProgressType.BLOCK_BREAK, "IRON_ORE", 1,
                block.getLocation(), false, null));
        Item second = p.getWorld().dropItem(block.getLocation(), new ItemStack(Material.RAW_IRON, 1));
        server.getPluginManager().callEvent(new BlockDropItemEvent(block, block.getState(), p, new ArrayList<>(List.of(second))));
        assertEquals(1, second.getItemStack().getAmount());
    }

    @Test
    void combatBonusesChangeDamageAndDefenseAddsHealth() throws Exception {
        PlayerMock p = join("Fighter");
        plugin.skills().setLevel(p, skill("combat"), 20); // +10 % melee
        Zombie zombie = (Zombie) p.getWorld().spawnEntity(p.getLocation(), EntityType.ZOMBIE);
        EntityDamageByEntityEvent hit = new EntityDamageByEntityEvent(p, zombie, EntityDamageEvent.DamageCause.ENTITY_ATTACK,
                DamageSource.builder(DamageType.PLAYER_ATTACK).withCausingEntity(p).withDirectEntity(p).build(), 10);
        server.getPluginManager().callEvent(hit);
        assertEquals(11, hit.getDamage(), 1e-9);
        plugin.skills().setLevel(p, skill("defense"), 40); // -10 % damage, +8 health (4 steps of 10 levels)
        EntityDamageByEntityEvent taken = new EntityDamageByEntityEvent(zombie, p, EntityDamageEvent.DamageCause.ENTITY_ATTACK,
                DamageSource.builder(DamageType.MOB_ATTACK).withCausingEntity(zombie).withDirectEntity(zombie).build(), 10);
        server.getPluginManager().callEvent(taken);
        assertEquals(9, taken.getDamage(), 1e-9);
        assertEquals(28, p.getAttribute(Attribute.MAX_HEALTH).getValue(), 1e-9);
        plugin.skills().reset(p.getUniqueId(), skill("defense"));
        settle();
        assertEquals(20, p.getAttribute(Attribute.MAX_HEALTH).getValue(), 1e-9);
    }

    @Test
    void xpBeforeLoadingIsKept() throws Exception {
        PlayerMock p = server.addPlayer("Early"); // not settled: data still loading
        plugin.skills().addXp(p, skill("mining"), 30, "TEST", false);
        settle();
        assertEquals(30, entry(p, "mining").total(), 1e-9);
    }

    @Test
    void menusShowSkillsLevelsLeaderboardAndStats() throws Exception {
        PlayerMock p = join("Viewer");
        plugin.skills().setLevel(p, skill("mining"), 7);
        PlayerMock other = join("Other");
        plugin.skills().setLevel(other, skill("mining"), 9);
        plugin.skills().saveAll().get(5, TimeUnit.SECONDS);
        plugin.skills().refreshBoards().get(5, TimeUnit.SECONDS);

        p.performCommand("skills");
        assertInstanceOf(SkillsMenu.class, top(p).getHolder());
        ItemStack mining = find(p, "Mining");
        assertNotNull(mining);
        assertTrue(name(mining).contains("Level 7/100"), name(mining));
        assertTrue(lore(mining).contains("Rank: #2"), lore(mining));
        click(p, "Mining");
        assertInstanceOf(SkillMenu.class, top(p).getHolder());
        assertNotNull(find(p, "Level 7 ✔"));
        ItemStack next = find(p, "Level 8 (next)");
        assertNotNull(next);
        assertNotNull(find(p, "Level 10")); // shows its reward
        assertTrue(lore(find(p, "Level 10")).contains("3 diamonds"), lore(find(p, "Level 10")));
        click(p, "Leaderboard");
        assertInstanceOf(TopMenu.class, top(p).getHolder());
        assertNotNull(find(p, "#1 Other"));
        assertNotNull(find(p, "#2 Viewer (you)"));
        click(p, "Back");
        assertInstanceOf(SkillMenu.class, top(p).getHolder());

        p.performCommand("skills stats");
        assertInstanceOf(StatsMenu.class, top(p).getHolder());
        assertTrue(((StatsMenu) top(p).getHolder()).loaded());
    }

    @Test
    void adminCommandsAndPlaceholders() throws Exception {
        PlayerMock admin = join("Admin");
        admin.setOp(true);
        PlayerMock p = join("Target");
        String out = run(admin, "skills xp give Target fishing 500");
        assertTrue(out.contains("Gave 500"), out);
        assertTrue(plugin.skills().level(p.getUniqueId(), skill("fishing")) > 1);
        out = run(admin, "skills setlevel Target fishing 30");
        assertTrue(out.contains("level to 30"), out);
        assertEquals("30", core.placeholders().resolve(p, "skills_fishing_level"));
        assertEquals("0", core.placeholders().resolve(p, "skills_fishing_xp"));
        int power = 30 + 8; // fishing 30, the other 8 skills level 1
        assertEquals(String.valueOf(power), core.placeholders().resolve(p, "skills_power_level"));
        out = run(admin, "skills setlevel Target fishing 500");
        assertTrue(out.contains("between 1 and 100"), out);
        out = run(admin, "skills reset Target fishing");
        assertTrue(out.contains("Reset Fishing"), out);
        assertEquals("1", core.placeholders().resolve(p, "skills_fishing_level"));
        // Players can't use admin commands.
        out = run(p, "skills setlevel Target mining 50");
        assertEquals(1, plugin.skills().level(p.getUniqueId(), skill("mining")));
        // Unknown skill name after /skills
        out = run(p, "skills nosuchskill");
        assertTrue(out.contains("Unknown subcommand"), out);
        p.performCommand("skills mining");
        assertInstanceOf(SkillMenu.class, top(p).getHolder());
    }

    @Test
    void resetWorksForOfflinePlayers() throws Exception {
        PlayerMock p = join("Gone");
        plugin.skills().setLevel(p, skill("farming"), 15);
        p.disconnect();
        settle();
        server.dispatchCommand(server.getConsoleSender(), "skills reset Gone");
        settle();
        PlayerSkills loaded = plugin.skills().repository().load(p.getUniqueId()).get(5, TimeUnit.SECONDS);
        assertTrue(loaded.entries().isEmpty());
    }

    @Test
    void reloadKeepsLevelsAndInvalidFormulaFallsBack() throws Exception {
        PlayerMock p = join("Reloader");
        plugin.skills().setLevel(p, skill("mining"), 5);
        plugin.skillsFile().set("skills.mining.xp-formula", "level +");
        plugin.reload();
        assertEquals(5, plugin.skills().level(p.getUniqueId(), skill("mining")));
        assertEquals(100, skill("mining").xpFor(1)); // fell back to the default formula
    }

    @Test
    void mobKillsGiveCombatXpThroughTheDeathEvent() throws Exception {
        PlayerMock p = join("Farmer");
        Zombie zombie = (Zombie) p.getWorld().spawnEntity(p.getLocation(), EntityType.ZOMBIE);
        var death = new org.bukkit.event.entity.EntityDeathEvent(zombie,
                DamageSource.builder(DamageType.PLAYER_ATTACK).withCausingEntity(p).build(), new ArrayList<>());
        server.getPluginManager().callEvent(new NexusProgressEvent(p, ProgressType.MOB_KILL, "ZOMBIE", 1, p.getLocation(), false, death));
        assertEquals(10, entry(p, "combat").total(), 1e-9); // natural mob: full XP (spawner mobs: checked live)
    }

    @Test
    void auraSkillsModeOffAlsoWorksWhenYamlReadsItAsFalse() {
        // An unquoted "mode: off" is the boolean false in YAML, so getString gives "false".
        assertTrue(SkillService.auraSkillsOff("off"));
        assertTrue(SkillService.auraSkillsOff("false"));
        assertTrue(SkillService.auraSkillsOff("no"));
        assertTrue(SkillService.auraSkillsOff(" OFF "));
        assertFalse(SkillService.auraSkillsOff("auto"));
        assertFalse(SkillService.auraSkillsOff(null));
        org.bukkit.configuration.file.YamlConfiguration y = new org.bukkit.configuration.file.YamlConfiguration();
        try { y.loadFromString("auraskills:\n  mode: off\n"); } catch (Exception e) { throw new AssertionError(e); }
        assertTrue(SkillService.auraSkillsOff(y.getString("auraskills.mode", "auto")));
    }

    @Test
    void abilityTreeSpreadsMilestonesAndListsRewards() throws Exception {
        PlayerMock p = join("Treehugger");
        Skill mining = plugin.catalog().get("mining");
        List<Integer> levels = dev.nexus.skills.menu.SkillTreeMenu.milestones(mining, 7);
        assertEquals(7, levels.size());
        assertEquals(mining.maxLevel(), levels.get(6));
        for (int i = 1; i < levels.size(); i++) {
            assertTrue(levels.get(i) > levels.get(i - 1));
        }
        List<Integer> rewards = dev.nexus.skills.menu.SkillTreeMenu.rewardLevels(mining, 1, 7);
        assertFalse(rewards.isEmpty());
        assertEquals(5, rewards.get(0), "every-5 rewards come first");
        new dev.nexus.skills.menu.SkillTreeMenu(plugin, p, mining).open(p);
        assertInstanceOf(dev.nexus.skills.menu.SkillTreeMenu.class, top(p).getHolder());
    }
}
