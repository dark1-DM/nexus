package dev.nexus.jobs;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.progress.NexusProgressEvent;
import dev.nexus.core.progress.ProgressType;
import dev.nexus.jobs.event.JobLevelUpEvent;
import dev.nexus.jobs.event.JobPaymentEvent;
import dev.nexus.jobs.menu.EditorMenu;
import dev.nexus.jobs.menu.JobEditorMenu;
import dev.nexus.jobs.menu.JobMenu;
import dev.nexus.jobs.menu.JobsMenu;
import dev.nexus.jobs.menu.StatsMenu;
import dev.nexus.jobs.menu.TopMenu;
import dev.nexus.menus.ConfirmMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusJobsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusJobs plugin;
    private TestEconomy economy;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        plugin = MockBukkit.load(NexusJobs.class);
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

    /** Runs a command whose work happens on another thread and collects chat until {@code until} shows up. */
    private String runUntil(PlayerMock p, String command, String until) throws Exception {
        p.performCommand(command);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 100 && !out.toString().contains(until); i++) {
            Thread.sleep(50);
            settle();
            out.append(drain(p));
        }
        return out.toString();
    }

    private void progress(PlayerMock p, ProgressType type, String key, int amount, boolean placed) {
        server.getPluginManager().callEvent(new NexusProgressEvent(p, type, key, amount, p.getLocation(), placed, null));
    }

    private Job job(String id) {
        return plugin.catalog().get(id);
    }

    private PlayerJobs.Entry entry(PlayerMock p, String job) {
        return plugin.jobs().data(p.getUniqueId()).get(job);
    }

    private double balance(PlayerMock p) {
        plugin.jobs().flushPayments();
        return economy.getBalance(p);
    }

    private void hire(PlayerMock p, String job) {
        assertEquals(JobService.ChangeResult.OK, plugin.jobs().join(p, job(job), true));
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

    private void click(PlayerMock p, String text, ClickType type) {
        Inventory inv = top(p);
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                p.simulateInventoryClick(p.getOpenInventory(), type, i);
                server.getScheduler().performTicks(1);
                return;
            }
        }
        throw new AssertionError("no item named " + text);
    }

    @Test
    void eightExampleJobsLoad() {
        assertEquals(List.of("miner", "farmer", "hunter", "fisherman", "builder", "woodcutter", "explorer", "blacksmith"),
                plugin.catalog().ids());
        Job miner = job("miner");
        assertEquals(50, miner.maxLevel());
        assertEquals(100, miner.xpFor(1));
        assertEquals(1.0, miner.incomeMultiplier(1), 1e-9);
        assertEquals(1.1, miner.incomeMultiplier(11), 1e-9);
        assertEquals(2, miner.perks().size());
        assertEquals(PotionEffectType.HASTE, miner.perks().get(0).effect());
        assertNull(job("explorer").salary()); // "none"
        assertEquals(5 + 3, job("miner").salaryAt(3), 1e-9); // config default "5 + 1 * level"
    }

    @Test
    void joiningRespectsMaxJobsPermissionsAndCooldowns() throws Exception {
        PlayerMock p = join("Worker");
        assertTrue(run(p, "jobs join miner").contains("You joined Miner"));
        assertTrue(run(p, "jobs join miner").contains("already"));
        assertTrue(run(p, "jobs join farmer").contains("You joined Farmer"));
        assertTrue(run(p, "jobs join hunter").contains("at most 2"));
        // Leaving right after joining waits for the leave cooldown (600 s by default).
        assertTrue(run(p, "jobs leave miner").contains("You can leave Miner"));
        // With more slots (permission) and no cooldown (bypass) it works.
        p.addAttachment(plugin, "nexusjobs.max.3", true);
        assertTrue(run(p, "jobs join hunter").contains("You joined Hunter"));
        p.addAttachment(plugin, "nexusjobs.bypass.cooldown", true);
        assertTrue(run(p, "jobs leave miner").contains("You left Miner"));
        assertFalse(plugin.jobs().isIn(p.getUniqueId(), job("miner")));
        assertEquals(2, plugin.jobs().data(p.getUniqueId()).activeCount());
        // A job with a permission can't be joined without it.
        plugin.editor().setPermission("hunter", "jobs.hunter");
        PlayerMock q = join("NoPerm");
        assertTrue(run(q, "jobs join hunter").contains("can't join"));
        // After leaving a job you wait before joining another (join cooldown).
        PlayerMock r = join("Hopper");
        hire(r, "miner");
        r.addAttachment(plugin, "nexusjobs.bypass.cooldown", true);
        run(r, "jobs leave miner");
        r.addAttachment(plugin, "nexusjobs.bypass.cooldown", false);
        assertTrue(run(r, "jobs join farmer").contains("join another job in"));
    }

    @Test
    void actionsPayMoneyAndXpOnlyForMembersAndNotForPlacedBlocks() throws Exception {
        PlayerMock p = join("Digger");
        progress(p, ProgressType.BLOCK_BREAK, "IRON_ORE", 1, false);
        assertEquals(0, balance(p), 1e-9); // not a miner yet
        hire(p, "miner");
        progress(p, ProgressType.BLOCK_BREAK, "IRON_ORE", 1, false);
        progress(p, ProgressType.BLOCK_BREAK, "DEEPSLATE_DIAMOND_ORE", 1, false);
        progress(p, ProgressType.BLOCK_BREAK, "DIAMOND_ORE", 1, true); // placed by a player
        progress(p, ProgressType.BLOCK_BREAK, "OAK_LOG", 1, false); // not a miner action
        assertEquals(3.6, balance(p), 1e-9); // iron ore 0.6 + diamond ore 3
        assertEquals(32, entry(p, "miner").total, 1e-9);
        assertEquals(3.6, entry(p, "miner").earned, 1e-9);
        assertEquals(2, entry(p, "miner").actions);
        // Creative players are not paid.
        p.setGameMode(org.bukkit.GameMode.CREATIVE);
        progress(p, ProgressType.BLOCK_BREAK, "IRON_ORE", 1, false);
        assertEquals(3.6, balance(p), 1e-9);
    }

    @Test
    void incomeBonusLevelUpRewardsAndEvent() throws Exception {
        PlayerMock p = join("Climber");
        hire(p, "miner");
        List<Integer> levels = new ArrayList<>();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void on(JobLevelUpEvent e) {
                levels.add(e.getLevel());
            }
        }, plugin);
        Job miner = job("miner");
        double needed = 0;
        for (int lv = 1; lv < 10; lv++) {
            needed += miner.xpFor(lv);
        }
        assertTrue(plugin.jobs().giveXp(p, miner, needed + 3));
        assertEquals(10, entry(p, "miner").level);
        assertEquals(3, entry(p, "miner").xp, 1e-6);
        assertEquals(List.of(2, 3, 4, 5, 6, 7, 8, 9, 10), levels);
        assertEquals(500, balance(p), 1e-9); // every-10 reward
        // Level 10 = +9 % money.
        progress(p, ProgressType.BLOCK_BREAK, "IRON_ORE", 1, false);
        assertEquals(500.65, balance(p), 1e-9); // 0.6 + 9 % = 0.654, paid in cents
        // Haste perk from level 15.
        assertNull(p.getPotionEffect(PotionEffectType.HASTE));
        plugin.jobs().setLevel(p, miner, 15);
        assertNotNull(p.getPotionEffect(PotionEffectType.HASTE));
        p.addAttachment(plugin, "nexusjobs.bypass.cooldown", true);
        run(p, "jobs leave miner");
        assertNull(p.getPotionEffect(PotionEffectType.HASTE));
    }

    @Test
    void dailyMoneyLimitCapsPaymentsAndTellsThePlayerOnce() throws Exception {
        plugin.settingsFile().set("limits.money", "10");
        plugin.jobs().configure();
        PlayerMock p = join("Grinder");
        hire(p, "miner");
        for (int i = 0; i < 5; i++) {
            progress(p, ProgressType.BLOCK_BREAK, "DIAMOND_ORE", 1, false);
        }
        assertEquals(10, balance(p), 1e-9);
        String out = drain(p);
        assertEquals(1, out.split("job money limit", -1).length - 1, out);
        // XP still counts.
        assertEquals(125, entry(p, "miner").total, 1e-9);
        // Saved with the day so a restart keeps it.
        plugin.jobs().save(p.getUniqueId()).get(5, TimeUnit.SECONDS);
        PlayerJobs reloaded = plugin.jobs().repository().load(p.getUniqueId(), plugin.jobs().today()).get(5, TimeUnit.SECONDS);
        assertEquals(10, reloaded.moneyToday, 1e-9);
        PlayerJobs tomorrow = plugin.jobs().repository().load(p.getUniqueId(), plugin.jobs().today() + 1).get(5, TimeUnit.SECONDS);
        assertEquals(0, tomorrow.moneyToday, 1e-9);
    }

    @Test
    void paymentEventCanChangeOrCancelPayments() throws Exception {
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void on(JobPaymentEvent e) {
                if (e.getJob().equals("hunter")) {
                    e.setCancelled(true);
                } else {
                    e.setMoney(e.getMoney() * 2);
                }
            }
        }, plugin);
        PlayerMock p = join("Evented");
        hire(p, "miner");
        hire(p, "hunter");
        progress(p, ProgressType.BLOCK_BREAK, "IRON_ORE", 1, false);
        progress(p, ProgressType.MOB_KILL, "ZOMBIE", 1, false);
        assertEquals(1.2, balance(p), 1e-9); // iron ore 0.6, doubled by the listener
        assertEquals(0, entry(p, "hunter").total, 1e-9);
    }

    @Test
    void salaryOnlyForActivePlayers() throws Exception {
        plugin.settingsFile().set("salary.delivery", "instant");
        PlayerMock idle = join("Idle");
        PlayerMock busy = join("Busy");
        hire(idle, "miner");
        hire(busy, "miner");
        progress(busy, ProgressType.BLOCK_BREAK, "STONE", 1, false);
        double before = balance(busy);
        plugin.jobs().paySalaries();
        assertEquals(before + 6, balance(busy), 1e-9); // 5 + 1 * level 1
        assertEquals(0, balance(idle), 1e-9);
        assertTrue(drain(busy).contains("salary"));
    }

    @Test
    void salaryWaitsForTheClaimAndStopsAtTheStoredLimit() throws Exception {
        PlayerMock p = join("Saver");
        hire(p, "miner");
        progress(p, ProgressType.BLOCK_BREAK, "STONE", 1, false);
        double before = balance(p);
        plugin.settingsFile().set("salary.stored-max-intervals", 2);
        plugin.jobs().paySalaries();
        plugin.jobs().paySalaries();
        plugin.jobs().paySalaries(); // over the limit: nothing more is added
        assertEquals(before, balance(p), 1e-9, "nothing is paid until the claim");
        assertEquals(12, plugin.jobs().storedSalary(p.getUniqueId()), 1e-9);
        assertEquals(12, plugin.jobs().claimSalary(p, true), 1e-9);
        assertEquals(before + 12, balance(p), 1e-9);
        assertEquals(0, plugin.jobs().storedSalary(p.getUniqueId()), 1e-9);
        assertEquals(0, plugin.jobs().claimSalary(p, true), 1e-9, "a second claim pays nothing");
        plugin.jobs().paySalaries(); // storage is open again
        assertEquals(6, plugin.jobs().storedSalary(p.getUniqueId()), 1e-9);
    }

    @Test
    void placingAtTheSameSpotPaysOncePerCooldown() throws Exception {
        PlayerMock p = join("Mason");
        hire(p, "builder");
        Location spot = new Location(server.getWorld("world"), 10, 64, 10);
        server.getPluginManager().callEvent(new NexusProgressEvent(p, ProgressType.BLOCK_PLACE, "OAK_PLANKS", 1, spot, false, null));
        server.getPluginManager().callEvent(new NexusProgressEvent(p, ProgressType.BLOCK_PLACE, "OAK_PLANKS", 1, spot, false, null));
        server.getPluginManager().callEvent(new NexusProgressEvent(p, ProgressType.BLOCK_PLACE, "OAK_PLANKS", 1,
                spot.clone().add(1, 0, 0), false, null));
        assertEquals(2, entry(p, "builder").actions);
    }

    @Test
    void explorersArePaidOnceForChunksFewPlayersVisited() throws Exception {
        plugin.settingsFile().set("explore.paid-players-per-chunk", 1);
        PlayerMock a = join("Scout");
        PlayerMock b = join("Follower");
        hire(a, "explorer");
        hire(b, "explorer");
        Location from = new Location(server.getWorld("world"), 0, 64, 0);
        Location to = new Location(server.getWorld("world"), 40, 64, 0);
        a.teleport(from);
        b.teleport(from);
        server.getPluginManager().callEvent(new org.bukkit.event.player.PlayerMoveEvent(a, from, to));
        settle();
        server.getPluginManager().callEvent(new org.bukkit.event.player.PlayerMoveEvent(b, from, to));
        settle();
        server.getPluginManager().callEvent(new org.bukkit.event.player.PlayerMoveEvent(a, from, to)); // seen already
        settle();
        assertEquals(1, entry(a, "explorer").actions);
        assertEquals(0, entry(b, "explorer").actions);
        assertEquals(1, balance(a), 1e-9);
    }

    @Test
    void progressIsSavedAndLoadedAgain() throws Exception {
        PlayerMock p = join("Saver");
        hire(p, "fisherman");
        progress(p, ProgressType.FISH, "SALMON", 1, false);
        plugin.jobs().giveXp(p, job("fisherman"), 500);
        int level = entry(p, "fisherman").level;
        p.disconnect();
        settle();
        PlayerJobs back = plugin.jobs().repository().load(p.getUniqueId(), plugin.jobs().today()).get(5, TimeUnit.SECONDS);
        assertEquals(level, back.get("fisherman").level);
        assertTrue(back.isIn("fisherman"));
        assertEquals(2, back.get("fisherman").earned, 1e-9);
        assertEquals(2, economy.getBalance(p), 1e-9); // paid on quit
    }

    @Test
    void adminCommandsChangeLevelsHireFireAndResetOffline() throws Exception {
        PlayerMock admin = join("Admin");
        admin.setOp(true);
        PlayerMock t = join("Target");
        assertTrue(run(admin, "jobs hire Target hunter").contains("now works as Hunter"));
        assertTrue(run(admin, "jobs setlevel Target hunter 7").contains("to 7"));
        assertEquals(7, entry(t, "hunter").level);
        assertTrue(run(admin, "jobs xp give Target hunter 50").contains("Gave 50"));
        assertTrue(run(admin, "jobs xp take Target hunter 20").contains("Took 20"));
        assertEquals(30, entry(t, "hunter").xp, 1e-9);
        String info = run(admin, "jobs info Target");
        assertTrue(info.contains("Hunter 7/50"), info);
        assertTrue(run(admin, "jobs fire Target hunter").contains("no longer works as Hunter"));
        t.disconnect();
        settle();
        assertTrue(run(admin, "jobs reset Target").contains("Reset all jobs of Target"));
        assertTrue(plugin.jobs().repository().rows(t.getUniqueId()).get(5, TimeUnit.SECONDS).isEmpty());
        assertTrue(run(t, "jobs setlevel Admin miner 2").contains("permission"));
    }

    @Test
    void placeholdersShowJobsLevelsAndLimits() throws Exception {
        PlayerMock p = join("Holder");
        hire(p, "miner");
        plugin.jobs().setLevel(p, job("miner"), 4);
        var ph = core.placeholders();
        assertEquals("4", ph.resolve(p, "jobs_miner_level"));
        assertEquals("true", ph.resolve(p, "jobs_miner_joined"));
        assertEquals("false", ph.resolve(p, "jobs_farmer_joined"));
        assertEquals("1", ph.resolve(p, "jobs_count"));
        assertEquals("2", ph.resolve(p, "jobs_max"));
        assertTrue(ph.resolve(p, "jobs_list").contains("Miner"));
        assertEquals("-", ph.resolve(p, "jobs_top_miner_1_name"));
        plugin.jobs().save(p.getUniqueId()).get(5, TimeUnit.SECONDS);
        plugin.jobs().refreshBoards().get(5, TimeUnit.SECONDS);
        assertEquals("Holder", ph.resolve(p, "jobs_top_miner_1_name"));
        assertEquals("1", ph.resolve(p, "jobs_miner_rank"));
    }

    @Test
    void selectionMenuJoinsAfterConfirmationAndDetailMenuLeaves() throws Exception {
        PlayerMock p = join("Clicker");
        new JobsMenu(plugin, p).open(p);
        ItemStack miner = find(p, "Miner");
        assertNotNull(miner);
        assertTrue(lore(miner).contains("Click to join"), lore(miner));
        click(p, "Miner", ClickType.LEFT);
        assertInstanceOf(ConfirmMenu.class, top(p).getHolder());
        click(p, "Confirm", ClickType.LEFT);
        assertTrue(plugin.jobs().isIn(p.getUniqueId(), job("miner")));
        assertInstanceOf(JobsMenu.class, top(p).getHolder());
        assertTrue(lore(find(p, "Miner")).contains("You work here"));
        // Right-click: details with actions, perks and the leave button.
        click(p, "Miner", ClickType.RIGHT);
        assertInstanceOf(JobMenu.class, top(p).getHolder());
        String info = lore(find(p, "Miner Level"));
        assertTrue(info.contains("Haste I"), info);
        assertNotNull(find(p, "Break"));
        assertNotNull(find(p, "Level rewards"));
        p.addAttachment(plugin, "nexusjobs.bypass.cooldown", true);
        click(p, "Leave Miner", ClickType.LEFT);
        click(p, "Confirm", ClickType.LEFT);
        assertFalse(plugin.jobs().isIn(p.getUniqueId(), job("miner")));
    }

    @Test
    void statsAndLeaderboardMenus() throws Exception {
        PlayerMock p = join("Ranked");
        hire(p, "hunter");
        progress(p, ProgressType.MOB_KILL, "ZOMBIE", 1, false);
        plugin.jobs().saveAll().get(5, TimeUnit.SECONDS);
        plugin.jobs().flushPayments();
        plugin.jobs().refreshBoards().get(5, TimeUnit.SECONDS);
        new TopMenu(plugin, p, JobService.EARNED).open(p);
        assertNotNull(find(p, "Ranked"));
        click(p, "Money earned", ClickType.LEFT); // cycles to the first job
        assertEquals("miner", ((TopMenu) top(p).getHolder()).board());
        // Statistics of an offline player come from the database.
        PlayerMock viewer = join("Viewer");
        p.disconnect();
        settle();
        StatsMenu menu = new StatsMenu(plugin, viewer, p.getUniqueId(), "Ranked");
        menu.open(viewer);
        settle();
        assertTrue(menu.loaded());
        assertTrue(lore(find(viewer, "Hunter")).contains("Money earned"), lore(find(viewer, "Hunter")));
    }

    @Test
    void editorCreatesChangesAndDeletesJobs() throws Exception {
        JobEditor ed = plugin.editor();
        assertTrue(ed.create("guard"));
        assertFalse(ed.create("guard"));
        assertFalse(ed.create("Bad Id"));
        assertNotNull(job("guard"));
        assertFalse(ed.addAction("guard", "NOT_A_TYPE 1 1"));
        assertFalse(ed.addAction("guard", "MOB_KILL x 1"));
        assertTrue(ed.addAction("guard", "MOB_KILL 3 4 ZOMBIE HUSK"));
        assertEquals(1, job("guard").actions().size());
        assertTrue(ed.setActionValue("guard", 0, "money", 5));
        assertEquals(5, job("guard").actions().get(0).value("money"), 1e-9);
        assertTrue(ed.setActionTargets("guard", 0, "any"));
        assertTrue(job("guard").actions().get(0).keys().matchesAnything());
        assertTrue(ed.setSalary("guard", "2 * level"));
        assertFalse(ed.setSalary("guard", "level +"));
        assertEquals(6, job("guard").salaryAt(3), 1e-9);
        assertTrue(ed.setMaxLevel("guard", 20));
        assertTrue(ed.setIcon("guard", Material.SHIELD));
        assertEquals(20, job("guard").maxLevel());
        // Saved to jobs.yml.
        var yaml = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(plugin.jobsFile().file());
        assertEquals("SHIELD", yaml.getString("jobs.guard.icon"));
        assertTrue(ed.removeAction("guard", 0));
        assertTrue(job("guard").actions().isEmpty());
        assertTrue(ed.delete("guard"));
        assertNull(job("guard"));
        // Menus open for admins.
        PlayerMock admin = join("Editor");
        admin.setOp(true);
        run(admin, "jobs editor");
        assertInstanceOf(EditorMenu.class, top(admin).getHolder());
        click(admin, "Miner", ClickType.LEFT);
        assertInstanceOf(JobEditorMenu.class, top(admin).getHolder());
        assertNotNull(find(admin, "#1 Break"));
    }

    @Test
    void importsJobsRebornLevelsWithoutOverwritingNexusProgress() throws Exception {
        PlayerMock existing = join("Existing");
        hire(existing, "miner");
        plugin.jobs().setLevel(existing, job("miner"), 12);
        plugin.jobs().save(existing.getUniqueId()).get(5, TimeUnit.SECONDS);
        File folder = new File(plugin.getDataFolder().getParentFile(), "Jobs");
        folder.mkdirs();
        java.util.UUID other = java.util.UUID.randomUUID();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + new File(folder, "jobs.sqlite.db").getAbsolutePath());
             Statement s = c.createStatement()) {
            s.execute("CREATE TABLE users (id INTEGER PRIMARY KEY AUTOINCREMENT, player_uuid varchar(36), username text, seen bigint,"
                    + " donequests int, quests text, messageOptions int)");
            s.execute("CREATE TABLE jobs (id INTEGER PRIMARY KEY AUTOINCREMENT, userid int, job text, experience double, level int, jobid int)");
            s.execute("CREATE TABLE jobNames (id INTEGER PRIMARY KEY AUTOINCREMENT, name varchar(36))");
            s.execute("INSERT INTO jobNames (id, name) VALUES (1, 'Miner'), (2, 'Weaponsmith'), (3, 'Crafter')");
            s.execute("INSERT INTO users (id, player_uuid, username) VALUES (1, '" + existing.getUniqueId() + "', 'Existing'),"
                    + " (2, '" + other + "', 'Oldtimer')");
            s.execute("INSERT INTO jobs (userid, job, experience, level, jobid) VALUES (1, '', 10, 40, 1), (2, '', 55.5, 20, 1),"
                    + " (2, '', 3, 8, 2), (2, 'Crafter', 0, 4, 0), (2, 'Hunter', 7, 3, 0)");
        }
        PlayerMock admin = join("Importer");
        admin.setOp(true);
        String preview = runUntil(admin, "jobs import jobsreborn", "Found");
        assertTrue(preview.contains("Found 4 job levels of 2 players"), preview);
        assertTrue(preview.contains("Crafter (2)") || preview.contains("Crafter"), preview);
        assertTrue(plugin.jobs().repository().rows(other).get(5, TimeUnit.SECONDS).isEmpty()); // preview writes nothing
        String done = runUntil(admin, "jobs import jobsreborn confirm", "Imported");
        settle();
        assertTrue(done.contains("Imported 3 job levels (1 kept"), done);
        List<JobRepository.Row> rows = plugin.jobs().repository().rows(other).get(5, TimeUnit.SECONDS);
        assertEquals(3, rows.size());
        JobRepository.Row miner = rows.stream().filter(r -> r.job().equals("miner")).findFirst().orElseThrow();
        assertEquals(20, miner.level());
        assertEquals(55.5, miner.xp(), 1e-9);
        assertTrue(miner.active());
        assertTrue(rows.stream().anyMatch(r -> r.job().equals("blacksmith") && r.level() == 8)); // Weaponsmith via job-map
        assertTrue(rows.stream().anyMatch(r -> r.job().equals("hunter") && r.level() == 3)); // old name column
        assertEquals(12, entry(existing, "miner").level); // not overwritten
    }

    @Test
    void pausesWhileJobsRebornIsInstalled() throws Exception {
        MockBukkit.createMockPlugin("Jobs");
        plugin.reload();
        assertTrue(plugin.jobs().handedOver());
        PlayerMock p = join("Paused");
        assertEquals(JobService.ChangeResult.PAUSED, plugin.jobs().join(p, job("miner"), false));
        hire(p, "miner"); // admins can still hire
        progress(p, ProgressType.BLOCK_BREAK, "IRON_ORE", 1, false);
        assertEquals(0, balance(p), 1e-9);
        // Only /njobs is registered so Jobs Reborn keeps /jobs.
        assertTrue(run(p, "njobs info").contains("Paused"));
        assertTrue(run(p, "njobs join farmer").contains("paused"));
        plugin.settingsFile().set("jobsreborn.mode", "force");
        plugin.jobs().detectJobsReborn();
        assertFalse(plugin.jobs().handedOver());
    }

    @Test
    void jobsMenuFilterAndOrder() throws Exception {
        PlayerMock p = join("Filter");
        assertEquals(JobService.ChangeResult.OK, plugin.jobs().join(p, job("miner"), true));
        new JobsMenu(plugin, p).open(p);
        int all = plugin.catalog().all().size();
        assertTrue(all > 1);
        assertNotNull(find(p, "Showing: all jobs"));
        click(p, "Showing:", ClickType.LEFT);
        assertNotNull(find(p, "Showing: your jobs"));
        assertNotNull(find(p, "Miner"));
        assertNull(find(p, "Hunter"), "jobs you don't work as are hidden");
        click(p, "Showing:", ClickType.LEFT);
        assertNotNull(find(p, "Hunter"));
        click(p, "Order:", ClickType.LEFT);
        assertNotNull(find(p, "Order: highest level first"));
    }
}
