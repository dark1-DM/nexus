package dev.nexus.talents;

import dev.nexus.core.NexusCore;
import dev.nexus.talents.menu.TreeMenu;
import dev.nexus.talents.menu.TreesMenu;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.potion.PotionEffectType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(90)
class NexusTalentsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusTalents plugin;
    private TalentService service;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusTalents.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        service = plugin.service();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        for (int i = 0; i < 4; i++) {
            assertTrue(core.database().awaitQueued(5000), "database work did not finish");
            server.getScheduler().performTicks(2);
        }
    }

    private PlayerMock join(String name) {
        PlayerMock p = server.addPlayer(name);
        settle();
        return p;
    }

    private TalentService.SpendOutcome spend(PlayerMock p, String tree, String node) {
        CompletableFuture<TalentService.SpendOutcome> f = service.spend(p, tree, node);
        settle();
        return f.join();
    }

    private TalentService.RespecOutcome respec(PlayerMock p, String tree, boolean staff) {
        CompletableFuture<TalentService.RespecOutcome> f = service.respec(p, tree, staff);
        settle();
        return f.join();
    }

    private int grant(PlayerMock p, int amount) {
        CompletableFuture<Integer> f = service.grant(p.getUniqueId(), "talent", amount);
        settle();
        return f.join();
    }

    private static Tree.Node node(String id, int row, int col, int cost, int max, List<Tree.Req> req, List<Tree.Effect> fx) {
        return new Tree.Node(id, id, Material.PAPER, "", row, col, cost, max, req, fx);
    }

    @Test
    void sampleTreeLoads() {
        Tree t = service.tree("survival").orElseThrow();
        assertEquals(5, t.nodes().size());
        assertNull(TreeParser.check(t));
    }

    @Test
    void validationCatchesLoopsSlotsAndUnknownPrerequisites() {
        Tree loop = new Tree("t", "t", Material.PAPER, "talent", List.of(
                node("a", 1, 1, 1, 1, List.of(new Tree.Req("b", 1)), List.of()),
                node("b", 1, 2, 1, 1, List.of(new Tree.Req("a", 1)), List.of())), plugin);
        assertTrue(TreeParser.check(loop).contains("depends on itself"));
        Tree clash = new Tree("t", "t", Material.PAPER, "talent", List.of(node("a", 1, 1, 1, 1, List.of(), List.of()), node("b", 1, 1, 1, 1, List.of(), List.of())), plugin);
        assertTrue(TreeParser.check(clash).contains("share"));
        Tree unknown = new Tree("t", "t", Material.PAPER, "talent", List.of(node("a", 1, 1, 1, 1, List.of(new Tree.Req("zzz", 1)), List.of())), plugin);
        assertTrue(TreeParser.check(unknown).contains("does not exist"));
        Tree high = new Tree("t", "t", Material.PAPER, "talent", List.of(node("a", 1, 1, 1, 1, List.of(), List.of()), node("b", 1, 2, 1, 1, List.of(new Tree.Req("a", 2)), List.of())), plugin);
        assertTrue(TreeParser.check(high).contains("maximum"));
        Tree off = new Tree("t", "t", Material.PAPER, "talent", List.of(node("a", 5, 1, 1, 1, List.of(), List.of())), plugin);
        assertTrue(TreeParser.check(off).contains("row 1-4"));
        assertFalse(service.registerTree(plugin, loop));
    }

    @Test
    void spendingNeedsPointsAndRespectsPrerequisites() {
        PlayerMock p = join("Alex");
        assertEquals(TalentService.SpendOutcome.NO_POINTS, spend(p, "survival", "vitality"));
        assertEquals(3, grant(p, 3));
        assertEquals(TalentService.SpendOutcome.LOCKED, spend(p, "survival", "toughness"));
        assertEquals(TalentService.SpendOutcome.OK, spend(p, "survival", "vitality"));
        assertEquals(TalentService.SpendOutcome.OK, spend(p, "survival", "vitality"));
        assertEquals(1, service.points(p.getUniqueId(), "talent"));
        assertEquals(2, service.rank(p.getUniqueId(), "survival", "vitality"));
        assertEquals(TalentService.SpendOutcome.NO_NODE, spend(p, "survival", "nope"));
        assertEquals(TalentService.SpendOutcome.NO_TREE, spend(p, "nope", "vitality"));
    }

    @Test
    void maxRankStops() {
        PlayerMock p = join("Alex");
        grant(p, 10);
        for (int i = 0; i < 3; i++) {
            assertEquals(TalentService.SpendOutcome.OK, spend(p, "survival", "swift".equals("x") ? "x" : "vitality"));
        }
        assertEquals(TalentService.SpendOutcome.MAXED, spend(p, "survival", "vitality"));
        assertEquals(7, service.points(p.getUniqueId(), "talent"));
    }

    @Test
    void attributeEffectScalesWithRankAndSurvivesRespawnApply() {
        PlayerMock p = join("Alex");
        double base = p.getAttribute(Attribute.MAX_HEALTH).getValue();
        grant(p, 5);
        spend(p, "survival", "vitality");
        spend(p, "survival", "vitality");
        assertEquals(base + 4.0, p.getAttribute(Attribute.MAX_HEALTH).getValue(), 0.001);
        service.applyAll(p);
        assertEquals(base + 4.0, p.getAttribute(Attribute.MAX_HEALTH).getValue(), 0.001, "applying twice must not stack");
    }

    @Test
    void respecRefundsEverythingAndRemovesEffects() {
        PlayerMock p = join("Alex");
        double base = p.getAttribute(Attribute.MAX_HEALTH).getValue();
        grant(p, 6);
        spend(p, "survival", "vitality");
        spend(p, "survival", "vitality");
        spend(p, "survival", "toughness");
        assertEquals(2, service.points(p.getUniqueId(), "talent"));
        assertEquals(TalentService.RespecOutcome.OK, respec(p, "survival", false));
        assertEquals(6, service.points(p.getUniqueId(), "talent"));
        assertEquals(0, service.rank(p.getUniqueId(), "survival", "vitality"));
        assertEquals(base, p.getAttribute(Attribute.MAX_HEALTH).getValue(), 0.001);
        assertEquals(TalentService.RespecOutcome.NOTHING, respec(p, "survival", false));
    }

    @Test
    void respecIsPersistedNotJustCached() {
        PlayerMock p = join("Alex");
        grant(p, 3);
        spend(p, "survival", "vitality");
        respec(p, "survival", false);
        service.unload(p.getUniqueId());
        service.load(p);
        settle();
        assertEquals(3, service.points(p.getUniqueId(), "talent"));
        assertEquals(0, service.rank(p.getUniqueId(), "survival", "vitality"));
    }

    @Test
    void ranksComeBackAfterRejoin() {
        PlayerMock p = join("Alex");
        grant(p, 3);
        spend(p, "survival", "swift");
        service.unload(p.getUniqueId());
        assertFalse(service.loaded(p.getUniqueId()));
        service.load(p);
        settle();
        assertEquals(1, service.rank(p.getUniqueId(), "survival", "swift"));
        assertEquals(2, service.points(p.getUniqueId(), "talent"));
    }

    @Test
    void secondRespecWaitsForTheCooldownUnlessStaff() {
        PlayerMock p = join("Alex");
        plugin.settingsFile().set("respec.free-uses", 0);
        plugin.settingsFile().set("respec.cost", 0);
        service.update(TalentSettings.from(plugin.settingsFile()));
        grant(p, 4);
        spend(p, "survival", "vitality");
        assertEquals(TalentService.RespecOutcome.OK, respec(p, "survival", false));
        spend(p, "survival", "vitality");
        assertEquals(TalentService.RespecOutcome.COOLDOWN, respec(p, "survival", false));
        assertEquals(1, service.rank(p.getUniqueId(), "survival", "vitality"));
        assertEquals(TalentService.RespecOutcome.OK, respec(p, "survival", true));
    }

    @Test
    void concurrentSpendsNeverOverspend() {
        PlayerMock p = join("Alex");
        grant(p, 2);
        List<CompletableFuture<TalentService.SpendOutcome>> all = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            all.add(service.spend(p, "survival", "vitality"));
        }
        settle();
        long ok = all.stream().map(CompletableFuture::join).filter(r -> r == TalentService.SpendOutcome.OK).count();
        assertTrue(ok <= 2, "bought " + ok);
        int rank = service.rank(p.getUniqueId(), "survival", "vitality");
        assertEquals(ok, rank);
        assertEquals(2 - rank, service.points(p.getUniqueId(), "talent"));
    }

    @Test
    void negativeGrantNeverGoesBelowZero() {
        PlayerMock p = join("Alex");
        grant(p, 2);
        assertEquals(0, grant(p, -10));
    }

    @Test
    void otherPluginsAddTreesAndEffectTypes() {
        PlayerMock p = join("Alex");
        AtomicInteger applied = new AtomicInteger();
        AtomicInteger removed = new AtomicInteger();
        assertTrue(service.registerEffect(plugin, "demo:glow", new EffectHandler() {
            @Override
            public void apply(org.bukkit.entity.Player player, Tree tree, Tree.Node node, Tree.Effect effect, int rank, boolean fresh) {
                applied.addAndGet(rank);
            }

            @Override
            public void remove(org.bukkit.entity.Player player, Tree tree, Tree.Node node, Tree.Effect effect) {
                removed.incrementAndGet();
            }
        }));
        Tree t = new Tree("demo", "Demo", Material.STONE, "talent", List.of(node("g", 1, 1, 1, 2, List.of(), List.of(new Tree.Effect("demo:glow", Map.of())))), plugin);
        assertTrue(service.registerTree(plugin, t));
        grant(p, 3);
        assertEquals(TalentService.SpendOutcome.OK, spend(p, "demo", "g"));
        assertEquals(1, applied.get());
        assertEquals(TalentService.RespecOutcome.OK, respec(p, "demo", true));
        assertEquals(1, removed.get());
    }

    @Test
    void invalidEffectTypeNameIsRefused() {
        assertFalse(service.registerEffect(plugin, "glow", new EffectHandler() {
            @Override
            public void apply(org.bukkit.entity.Player p, Tree t, Tree.Node n, Tree.Effect e, int r, boolean f) {
            }

            @Override
            public void remove(org.bukkit.entity.Player p, Tree t, Tree.Node n, Tree.Effect e) {
            }
        }));
    }

    @Test
    void menusOpenAndShowNodes() {
        PlayerMock p = join("Alex");
        grant(p, 2);
        new TreesMenu(plugin).open(p);
        assertNotNull(p.getOpenInventory());
        new TreeMenu(plugin, service.tree("survival").orElseThrow(), null).open(p);
        var inv = p.getOpenInventory().getTopInventory();
        assertNotNull(inv);
        assertEquals(Material.GOLDEN_APPLE, inv.getItem(11).getType(), "vitality sits at row 1 col 3");
        assertEquals(Material.BARRIER, inv.getItem(20).getType(), "toughness is locked at first");
    }

    @Test
    void commandsGrantAndSpend() {
        PlayerMock admin = server.addPlayer("Admin");
        admin.addAttachment(plugin, "nexustalents.admin", true);
        PlayerMock p = join("Alex");
        server.dispatchCommand(admin, "talents grant Alex 2");
        settle();
        assertEquals(2, service.points(p.getUniqueId(), "talent"));
        p.performCommand("talents spend survival swift");
        settle();
        assertEquals(1, service.rank(p.getUniqueId(), "survival", "swift"));
    }

    @Test
    void potionEffectApplies() {
        PlayerMock p = join("Alex");
        grant(p, 10);
        spend(p, "survival", "swift");
        spend(p, "survival", "night-eyes");
        assertNotNull(p.getPotionEffect(PotionEffectType.NIGHT_VISION));
        respec(p, "survival", true);
        assertNull(p.getPotionEffect(PotionEffectType.NIGHT_VISION));
    }
}
