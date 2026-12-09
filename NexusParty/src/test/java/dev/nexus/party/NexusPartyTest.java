package dev.nexus.party;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.menus.Menu;
import dev.nexus.party.menu.InvitesMenu;
import dev.nexus.party.menu.PartyMenu;
import dev.nexus.party.menu.StartMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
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

class NexusPartyTest {

    private ServerMock server;
    private NexusCore core;
    private NexusParty party;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        core.teleports().setExecutor((player, location) -> java.util.concurrent.CompletableFuture.completedFuture(player.teleport(location)));
        party = MockBukkit.load(NexusParty.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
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

    private PlayerMock join(String name) throws Exception {
        PlayerMock p = server.addPlayer(name);
        assertTrue(core.database().awaitQueued(5000));
        server.getScheduler().performTicks(2);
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
        party.settingsFile().set(path, value);
        party.settingsFile().save();
        party.reload();
    }

    @Test
    void registersCommandsModuleAndPlaceholders() {
        for (String cmd : List.of("party", "nparty", "pc", "partychat", "pchat")) {
            assertNotNull(server.getCommandMap().getCommand(cmd), "/" + cmd + " registered");
        }
        assertTrue(core.modules().get("party").isPresent());
        assertTrue(core.placeholders().namespaces().contains("party"));
    }

    @Test
    void createInviteAcceptFlow() throws Exception {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bea");
        a.performCommand("party create Crew");
        assertTrue(drain(a).contains("Crew"));
        a.performCommand("party invite Bea");
        assertTrue(drain(b).contains("invited you"));
        b.performCommand("party accept");
        assertTrue(party.parties().sameParty(a.getUniqueId(), b.getUniqueId()));
        assertEquals(2, party.parties().partyOf(a.getUniqueId()).orElseThrow().size());
        assertTrue(drain(a).contains("Bea"));
    }

    @Test
    void inviteRulesAreEnforced() throws Exception {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bea");
        PlayerMock c = join("Cy");
        a.performCommand("party invite Bea");
        assertTrue(drain(a).contains("not in a party"));
        a.performCommand("party create");
        assertEquals("Alex's party", party.parties().partyOf(a.getUniqueId()).orElseThrow().name());
        a.performCommand("party invite Alex");
        assertTrue(drain(a).contains("yourself"));
        a.performCommand("party invite Bea");
        a.performCommand("party invite Bea");
        assertTrue(drain(a).contains("already has an invitation"));
        b.performCommand("party accept");
        b.performCommand("party invite Cy");
        assertTrue(drain(b).contains("Only the party leader"));
        party.parties().setInvitesDisabled(c.getUniqueId(), true);
        a.performCommand("party invite Cy");
        assertTrue(drain(a).contains("doesn't accept"));
        party.parties().setInvitesDisabled(c.getUniqueId(), false);
        a.performCommand("party invite Cy");
        assertTrue(drain(c).contains("invited you"));
    }

    @Test
    void sizeLimitAndPermissionRaise() throws Exception {
        config("party.default-max-size", 2);
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bea");
        PlayerMock c = join("Cy");
        a.performCommand("party create");
        a.performCommand("party invite Bea");
        b.performCommand("party accept");
        a.performCommand("party invite Cy");
        assertTrue(drain(a).contains("full"));
        a.addAttachment(party).setPermission("nexusparty.size.3", true);
        a.performCommand("party invite Cy");
        c.performCommand("party accept");
        assertEquals(3, party.parties().partyOf(a.getUniqueId()).orElseThrow().size());
    }

    @Test
    void inviteCanBeDeclinedAndExpires() throws Exception {
        config("party.invite-expire-seconds", 5);
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bea");
        PlayerMock c = join("Cy");
        a.performCommand("party create");
        a.performCommand("party invite Bea");
        a.performCommand("party invite Cy");
        assertEquals(1, party.parties().invitesOf(b.getUniqueId()).size());
        b.performCommand("party deny");
        assertEquals(0, party.parties().invitesOf(b.getUniqueId()).size());
        assertTrue(drain(a).contains("declined"));
        assertEquals(1, party.parties().invitesOf(c.getUniqueId()).size());
        Thread.sleep(5200);
        party.parties().tick();
        assertEquals(0, party.parties().invitesOf(c.getUniqueId()).size(), "invite expired");
        c.performCommand("party accept");
        assertTrue(drain(c).contains("no pending invitation"));
        assertFalse(party.parties().partyOf(c.getUniqueId()).isPresent());
    }

    @Test
    void leaveKickPromoteDisband() throws Exception {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bea");
        PlayerMock c = join("Cy");
        a.performCommand("party create");
        for (PlayerMock x : List.of(b, c)) {
            a.performCommand("party invite " + x.getName());
            x.performCommand("party accept");
        }
        b.performCommand("party kick Cy");
        assertTrue(drain(b).contains("Only the party leader"));
        a.performCommand("party kick Cy");
        assertFalse(party.parties().partyOf(c.getUniqueId()).isPresent());
        a.performCommand("party promote Bea");
        assertTrue(party.parties().partyOf(b.getUniqueId()).orElseThrow().isLeader(b.getUniqueId()));
        a.performCommand("party leave");
        // only Bea left: auto-disband
        assertTrue(party.parties().parties().isEmpty());
        assertTrue(drain(b).contains("disbanded"));
    }

    @Test
    void leaderLeavingPassesLeadership() throws Exception {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bea");
        PlayerMock c = join("Cy");
        a.performCommand("party create");
        for (PlayerMock x : List.of(b, c)) {
            a.performCommand("party invite " + x.getName());
            x.performCommand("party accept");
        }
        a.performCommand("party leave");
        Party p = party.parties().partyOf(b.getUniqueId()).orElseThrow();
        assertEquals(b.getUniqueId(), p.leader());
        assertEquals(2, p.size());
    }

    @Test
    void openPartyCanBeJoined() throws Exception {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bea");
        a.performCommand("party create");
        b.performCommand("party join Alex");
        assertTrue(drain(b).contains("invite only"));
        a.performCommand("party open");
        b.performCommand("party join Alex");
        assertTrue(party.parties().sameParty(a.getUniqueId(), b.getUniqueId()));
    }

    @Test
    void friendlyFireIsBlockedUntilEnabled() throws Exception {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bea");
        a.performCommand("party create");
        a.performCommand("party invite Bea");
        b.performCommand("party accept");
        EntityDamageByEntityEvent hit = new EntityDamageByEntityEvent(a, b, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 4.0);
        server.getPluginManager().callEvent(hit);
        assertTrue(hit.isCancelled());
        a.performCommand("party friendlyfire on");
        EntityDamageByEntityEvent hit2 = new EntityDamageByEntityEvent(a, b, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 4.0);
        server.getPluginManager().callEvent(hit2);
        assertFalse(hit2.isCancelled());
    }

    @Test
    void partyChatReachesOnlyMembersAndSpies() throws Exception {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bea");
        PlayerMock c = join("Cy");
        PlayerMock staff = join("Staff");
        staff.addAttachment(party).setPermission("nexusparty.admin.spy", true);
        a.performCommand("party create");
        a.performCommand("party invite Bea");
        b.performCommand("party accept");
        staff.performCommand("party spy");
        drain(staff);
        a.performCommand("pc hello team");
        assertTrue(drain(b).contains("hello team"));
        assertFalse(drain(c).contains("hello team"));
        assertTrue(drain(staff).contains("hello team"));
        // toggle mode
        a.performCommand("pc");
        assertTrue(party.parties().chatModeOn(a.getUniqueId()));
        a.performCommand("party chat");
        assertFalse(party.parties().chatModeOn(a.getUniqueId()));
    }

    @Test
    void offlineMemberIsRemovedAfterTimeoutAndLeaderPasses() throws Exception {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bea");
        PlayerMock c = join("Cy");
        a.performCommand("party create");
        for (PlayerMock x : List.of(b, c)) {
            a.performCommand("party invite " + x.getName());
            x.performCommand("party accept");
        }
        a.disconnect();
        Party p = party.parties().partyOf(b.getUniqueId()).orElseThrow();
        assertEquals(b.getUniqueId(), p.leader(), "leadership passed to an online member");
        assertEquals(3, p.size());
        // simulate the passing of time by rewriting offlineSince (the default timeout is 300s)
        java.lang.reflect.Field f = Party.Member.class.getDeclaredField("offlineSince");
        f.setAccessible(true);
        f.setLong(p.member(a.getUniqueId()), System.currentTimeMillis() - 400_000);
        party.parties().tick();
        assertEquals(2, p.size());
        assertFalse(party.parties().partyOf(a.getUniqueId()).isPresent());
    }

    @Test
    void teleportToMemberWorksForPartyOnly() throws Exception {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bea");
        PlayerMock c = join("Cy");
        a.performCommand("party create");
        a.performCommand("party invite Bea");
        b.performCommand("party accept");
        var world = server.getWorld("world");
        world.getBlockAt(100, 63, 100).setType(org.bukkit.Material.STONE);
        a.setLocation(new org.bukkit.Location(world, 100.5, 64, 100.5));
        world.getBlockAt(0, 63, 0).setType(org.bukkit.Material.STONE);
        b.setLocation(new org.bukkit.Location(world, 0.5, 64, 0.5));
        c.performCommand("party tp Alex");
        assertTrue(drain(c).contains("not in a party"));
        b.performCommand("party tp Alex");
        server.getScheduler().performTicks(200);
        assertEquals(100, b.getLocation().getBlockX());
    }

    @Test
    void menusWorkEndToEnd() throws Exception {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bea");
        a.performCommand("party");
        assertInstanceOf(StartMenu.class, top(a).getHolder());
        // invite flow through the GUI
        a.performCommand("party create Gui");
        server.getScheduler().performTicks(2); // the open start menu switches to the party menu by itself
        assertInstanceOf(PartyMenu.class, top(a).getHolder());
        a.performCommand("party");
        assertInstanceOf(PartyMenu.class, top(a).getHolder());
        click(a, "Invite a player");
        click(a, "Bea");
        assertTrue(drain(b).contains("invited you"));
        b.performCommand("party");
        click(b, "Invitations");
        assertInstanceOf(InvitesMenu.class, top(b).getHolder());
        click(b, "Gui");
        assertTrue(party.parties().sameParty(a.getUniqueId(), b.getUniqueId()));
        assertInstanceOf(PartyMenu.class, top(b).getHolder());
        // friendly fire toggle button on the leader side
        a.performCommand("party");
        click(a, "Friendly fire");
        assertTrue(party.parties().partyOf(a.getUniqueId()).orElseThrow().friendlyFire());
        // member options exist for the leader and are guarded
        click(a, "Bea");
        assertTrue(slotNamed(a, "Make leader") >= 0);
        click(a, "Remove from party");
        click(a, "Confirm");
        assertFalse(party.parties().partyOf(b.getUniqueId()).isPresent());
    }

    @Test
    void placeholdersReflectParty() throws Exception {
        PlayerMock a = join("Alex");
        a.performCommand("party create Phs");
        assertEquals("Phs", core.placeholders().resolve(a, "party_name"));
        assertEquals("1", core.placeholders().resolve(a, "party_size"));
        assertEquals("true", core.placeholders().resolve(a, "party_is_leader"));
    }

    @Test
    void invitePreferenceIsStoredInPlayerData() throws Exception {
        PlayerMock a = join("Alex");
        a.performCommand("party invites off");
        assertTrue(party.parties().invitesDisabled(a.getUniqueId()));
        assertTrue(core.database().awaitQueued(5000));
        assertEquals("true", core.players().getData(a.getUniqueId(), "party", "invites-off").get().orElse(""));
    }

    @Test
    void shutdownDisbandsEverything() throws Exception {
        PlayerMock a = join("Alex");
        a.performCommand("party create");
        party.parties().shutdown();
        assertTrue(party.parties().parties().isEmpty());
        assertTrue(Player.class.isInstance(a));
    }
}
