package dev.nexus.guilds;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.guilds.menu.BankMenu;
import dev.nexus.guilds.menu.GuildMenu;
import dev.nexus.guilds.menu.MemberMenu;
import dev.nexus.guilds.menu.StartMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusGuildsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusGuilds plugin;
    private GuildService guilds;
    private TestEconomy economy;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        core.teleports().setExecutor((player, location) -> java.util.concurrent.CompletableFuture.completedFuture(player.teleport(location)));
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        plugin = MockBukkit.load(NexusGuilds.class);
        guilds = plugin.guilds();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
    }


    /** Fails when a menu shows text such as "<money_mine>": a placeholder nobody filled in. */
    private void assertNoRawPlaceholders() {
        for (PlayerMock p : server.getOnlinePlayers().stream().filter(o -> o instanceof PlayerMock).map(o -> (PlayerMock) o).toList()) {
            Inventory inv = p.getOpenInventory().getTopInventory();
            if (inv == null || inv.getHolder() == null || inv.getSize() < 9) {
                continue;
            }
            StringBuilder text = new StringBuilder(TextFormatter.plain(p.getOpenInventory().title())).append('\n');
            for (ItemStack item : inv.getContents()) {
                if (item != null && item.getItemMeta() != null) {
                    if (item.getItemMeta().displayName() != null) {
                        text.append(TextFormatter.plain(item.getItemMeta().displayName())).append('\n');
                    }
                    if (item.getItemMeta().lore() != null) {
                        item.getItemMeta().lore().forEach(l -> text.append(TextFormatter.plain(l)).append('\n'));
                    }
                }
            }
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("<[a-z][a-z_]*>").matcher(text);
            if (m.find()) {
                org.junit.jupiter.api.Assertions.fail("unreplaced placeholder " + m.group() + " in the menu of " + p.getName() + ":\n" + text);
            }
        }
    }

    private PlayerMock join(String name) {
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

    private static Inventory top(PlayerMock p) {
        Inventory inv = p.getOpenInventory().getTopInventory();
        return inv != null ? inv : org.bukkit.Bukkit.createInventory(null, 9);
    }

    private static String name(ItemStack item) {
        return item == null || item.getItemMeta() == null || item.getItemMeta().displayName() == null
                ? "" : TextFormatter.plain(item.getItemMeta().displayName());
    }

    private int slotNamed(PlayerMock p, String text) {
        Inventory inv = top(p);
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                return i;
            }
        }
        return -1;
    }

    private void click(PlayerMock p, String itemName) {
        int slot = slotNamed(p, itemName);
        assertTrue(slot >= 0, "item '" + itemName + "' exists");
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, slot);
        server.getScheduler().performTicks(1);
        assertNoRawPlaceholders();
    }

    private void config(String path, Object value) {
        plugin.settingsFile().set(path, value);
        plugin.settingsFile().save();
        plugin.reload();
    }

    /** Alex creates "Wolves" and Bea, Cy join. */
    private PlayerMock[] team() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bea");
        PlayerMock c = join("Cy");
        a.performCommand("guild create Wolves WLF");
        settle();
        for (PlayerMock x : List.of(b, c)) {
            a.performCommand("guild invite " + x.getName());
            x.performCommand("guild accept");
        }
        settle();
        drain(a);
        drain(b);
        drain(c);
        return new PlayerMock[]{a, b, c};
    }

    @Test
    void registersCommandsModuleAndPlaceholders() {
        for (String cmd : List.of("guild", "g", "guilds", "gc", "guildchat")) {
            assertNotNull(server.getCommandMap().getCommand(cmd), "/" + cmd + " registered");
        }
        assertTrue(core.modules().get("guilds").isPresent());
        assertTrue(core.placeholders().namespaces().contains("guild"));
    }

    @Test
    void createValidatesNamesAndIsPersisted() throws Exception {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bea");
        a.performCommand("guild create x XX");
        assertTrue(drain(a).contains("isn't allowed"));
        a.performCommand("guild create Wolves W");
        assertTrue(drain(a).contains("tag isn't allowed"));
        a.performCommand("guild create admin ADM");
        assertTrue(drain(a).contains("isn't allowed"));
        a.performCommand("guild create Wolves WLF");
        settle();
        assertTrue(drain(a).contains("Wolves"));
        b.performCommand("guild create wolves WLF2");
        assertTrue(drain(b).contains("already exists"));
        a.performCommand("guild create Other OTH");
        assertTrue(drain(a).contains("already in a guild"));
        // stored in the database
        List<Guild> loaded = guilds.repository().loadAll();
        assertEquals(1, loaded.size());
        assertEquals("Wolves", loaded.get(0).name());
        assertEquals("WLF", loaded.get(0).tag());
        assertEquals(GuildRank.LEADER, loaded.get(0).member(a.getUniqueId()).rank());
    }

    @Test
    void creationCostIsChargedAndRefundedWithoutFunds() throws Exception {
        config("costs.create", 500);
        PlayerMock a = join("Alex");
        a.performCommand("guild create Wolves WLF");
        settle();
        assertTrue(drain(a).contains("can't afford"));
        assertTrue(guilds.guilds().isEmpty());
        economy.balances.put(a.getUniqueId(), 800.0);
        a.performCommand("guild create Wolves WLF");
        settle();
        assertEquals(300.0, economy.getBalance(a), 0.001);
        assertEquals(1, guilds.guilds().size());
    }

    @Test
    void invitesAndRankBasedActions() throws Exception {
        PlayerMock[] t = team();
        PlayerMock a = t[0];
        PlayerMock b = t[1];
        PlayerMock c = t[2];
        PlayerMock d = join("Dee");
        // a plain member can't invite
        b.performCommand("guild invite Dee");
        assertTrue(drain(b).contains("rank doesn't allow"));
        a.performCommand("guild promote Bea");
        assertEquals(GuildRank.OFFICER, guilds.guildOf(b.getUniqueId()).orElseThrow().member(b.getUniqueId()).rank());
        b.performCommand("guild invite Dee");
        assertTrue(drain(d).contains("invited you"));
        d.performCommand("guild deny");
        assertTrue(drain(b).contains("declined"));
        // officer can kick a member but not the leader or another officer
        b.performCommand("guild kick Cy");
        assertFalse(guilds.guildOf(c.getUniqueId()).isPresent());
        b.performCommand("guild kick Alex");
        assertTrue(drain(b).contains("as high as yours"));
        // only the leader promotes
        b.performCommand("guild promote Alex");
        assertTrue(drain(b).contains("rank doesn't allow"));
        settle();
        // kicked member is gone from the database too
        assertEquals(2, guilds.repository().loadAll().get(0).size());
    }

    @Test
    void leaderCannotLeaveButCanTransferAndDisband() throws Exception {
        PlayerMock[] t = team();
        PlayerMock a = t[0];
        PlayerMock b = t[1];
        a.performCommand("guild leave");
        assertTrue(drain(a).contains("leader can't leave"));
        b.performCommand("guild leave");
        assertFalse(guilds.guildOf(b.getUniqueId()).isPresent());
        a.performCommand("guild transfer Cy");
        Guild g = guilds.guildOf(a.getUniqueId()).orElseThrow();
        assertEquals("Cy", g.leaderName());
        assertEquals(GuildRank.OFFICER, g.member(a.getUniqueId()).rank());
        a.performCommand("guild disband");
        assertTrue(drain(a).contains("rank doesn't allow"));
        t[2].performCommand("guild disband");
        settle();
        assertTrue(guilds.guilds().isEmpty());
        assertTrue(guilds.repository().loadAll().isEmpty());
        assertFalse(guilds.guildOf(a.getUniqueId()).isPresent());
    }

    @Test
    void guildSizeFollowsLevelAndUpgradeUsesTheBank() throws Exception {
        config("levels.1.max-members", 2);
        config("levels.2.max-members", 3);
        config("levels.2.cost", 1000);
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bea");
        PlayerMock c = join("Cy");
        a.performCommand("guild create Wolves WLF");
        settle();
        a.performCommand("guild invite Bea");
        b.performCommand("guild accept");
        a.performCommand("guild invite Cy");
        assertTrue(drain(a).contains("full"));
        a.performCommand("guild upgrade");
        settle();
        assertTrue(drain(a).contains("doesn't hold enough"));
        economy.balances.put(a.getUniqueId(), 1500.0);
        a.performCommand("guild deposit 1200");
        settle();
        assertEquals(1200.0, guilds.guildOf(a.getUniqueId()).orElseThrow().bank(), 0.001);
        a.performCommand("guild upgrade");
        settle();
        Guild g = guilds.guildOf(a.getUniqueId()).orElseThrow();
        assertEquals(2, g.level());
        assertEquals(200.0, g.bank(), 0.001);
        a.performCommand("guild invite Cy");
        c.performCommand("guild accept");
        assertEquals(3, g.size());
        // the new level and the reduced bank are in the database
        Guild stored = guilds.repository().loadAll().get(0);
        assertEquals(2, stored.level());
        assertEquals(200.0, stored.bank(), 0.001);
    }

    @Test
    void bankDepositWithdrawAndRankRules() throws Exception {
        PlayerMock[] t = team();
        PlayerMock a = t[0];
        PlayerMock b = t[1];
        economy.balances.put(a.getUniqueId(), 1000.0);
        economy.balances.put(b.getUniqueId(), 1000.0);
        b.performCommand("guild deposit 300");
        settle();
        assertEquals(700.0, economy.getBalance(b), 0.001);
        assertEquals(300.0, guilds.guildOf(a.getUniqueId()).orElseThrow().bank(), 0.001);
        // plain member may not withdraw
        b.performCommand("guild withdraw 100");
        settle();
        assertTrue(drain(b).contains("rank doesn't allow"));
        // the leader can, but only what is there
        a.performCommand("guild withdraw 500");
        settle();
        assertTrue(drain(a).contains("doesn't hold enough"));
        a.performCommand("guild withdraw 100");
        settle();
        assertEquals(1100.0, economy.getBalance(a), 0.001);
        assertEquals(200.0, guilds.guildOf(a.getUniqueId()).orElseThrow().bank(), 0.001);
        // bad amounts and not enough in the wallet change nothing
        b.performCommand("guild deposit -5");
        b.performCommand("guild deposit abc");
        b.performCommand("guild deposit 99999");
        settle();
        assertEquals(700.0, economy.getBalance(b), 0.001);
        assertEquals(200.0, guilds.guildOf(a.getUniqueId()).orElseThrow().bank(), 0.001);
        assertEquals(200.0, guilds.repository().loadAll().get(0).bank(), 0.001);
    }

    @Test
    void bypassPermissionNeverMakesBankDepositsFree() throws Exception {
        PlayerMock a = join("Alex");
        a.addAttachment(plugin).setPermission("nexusguilds.bypass.cost", true);
        a.performCommand("guild create Wolves WLF");
        settle();
        a.performCommand("guild deposit 100");
        settle();
        assertTrue(drain(a).contains("can't afford"));
        assertEquals(0.0, guilds.guildOf(a.getUniqueId()).orElseThrow().bank(), 0.001);
    }

    @Test
    void quickRepeatedUpgradesAreChargedOnce() throws Exception {
        config("levels.2.cost", 1000);
        PlayerMock a = join("Alex");
        economy.balances.put(a.getUniqueId(), 2500.0);
        a.performCommand("guild create Wolves WLF");
        settle();
        a.performCommand("guild deposit 2500");
        settle();
        a.performCommand("guild upgrade");
        a.performCommand("guild upgrade");
        a.performCommand("guild upgrade");
        settle();
        settle();
        Guild g = guilds.guildOf(a.getUniqueId()).orElseThrow();
        assertEquals(2, g.level(), "only one upgrade went through");
        assertEquals(1500.0, g.bank(), 0.001);
        assertEquals(1500.0, guilds.repository().loadAll().get(0).bank(), 0.001);
    }

    @Test
    void bankLimitIsEnforced() throws Exception {
        config("bank.max-balance", 500);
        PlayerMock a = join("Alex");
        economy.balances.put(a.getUniqueId(), 1000.0);
        a.performCommand("guild create Wolves WLF");
        settle();
        a.performCommand("guild deposit 400");
        a.performCommand("guild deposit 200");
        settle();
        assertTrue(drain(a).contains("bank is full"));
        assertEquals(600.0, economy.getBalance(a), 0.001);
    }

    @Test
    void disbandPaysOutTheBankToTheLeader() throws Exception {
        PlayerMock a = join("Alex");
        economy.balances.put(a.getUniqueId(), 1000.0);
        a.performCommand("guild create Wolves WLF");
        settle();
        a.performCommand("guild deposit 400");
        settle();
        a.performCommand("guild disband");
        settle();
        assertEquals(1000.0, economy.getBalance(a), 0.001);
        assertTrue(guilds.guilds().isEmpty());
    }

    @Test
    void renameTagTextAndFlags() throws Exception {
        PlayerMock[] t = team();
        PlayerMock a = t[0];
        PlayerMock b = t[1];
        b.performCommand("guild rename Cats");
        assertTrue(drain(b).contains("rank doesn't allow"));
        a.performCommand("guild rename Cats");
        a.performCommand("guild tag CAT");
        a.performCommand("guild description We like cats");
        a.performCommand("guild motd Welcome home");
        settle();
        Guild stored = guilds.repository().loadAll().get(0);
        assertEquals("Cats", stored.name());
        assertEquals("CAT", stored.tag());
        assertEquals("We like cats", stored.description());
        assertEquals("Welcome home", stored.motd());
        assertTrue(guilds.byName("cats").isPresent());
        assertFalse(guilds.byName("wolves").isPresent());
        a.performCommand("guild motd " + "x".repeat(200));
        assertTrue(drain(a).contains("too long"));
        a.performCommand("guild open");
        assertTrue(guilds.guildOf(a.getUniqueId()).orElseThrow().open());
        PlayerMock d = join("Dee");
        d.performCommand("guild join cats");
        assertTrue(guilds.sameGuild(a.getUniqueId(), d.getUniqueId()));
        // MOTD shows to a joining player
        assertTrue(drain(d).contains("Welcome home"));
    }

    @Test
    void renameToExistingNameFails() throws Exception {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bea");
        a.performCommand("guild create Wolves WLF");
        b.performCommand("guild create Cats CAT");
        settle();
        drain(a);
        a.performCommand("guild rename cats");
        assertTrue(drain(a).contains("already exists"));
        assertEquals("Wolves", guilds.guildOf(a.getUniqueId()).orElseThrow().name());
    }

    @Test
    void friendlyFireAndChat() throws Exception {
        PlayerMock[] t = team();
        PlayerMock a = t[0];
        PlayerMock b = t[1];
        PlayerMock outsider = join("Zed");
        EntityDamageByEntityEvent hit = new EntityDamageByEntityEvent(a, b, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 3.0);
        server.getPluginManager().callEvent(hit);
        assertTrue(hit.isCancelled());
        a.performCommand("guild friendlyfire on");
        EntityDamageByEntityEvent hit2 = new EntityDamageByEntityEvent(a, b, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 3.0);
        server.getPluginManager().callEvent(hit2);
        assertFalse(hit2.isCancelled());
        EntityDamageByEntityEvent hit3 = new EntityDamageByEntityEvent(outsider, b, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 3.0);
        server.getPluginManager().callEvent(hit3);
        assertFalse(hit3.isCancelled(), "outsiders are not protected by the guild");
        drain(a);
        drain(b);
        a.performCommand("gc hello wolves");
        assertTrue(drain(b).contains("hello wolves"));
        assertFalse(drain(outsider).contains("hello wolves"));
        a.performCommand("gc");
        assertTrue(guilds.chatModeOn(a.getUniqueId()));
    }

    @Test
    void homeRequiresASetPointAndRank() throws Exception {
        PlayerMock[] t = team();
        PlayerMock a = t[0];
        PlayerMock b = t[1];
        var world = server.getWorld("world");
        world.getBlockAt(50, 63, 50).setType(org.bukkit.Material.STONE);
        world.getBlockAt(0, 63, 0).setType(org.bukkit.Material.STONE);
        b.performCommand("guild home");
        assertTrue(drain(b).contains("no home"));
        b.performCommand("guild sethome");
        assertTrue(drain(b).contains("rank doesn't allow"));
        a.setLocation(new org.bukkit.Location(world, 50.5, 64, 50.5));
        a.performCommand("guild sethome");
        b.setLocation(new org.bukkit.Location(world, 0.5, 64, 0.5));
        b.performCommand("guild home");
        server.getScheduler().performTicks(200);
        assertEquals(50, b.getLocation().getBlockX());
    }

    @Test
    void placeholdersReflectGuild() throws Exception {
        PlayerMock[] t = team();
        assertEquals("Wolves", core.placeholders().resolve(t[0], "guild_name"));
        assertEquals("WLF", core.placeholders().resolve(t[0], "guild_tag"));
        assertEquals("leader", core.placeholders().resolve(t[0], "guild_rank"));
        assertEquals("3", core.placeholders().resolve(t[1], "guild_members"));
        assertEquals("[WLF] ", core.placeholders().resolve(t[1], "guild_tag_prefix"));
    }

    @Test
    void historyIsKeptAndTrimmed() throws Exception {
        config("log.size", 5);
        PlayerMock[] t = team();
        PlayerMock a = t[0];
        economy.balances.put(a.getUniqueId(), 10000.0);
        for (int i = 1; i <= 8; i++) {
            a.performCommand("guild deposit " + (i * 10));
        }
        settle();
        var entries = guilds.repository().recentLog(guilds.guildOf(a.getUniqueId()).orElseThrow().id(), 50).get();
        assertEquals(5, entries.size());
        assertTrue(entries.get(0).text().contains("deposited"));
    }

    @Test
    void guildsSurviveARestartOfTheService() throws Exception {
        PlayerMock[] t = team();
        economy.balances.put(t[0].getUniqueId(), 500.0);
        t[0].performCommand("guild deposit 250");
        settle();
        GuildService fresh = new GuildService(plugin, core, guilds.repository(), guilds.settings(), plugin.messages());
        fresh.load();
        Guild g = fresh.guildOf(t[1].getUniqueId()).orElseThrow();
        assertEquals("Wolves", g.name());
        assertEquals(3, g.size());
        assertEquals(250.0, g.bank(), 0.001);
        assertEquals(GuildRank.LEADER, g.member(t[0].getUniqueId()).rank());
    }

    @Test
    void menusWorkEndToEnd() throws Exception {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bea");
        economy.balances.put(a.getUniqueId(), 5000.0);
        a.performCommand("guild");
        assertInstanceOf(StartMenu.class, top(a).getHolder());
        a.performCommand("guild create Gui GUI");
        settle();
        server.getScheduler().performTicks(2); // the start menu switches to the guild menu
        assertInstanceOf(GuildMenu.class, top(a).getHolder());
        // invite through the picker
        click(a, "Invite a player");
        click(a, "Bea");
        assertTrue(drain(b).contains("invited you"));
        b.performCommand("guild");
        click(b, "Invitations");
        click(b, "Gui");
        settle();
        assertTrue(guilds.sameGuild(a.getUniqueId(), b.getUniqueId()));
        // bank through the menu
        a.performCommand("guild");
        click(a, "Bank");
        assertInstanceOf(BankMenu.class, top(a).getHolder());
        click(a, "Deposit " + "$100.00");
        settle();
        assertEquals(100.0, guilds.guildOf(a.getUniqueId()).orElseThrow().bank(), 0.001);
        // a plain member sees no withdraw button
        b.performCommand("guild");
        click(b, "Bank");
        assertEquals(-1, slotNamed(b, "Withdraw"));
        assertTrue(slotNamed(b, "Deposit") >= 0);
        // member options for the leader
        a.performCommand("guild");
        click(a, "Members");
        click(a, "Bea");
        assertInstanceOf(MemberMenu.class, top(a).getHolder());
        click(a, "Promote to officer");
        assertEquals(GuildRank.OFFICER, guilds.guildOf(b.getUniqueId()).orElseThrow().member(b.getUniqueId()).rank());
        click(a, "Remove from guild");
        click(a, "Confirm");
        settle();
        assertFalse(guilds.guildOf(b.getUniqueId()).isPresent());
    }

    @Test
    void topListsGuildsInOrder() throws Exception {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bea");
        PlayerMock c = join("Cy");
        a.performCommand("guild create Alpha ALP");
        b.performCommand("guild create Beta BET");
        settle();
        a.performCommand("guild invite Cy");
        c.performCommand("guild accept");
        var top = guilds.top(GuildService.TopOrder.MEMBERS);
        assertEquals("Alpha", top.get(0).name());
        assertEquals("Beta", top.get(1).name());
    }
}
