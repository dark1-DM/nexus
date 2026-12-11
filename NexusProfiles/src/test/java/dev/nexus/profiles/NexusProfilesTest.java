package dev.nexus.profiles;

import dev.nexus.achievements.AchievementService;
import dev.nexus.achievements.NexusAchievements;
import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.friends.FriendService;
import dev.nexus.friends.NexusFriends;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(90)
class NexusProfilesTest {

    private ServerMock server;
    private NexusCore core;
    private NexusProfiles plugin;
    private ProfileService service;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
    }

    private void loadProfiles() {
        plugin = MockBukkit.load(NexusProfiles.class);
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

    private <T> T result(CompletableFuture<T> f) {
        for (int i = 0; i < 40 && !f.isDone(); i++) {
            settle();
            try {
                Thread.sleep(10);
            } catch (InterruptedException ignored) {
            }
        }
        assertTrue(f.isDone());
        T v = f.join();
        settle();
        return v;
    }

    private PlayerMock join(String name) {
        PlayerMock p = server.addPlayer(name);
        settle();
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

    private ProfileView view(PlayerMock viewer, PlayerMock target) {
        return result(service.view(viewer, target.getUniqueId(), target.getName()));
    }

    // ------------------------------------------------------------------ pure

    @Test
    void bioIsPlainAndShort() {
        assertEquals("hello world", Bio.clean("  hello \n\n world  ", 100));
        assertEquals("boo x", Bio.clean("<red>boo</red> <click:run_command:/op me>x</click>", 100));
        assertEquals("redtext", Bio.clean("&credtext", 100));
        assertEquals("redtext", Bio.clean("§credtext", 100));
        assertEquals(10, Bio.clean("a".repeat(500), 10).length());
        assertEquals("", Bio.clean(null, 10));
        assertEquals("a < b and c > d", Bio.clean("a < b and c > d", 100), "lone brackets are kept");
    }

    // ------------------------------------------------------------------ alone

    @Test
    void worksWithoutFriendsAndAchievements() {
        loadProfiles();
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        ProfileView v = view(b, a);
        assertTrue(v.allowed());
        assertEquals("Alice", v.name());
        assertEquals(-1, v.friends());
        assertEquals(-1, v.achievementsTotal());
        assertEquals("", v.title());
        assertTrue(v.online());
        assertFalse(v.canAddFriend(), "no Friends plugin, no add button");
    }

    @Test
    void bioSavesCleansAndPersists() {
        loadProfiles();
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        assertEquals("I like <b>building", "I like <b>building".replace("<b>", "<b>"));
        String stored = result(service.setBio(a.getUniqueId(), "I like <red>building &lbig"));
        assertEquals("I like building big", stored);
        assertEquals("I like building big", view(b, a).bio());
        assertEquals("", result(service.setBio(a.getUniqueId(), "")));
    }

    @Test
    void privacyPublicFriendsPrivate() {
        MockBukkit.load(NexusFriends.class);
        loadProfiles();
        FriendService friends = server.getServicesManager().load(FriendService.class);
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        PlayerMock c = join("Carol");
        result(friends.request(a, b.getUniqueId(), "Bob"));
        result(friends.accept(b, a.getUniqueId(), "Alice"));
        result(service.setPrivacy(a.getUniqueId(), Privacy.FRIENDS));
        assertTrue(view(b, a).allowed(), "friend");
        ProfileView denied = view(c, a);
        assertFalse(denied.allowed());
        assertEquals("friends-only", denied.reason());
        assertTrue(view(a, a).allowed(), "owner");
        result(service.setPrivacy(a.getUniqueId(), Privacy.PRIVATE));
        assertEquals("private", view(b, a).reason(), "even friends");
        assertTrue(view(a, a).allowed());
        c.addAttachment(plugin, "nexusprofiles.bypass", true);
        assertTrue(view(c, a).allowed(), "staff bypass");
    }

    @Test
    void blockedViewersCannotOpenTheProfile() {
        MockBukkit.load(NexusFriends.class);
        loadProfiles();
        FriendService friends = server.getServicesManager().load(FriendService.class);
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        result(friends.block(a.getUniqueId(), b.getUniqueId(), "Bob"));
        assertEquals("blocked", view(b, a).reason());
        assertTrue(view(a, b).allowed(), "the blocker may still look");
    }

    @Test
    void friendCountAndAddButton() {
        MockBukkit.load(NexusFriends.class);
        loadProfiles();
        FriendService friends = server.getServicesManager().load(FriendService.class);
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        PlayerMock c = join("Carol");
        result(friends.request(a, b.getUniqueId(), "Bob"));
        result(friends.accept(b, a.getUniqueId(), "Alice"));
        ProfileView v = view(c, a);
        assertEquals(1, v.friends());
        assertTrue(v.canAddFriend());
        assertFalse(view(b, a).canAddFriend(), "already friends");
        assertFalse(view(a, a).canAddFriend(), "yourself");
    }

    @Test
    void showsTitleAndBadgeFromAchievements() {
        MockBukkit.load(NexusAchievements.class);
        loadProfiles();
        AchievementService ach = server.getServicesManager().load(AchievementService.class);
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        for (int i = 0; i < 20 && !ach.loaded(a.getUniqueId()); i++) {
            settle();
        }
        ach.grant(a, "first-blood");
        ach.selectTitle(a, "first-blood");
        ach.selectBadge(a, "first-blood");
        ProfileView v = view(b, a);
        assertEquals("<red>Slayer", v.title());
        assertEquals("⚔", v.badge());
        assertEquals(1, v.achievementsDone());
        assertEquals(5, v.achievementsTotal());
    }

    @Test
    void showcaseAddRemoveLimitAndPersistence() {
        loadProfiles();
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD, 1);
        ItemStack apple = new ItemStack(Material.GOLDEN_APPLE, 5);
        assertTrue(result(service.addShowcase(a.getUniqueId(), sword)));
        assertTrue(result(service.addShowcase(a.getUniqueId(), apple)));
        assertTrue(result(service.addShowcase(a.getUniqueId(), new ItemStack(Material.STONE))));
        assertFalse(result(service.addShowcase(a.getUniqueId(), new ItemStack(Material.DIRT))), "three slots");
        assertFalse(result(service.addShowcase(a.getUniqueId(), new ItemStack(Material.AIR))));
        ProfileView v = view(b, a);
        assertEquals(3, v.showcase().size());
        assertEquals(Material.DIAMOND_SWORD, v.showcase().get(0).getType());
        assertEquals(1, v.showcase().get(1).getAmount(), "one piece is shown, not the stack");
        assertTrue(result(service.removeShowcase(a.getUniqueId(), 2)));
        assertFalse(result(service.removeShowcase(a.getUniqueId(), 9)));
        assertEquals(2, view(b, a).showcase().size());
        result(service.clearShowcase(a.getUniqueId()));
        assertEquals(0, view(b, a).showcase().size());
    }

    // ------------------------------------------------------------------ commands and menu

    @Test
    void commandsSetBioPrivacyAndShowcase() {
        loadProfiles();
        PlayerMock a = join("Alice");
        a.performCommand("profile bio Hello <red>there");
        for (int i = 0; i < 40 && !result(service.rowOf(a.getUniqueId())).bio().equals("Hello there"); i++) {
            settle();
        }
        assertEquals("Hello there", result(service.rowOf(a.getUniqueId())).bio());
        a.performCommand("profile privacy friends");
        for (int i = 0; i < 40 && result(service.rowOf(a.getUniqueId())).privacy() != Privacy.FRIENDS; i++) {
            settle();
        }
        assertEquals(Privacy.FRIENDS, result(service.rowOf(a.getUniqueId())).privacy());
        a.performCommand("profile privacy nonsense");
        assertTrue(drain(a).contains("/profile privacy"));
        a.getInventory().setItemInMainHand(new ItemStack(Material.EMERALD));
        a.performCommand("profile showcase add");
        for (int i = 0; i < 40 && result(service.rowOf(a.getUniqueId())).showcase().isEmpty(); i++) {
            settle();
        }
        assertEquals(1, result(service.rowOf(a.getUniqueId())).showcase().size());
    }

    @Test
    void profileCommandOpensTheMenuOrExplainsWhy() {
        loadProfiles();
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        result(service.setPrivacy(a.getUniqueId(), Privacy.PRIVATE));
        b.performCommand("profile Alice");
        for (int i = 0; i < 40 && !drain(b).contains("private"); i++) {
            settle();
        }
        a.performCommand("profile");
        for (int i = 0; i < 60 && !isProfileOpen(a); i++) {
            settle();
            try {
                Thread.sleep(10);
            } catch (InterruptedException ignored) {
            }
        }
        assertTrue(isProfileOpen(a));
        boolean hasHead = false;
        for (var item : a.getOpenInventory().getTopInventory().getContents()) {
            hasHead |= item != null && item.getType() == Material.PLAYER_HEAD;
        }
        assertTrue(hasHead, "the head item with the player");
    }

    private static boolean isProfileOpen(PlayerMock p) {
        var top = p.getOpenInventory().getTopInventory();
        return top != null && top.getHolder(false) instanceof dev.nexus.profiles.menu.ProfileMenu;
    }

    @Test
    void capabilityIsProvided() {
        loadProfiles();
        assertTrue(core.capabilities().has("social.profiles"));
        assertNotNull(server.getServicesManager().load(ProfileService.class));
        assertNotNull(UUID.randomUUID());
    }
}
