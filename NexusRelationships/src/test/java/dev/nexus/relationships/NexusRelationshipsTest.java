package dev.nexus.relationships;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.teleport.TeleportRequest;
import dev.nexus.friends.FriendService;
import dev.nexus.friends.NexusFriends;
import dev.nexus.homes.NexusHomes;
import dev.nexus.relationships.menu.PartnerMenu;
import dev.nexus.relationships.menu.ProposalsMenu;
import net.kyori.adventure.text.Component;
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

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(90)
class NexusRelationshipsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusFriends friends;
    private NexusHomes homes;
    private NexusRelationships plugin;
    private RelService service;
    private World world;
    private final AtomicLong clock = new AtomicLong(System.currentTimeMillis());

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        core.teleports().setExecutor((player, location) -> CompletableFuture.completedFuture(player.teleport(location)));
        core.teleports().configure(new TeleportRequest(0, false, false, false, "nexus.bypass", "default"), "", "", "");
        friends = MockBukkit.load(NexusFriends.class);
        homes = MockBukkit.load(NexusHomes.class);
        plugin = MockBukkit.load(NexusRelationships.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        service = new RelService(plugin, core, new RelStore(core.database()), plugin.settingsFile(), plugin.messages(), RelSettings.from(plugin.settingsFile()), clock::get);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        for (int i = 0; i < 3; i++) {
            assertTrue(core.database().awaitQueued(5000), "database work did not finish");
            server.getScheduler().performTicks(2);
        }
    }

    private <T> T result(CompletableFuture<T> f) {
        for (int i = 0; i < 10 && !f.isDone(); i++) {
            settle();
        }
        assertTrue(f.isDone());
        T v = f.join();
        settle();
        return v;
    }

    private PlayerMock join(String name) {
        PlayerMock p = server.addPlayer(name);
        settle();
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

    private void befriend(PlayerMock a, PlayerMock b) {
        FriendService f = friends.service();
        assertEquals(FriendService.Result.OK, result(f.request(a, b.getUniqueId(), b.getName())));
        assertEquals(FriendService.Result.ACCEPTED, result(f.accept(b, a.getUniqueId(), a.getName())));
    }

    private RelService.Result pair(PlayerMock a, PlayerMock b) {
        assertEquals(RelService.Result.OK, result(service.propose(a, b.getUniqueId(), b.getName())));
        return result(service.accept(b, a.getUniqueId(), a.getName()));
    }

    private Location ground(double x, double z) {
        world.getBlockAt((int) Math.floor(x), 63, (int) Math.floor(z)).setType(Material.STONE);
        return new Location(world, x, 64, z);
    }

    @Test
    void onlyFriendsCanPropose() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bo");
        assertEquals(RelService.Result.NOT_FRIENDS, result(service.propose(a, b.getUniqueId(), "Bo")));
        befriend(a, b);
        assertEquals(RelService.Result.OK, result(service.propose(a, b.getUniqueId(), "Bo")));
    }

    @Test
    void proposeAcceptMakesBothPartners() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bo");
        befriend(a, b);
        assertEquals(RelService.Result.ACCEPTED, pair(a, b));
        assertEquals(b.getUniqueId(), service.partnerOf(a.getUniqueId()).orElseThrow());
        assertEquals(a.getUniqueId(), service.partnerOf(b.getUniqueId()).orElseThrow());
        assertEquals(b.getUniqueId(), result(service.partnerOfAsync(a.getUniqueId())).orElseThrow());
        assertTrue(drain(a).contains("partners now"));
    }

    @Test
    void aProposalNeedsTheOtherToAgree() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bo");
        befriend(a, b);
        assertEquals(RelService.Result.NOT_FOUND, result(service.accept(b, a.getUniqueId(), "Alex")));
        assertTrue(service.partnerOf(a.getUniqueId()).isEmpty());
    }

    @Test
    void aBlockedPlayerCannotPropose() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bo");
        befriend(a, b);
        result(friends.service().block(b.getUniqueId(), a.getUniqueId(), "Alex"));
        assertNotEquals(RelService.Result.OK, result(service.propose(a, b.getUniqueId(), "Bo")));
    }

    @Test
    void decliningStopsTheSameProposalForAWhile() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bo");
        befriend(a, b);
        result(service.propose(a, b.getUniqueId(), "Bo"));
        assertTrue(result(service.deny(b, a.getUniqueId())));
        assertEquals(RelService.Result.RECENT_DECLINE, result(service.propose(a, b.getUniqueId(), "Bo")));
        assertEquals(RelService.Result.NOT_FOUND, result(service.accept(b, a.getUniqueId(), "Alex")));
    }

    @Test
    void nobodyGetsTwoPartnersEvenWhenTwoProposalsAreAccepted() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bo");
        PlayerMock c = join("Cy");
        befriend(a, c);
        befriend(b, c);
        assertEquals(RelService.Result.OK, result(service.propose(a, c.getUniqueId(), "Cy")));
        assertEquals(RelService.Result.OK, result(service.propose(b, c.getUniqueId(), "Cy")));
        var first = service.accept(c, a.getUniqueId(), "Alex");
        var second = service.accept(c, b.getUniqueId(), "Bo");
        var r1 = result(first);
        var r2 = result(second);
        assertEquals(1, (r1 == RelService.Result.ACCEPTED ? 1 : 0) + (r2 == RelService.Result.ACCEPTED ? 1 : 0));
        assertEquals(1, result(service.store().allLinks()).size());
    }

    @Test
    void alreadyPairedPlayersCannotBeProposedTo() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bo");
        PlayerMock c = join("Cy");
        befriend(a, b);
        befriend(a, c);
        befriend(b, c);
        pair(a, b);
        assertEquals(RelService.Result.THEY_PAIRED, result(service.propose(c, a.getUniqueId(), "Alex")));
        assertEquals(RelService.Result.YOU_PAIRED, result(service.propose(a, c.getUniqueId(), "Cy")));
    }

    @Test
    void eitherSideCanEndItAndBothWaitAfterwards() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bo");
        befriend(a, b);
        pair(a, b);
        drain(b);
        assertEquals(RelService.Result.OK, result(service.divorce(b)));
        assertTrue(service.partnerOf(a.getUniqueId()).isEmpty());
        assertTrue(service.partnerOf(b.getUniqueId()).isEmpty());
        assertTrue(drain(a).contains("ended"));
        assertEquals(0, result(service.store().allLinks()).size());
        assertEquals(RelService.Result.DIVORCE_COOLDOWN, result(service.propose(a, b.getUniqueId(), "Bo")));
        assertEquals(RelService.Result.NO_PARTNER, result(service.divorce(b)));
    }

    @Test
    void theRelationshipSurvivesARejoin() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bo");
        befriend(a, b);
        pair(a, b);
        java.util.UUID id = a.getUniqueId();
        a.disconnect();
        settle();
        assertTrue(plugin.service().partnerOf(id).isEmpty());
        PlayerMock again = new PlayerMock(server, "Alex", id);
        server.addPlayer(again);
        settle();
        assertEquals(b.getUniqueId(), plugin.service().partnerOf(again.getUniqueId()).orElseThrow());
    }

    @Test
    void sharedHomeGoesThroughNexusHomes() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bo");
        befriend(a, b);
        pair(a, b);
        service.load(a.getUniqueId());
        homes.homes().load(a.getUniqueId());
        settle();
        a.setLocation(ground(10.5, 10.5));
        assertEquals(dev.nexus.homes.HomeResult.CREATED, homes.homes().set(a.getUniqueId(), "nest", a.getLocation(), a));
        assertEquals(RelService.Result.NO_HOME, result(service.goHome(b)));
        assertEquals(RelService.Result.OK, result(service.setHome(a, "nest")));
        settle();
        b.setLocation(ground(-20.5, -20.5));
        assertEquals(RelService.Result.OK, result(service.goHome(b)));
        assertEquals(10, b.getLocation().getBlockX());
        assertEquals(RelService.Result.NO_HOME, result(service.setHome(a, "missing")));
    }

    @Test
    void endingTheRelationshipUnsharesTheHome() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bo");
        befriend(a, b);
        pair(a, b);
        homes.homes().load(a.getUniqueId());
        settle();
        a.setLocation(ground(10.5, 10.5));
        homes.homes().set(a.getUniqueId(), "nest", a.getLocation(), a);
        result(service.setHome(a, "nest"));
        assertEquals(1, result(homes.homes().sharesOf(a.getUniqueId(), "nest")).size());
        result(service.divorce(a));
        assertEquals(0, result(homes.homes().sharesOf(a.getUniqueId(), "nest")).size());
    }

    @Test
    void teleportToThePartnerHonoursTheSwitchAndTheCooldown() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bo");
        befriend(a, b);
        pair(a, b);
        b.setLocation(ground(30.5, 30.5));
        a.setLocation(ground(0.5, 0.5));
        assertEquals(RelService.Result.OK, result(service.teleportToPartner(a)));
        assertEquals(30, a.getLocation().getBlockX());
        a.setLocation(ground(0.5, 0.5));
        assertEquals(RelService.Result.COOLDOWN, result(service.teleportToPartner(a)));
        core.cooldowns().clear(a.getUniqueId(), RelService.TP_KEY);
        assertFalse(result(service.toggleTeleport(b)));
        assertEquals(RelService.Result.PARTNER_FORBIDS, result(service.teleportToPartner(a)));
        assertTrue(result(service.toggleTeleport(b)));
        assertEquals(RelService.Result.OK, result(service.teleportToPartner(a)));
    }

    @Test
    void kissNeedsClosenessAndHasACooldown() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bo");
        befriend(a, b);
        pair(a, b);
        a.setLocation(ground(0.5, 0.5));
        b.setLocation(ground(40.5, 0.5));
        assertEquals(RelService.Result.TOO_FAR, service.kiss(a));
        b.setLocation(ground(2.5, 0.5));
        assertEquals(RelService.Result.OK, service.kiss(a));
        assertTrue(drain(b).contains("kissed"));
        assertEquals(RelService.Result.COOLDOWN, service.kiss(a));
    }

    // ---- perks ----

    private void perkSetup(PlayerMock a, PlayerMock b) {
        plugin.settingsFile().set("perks.min-age-hours", 0);
        plugin.settingsFile().set("perks.minutes-together", 2);
        plugin.settingsFile().set("perks.daily-cap", 2);
        plugin.settingsFile().set("perks.block-same-address", false);
        plugin.settingsFile().set("perks.reward.xp", 50);
        plugin.settingsFile().set("perks.reward.money", 0);
        plugin.service().update(RelSettings.from(plugin.settingsFile()));
        befriend(a, b);
        assertEquals(RelService.Result.OK, result(plugin.service().propose(a, b.getUniqueId(), b.getName())));
        assertEquals(RelService.Result.ACCEPTED, result(plugin.service().accept(b, a.getUniqueId(), a.getName())));
        a.setLocation(ground(0.5, 0.5));
        b.setLocation(ground(3.5, 0.5));
    }

    @Test
    void perksArePaidAfterTheTimeTogetherAndCapped() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bo");
        perkSetup(a, b);
        RelService s = plugin.service();
        int before = a.getTotalExperience();
        s.perkTick();
        settle();
        assertEquals(before, a.getTotalExperience());
        s.perkTick();
        settle();
        assertEquals(before + 50, a.getTotalExperience());
        assertEquals(50, b.getTotalExperience());
        for (int i = 0; i < 8; i++) {
            s.perkTick();
            settle();
        }
        assertEquals(before + 100, a.getTotalExperience(), "two payments a day, no more");
    }

    @Test
    void perksNeedTheyAreActuallyClose() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bo");
        perkSetup(a, b);
        b.setLocation(ground(100.5, 0.5));
        for (int i = 0; i < 5; i++) {
            plugin.service().perkTick();
            settle();
        }
        assertEquals(0, a.getTotalExperience());
    }

    @Test
    void perksWaitForTheMinimumAge() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bo");
        perkSetup(a, b);
        plugin.settingsFile().set("perks.min-age-hours", 24);
        plugin.service().update(RelSettings.from(plugin.settingsFile()));
        for (int i = 0; i < 5; i++) {
            plugin.service().perkTick();
            settle();
        }
        assertEquals(0, a.getTotalExperience());
    }

    @Test
    void perksAreSkippedWhenBothUseOneAddress() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bo");
        perkSetup(a, b);
        plugin.settingsFile().set("perks.block-same-address", true);
        plugin.service().update(RelSettings.from(plugin.settingsFile()));
        a.setAddress(new java.net.InetSocketAddress("10.1.1.1", 25565));
        b.setAddress(new java.net.InetSocketAddress("10.1.1.1", 25565));
        for (int i = 0; i < 5; i++) {
            plugin.service().perkTick();
            settle();
        }
        assertEquals(0, a.getTotalExperience());
        b.setAddress(new java.net.InetSocketAddress("10.2.2.2", 25565));
        for (int i = 0; i < 2; i++) {
            plugin.service().perkTick();
            settle();
        }
        assertEquals(50, a.getTotalExperience());
    }

    // ---- commands and menus ----

    @Test
    void commandsMenusAndPlaceholders() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bo");
        befriend(a, b);
        a.performCommand("partner propose Bo");
        String heard = "";
        for (int i = 0; i < 40 && !heard.contains("asks you to be partners"); i++) {
            settle();
            heard += drain(b);
        }
        assertTrue(heard.contains("asks you to be partners"), heard);
        b.performCommand("partner proposals");
        assertTrue(b.getOpenInventory().getTopInventory().getHolder() instanceof ProposalsMenu);
        b.closeInventory();
        b.performCommand("partner accept Alex");
        settle();
        assertTrue(plugin.service().partnerOf(a.getUniqueId()).isPresent());
        a.performCommand("partner");
        assertTrue(a.getOpenInventory().getTopInventory().getHolder() instanceof PartnerMenu);
        assertEquals("Bo", core.placeholders().resolve(a, "partner_name"));
        a.closeInventory();
        a.performCommand("partner divorce");
        assertTrue(plugin.service().partnerOf(a.getUniqueId()).isPresent(), "divorce asks first");
        a.closeInventory();
        a.performCommand("partner divorce confirm");
        settle();
        assertTrue(plugin.service().partnerOf(a.getUniqueId()).isEmpty());
    }

    @Test
    void expiredProposalsCannotBeAccepted() {
        PlayerMock a = join("Alex");
        PlayerMock b = join("Bo");
        befriend(a, b);
        result(service.propose(a, b.getUniqueId(), "Bo"));
        clock.addAndGet(25 * 3_600_000L);
        assertEquals(RelService.Result.NOT_FOUND, result(service.accept(b, a.getUniqueId(), "Alex")));
    }
}
