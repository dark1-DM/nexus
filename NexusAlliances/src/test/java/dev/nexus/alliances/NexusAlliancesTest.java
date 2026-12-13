package dev.nexus.alliances;

import dev.nexus.core.NexusCore;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.ClickType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusAlliancesTest {

    /** A tiny organisation kind for tests: each org has one leader and some members. */
    static final class FakeProvider implements OrgProvider {
        final Map<String, Set<UUID>> members = new LinkedHashMap<>();
        final Map<String, UUID> leaders = new HashMap<>();

        void org(String id, PlayerMock leader, PlayerMock... others) {
            Set<UUID> set = new LinkedHashSet<>();
            set.add(leader.getUniqueId());
            for (PlayerMock p : others) {
                set.add(p.getUniqueId());
            }
            members.put(id, set);
            leaders.put(id, leader.getUniqueId());
        }

        @Override
        public String kind() {
            return "fake";
        }

        @Override
        public Org ofPlayer(UUID player) {
            return members.entrySet().stream().filter(e -> e.getValue().contains(player)).map(e -> new Org("fake", e.getKey(), e.getKey())).findFirst().orElse(null);
        }

        @Override
        public Org byId(String id) {
            return members.containsKey(id) ? new Org("fake", id, id) : null;
        }

        @Override
        public List<Org> all() {
            return members.keySet().stream().map(k -> new Org("fake", k, k)).toList();
        }

        @Override
        public boolean canManage(UUID player, Org org) {
            return player.equals(leaders.get(org.id()));
        }

        @Override
        public Collection<UUID> members(Org org) {
            return members.getOrDefault(org.id(), Set.of());
        }
    }

    private ServerMock server;
    private NexusCore core;
    private NexusAlliances plugin;
    private AllianceService svc;
    private FakeProvider fake;
    private PlayerMock ann, ben, cat, dan;
    private Org red, blue, green;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusAlliances.class);
        svc = plugin.service();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        server.getScheduler().performTicks(1);
        ann = join("Ann");
        ben = join("Ben");
        cat = join("Cat");
        dan = join("Dan");
        fake = new FakeProvider();
        fake.org("Red", ann, dan);
        fake.org("Blue", ben);
        fake.org("Green", cat);
        svc.registerProvider(fake);
        red = svc.resolve("fake:Red");
        blue = svc.resolve("fake:Blue");
        green = svc.resolve("fake:Green");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000));
        server.getScheduler().performTicks(3);
    }

    private PlayerMock join(String name) {
        PlayerMock p = server.addPlayer(name);
        settle();
        return p;
    }

    @Test
    void anAllianceNeedsBothSides() {
        assertEquals(Result.REQUEST_SENT, svc.propose(ann.getUniqueId(), red, blue));
        assertEquals(Relation.NEUTRAL, svc.relation(red, blue), "not allied before the answer");
        assertEquals(Result.ALREADY_SENT, svc.propose(ann.getUniqueId(), red, blue));
        assertEquals(Result.NO_PERMISSION, svc.accept(dan.getUniqueId(), blue, red), "a non-leader cannot answer");
        assertEquals(Result.NO_PERMISSION, svc.accept(ann.getUniqueId(), blue, red), "the sender cannot accept for the other side");
        assertEquals(Result.ALLIED, svc.accept(ben.getUniqueId(), blue, red));
        assertEquals(Relation.ALLIED, svc.relation(blue, red));
        assertTrue(svc.allied(ann.getUniqueId(), ben.getUniqueId()));
        assertTrue(svc.allied(dan.getUniqueId(), ben.getUniqueId()), "all members count");
        assertFalse(svc.allied(ann.getUniqueId(), cat.getUniqueId()));
        assertTrue(svc.incoming(blue).isEmpty(), "request consumed");
    }

    @Test
    void crossRequestsMakeTheAllianceAtOnce() {
        svc.propose(ann.getUniqueId(), red, blue);
        assertEquals(Result.ALLIED, svc.propose(ben.getUniqueId(), blue, red));
    }

    @Test
    void denyingAndWithdrawing() {
        svc.propose(ann.getUniqueId(), red, blue);
        assertEquals(Result.DENIED, svc.deny(ben.getUniqueId(), blue, red));
        assertEquals(Result.NO_REQUEST, svc.accept(ben.getUniqueId(), blue, red));
        svc.propose(ann.getUniqueId(), red, blue);
        assertEquals(Result.DENIED, svc.withdraw(ann.getUniqueId(), red, blue));
        assertTrue(svc.incoming(blue).isEmpty());
    }

    @Test
    void theAllyLimitIsEnforced() {
        // max-allies is 3 in the default config; make the limit 1 for this test.
        svc.update(new AllianceService.Settings(1, 3_600_000L, 3_600_000L, 0, true));
        svc.propose(ann.getUniqueId(), red, blue);
        svc.accept(ben.getUniqueId(), blue, red);
        assertEquals(Result.TOO_MANY_ALLIES, svc.propose(cat.getUniqueId(), green, red));
        assertEquals(Result.TOO_MANY_ALLIES, svc.propose(ann.getUniqueId(), red, green));
    }

    @Test
    void breakingAnAllianceWorksFromEitherSide() {
        svc.propose(ann.getUniqueId(), red, blue);
        svc.accept(ben.getUniqueId(), blue, red);
        assertEquals(Result.NO_PERMISSION, svc.breakAlliance(dan.getUniqueId(), red, blue));
        assertEquals(Result.ALLIANCE_ENDED, svc.breakAlliance(ben.getUniqueId(), blue, red));
        assertEquals(Relation.NEUTRAL, svc.relation(red, blue));
        assertEquals(Result.NOT_ALLIED, svc.breakAlliance(ben.getUniqueId(), blue, red));
    }

    @Test
    void warAndTruce() {
        svc.update(new AllianceService.Settings(3, 3_600_000L, 3_600_000L, 0, true));
        assertEquals(Result.WAR_DECLARED, svc.declareWar(ann.getUniqueId(), red, blue));
        assertEquals(Result.ALREADY_AT_WAR, svc.declareWar(ben.getUniqueId(), blue, red));
        assertEquals(Result.ALREADY_AT_WAR, svc.propose(ann.getUniqueId(), red, blue), "no alliance during a war");
        assertTrue(svc.atWar(dan.getUniqueId(), ben.getUniqueId()));
        assertEquals(Result.TRUCE_OFFERED, svc.offerTruce(ann.getUniqueId(), red, blue));
        assertEquals(Relation.WAR, svc.relation(red, blue));
        assertEquals(Result.TRUCE_SIGNED, svc.acceptTruce(ben.getUniqueId(), blue, red));
        assertEquals(Relation.TRUCE, svc.relation(red, blue));
        assertEquals(Result.UNDER_TRUCE, svc.declareWar(ann.getUniqueId(), red, blue), "no war during a truce");
        assertFalse(svc.atWar(ann.getUniqueId(), ben.getUniqueId()));
    }

    @Test
    void aTruceOnlyAfterTheWarLastedLongEnough() {
        svc.update(new AllianceService.Settings(3, 3_600_000L, 3_600_000L, 3_600_000L, true));
        svc.declareWar(ann.getUniqueId(), red, blue);
        assertEquals(Result.WAR_COOLDOWN, svc.offerTruce(ann.getUniqueId(), red, blue));
    }

    @Test
    void aTruceEndsOnItsOwn() throws Exception {
        svc.update(new AllianceService.Settings(3, 3_600_000L, 150L, 0, true));
        svc.declareWar(ann.getUniqueId(), red, blue);
        svc.offerTruce(ann.getUniqueId(), red, blue);
        svc.acceptTruce(ben.getUniqueId(), blue, red);
        assertEquals(Relation.TRUCE, svc.relation(red, blue));
        Thread.sleep(250);
        svc.tick();
        assertEquals(Relation.NEUTRAL, svc.relation(red, blue));
        assertEquals(Result.WAR_DECLARED, svc.declareWar(ben.getUniqueId(), blue, red), "free to fight again after the truce");
    }

    @Test
    void requestsExpire() throws Exception {
        svc.update(new AllianceService.Settings(3, 100L, 3_600_000L, 0, true));
        svc.propose(ann.getUniqueId(), red, blue);
        Thread.sleep(200);
        assertTrue(svc.incoming(blue).isEmpty());
        assertEquals(Result.NO_REQUEST, svc.accept(ben.getUniqueId(), blue, red));
    }

    @Test
    void relationsSurviveARestart() throws Exception {
        svc.propose(ann.getUniqueId(), red, blue);
        svc.accept(ben.getUniqueId(), blue, red);
        svc.declareWar(ben.getUniqueId(), blue, green);
        svc.propose(cat.getUniqueId(), green, red);
        settle();
        AllianceService fresh = new AllianceService(new AllianceStore(core.database()), svc.settings());
        fresh.registerProvider(fake);
        fresh.load();
        assertEquals(Relation.ALLIED, fresh.relation(red, blue));
        assertEquals(Relation.WAR, fresh.relation(green, blue));
        assertEquals(1, fresh.incoming(red).size(), "open request is restored");
    }

    @Test
    void aDisbandedOrganisationLeavesNoTrace() {
        svc.propose(ann.getUniqueId(), red, blue);
        svc.accept(ben.getUniqueId(), blue, red);
        svc.orgRemoved(blue);
        assertEquals(Relation.NEUTRAL, svc.relation(red, blue));
        assertTrue(svc.related(red, Relation.ALLIED).isEmpty());
    }

    @Test
    void alliesCannotHurtEachOtherButEnemiesCan() {
        svc.propose(ann.getUniqueId(), red, blue);
        svc.accept(ben.getUniqueId(), blue, red);
        svc.declareWar(ann.getUniqueId(), red, green);
        var hit = new EntityDamageByEntityEvent(ann, ben, EntityDamageEvent.DamageCause.ENTITY_ATTACK, org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.PLAYER_ATTACK).build(), 4.0);
        plugin.onDamage(hit);
        assertTrue(hit.isCancelled(), "allies are protected");
        var foe = new EntityDamageByEntityEvent(ann, cat, EntityDamageEvent.DamageCause.ENTITY_ATTACK, org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.PLAYER_ATTACK).build(), 4.0);
        plugin.onDamage(foe);
        assertFalse(foe.isCancelled(), "enemies can fight");
    }

    @Test
    void relationEventsAreFired() {
        List<RelationEventRecord> seen = new ArrayList<>();
        server.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void on(dev.nexus.alliances.event.RelationChangedEvent e) {
                seen.add(new RelationEventRecord(e.before(), e.after()));
            }
        }, plugin);
        svc.propose(ann.getUniqueId(), red, blue);
        svc.accept(ben.getUniqueId(), blue, red);
        svc.breakAlliance(ann.getUniqueId(), red, blue);
        assertEquals(List.of(new RelationEventRecord(Relation.NEUTRAL, Relation.ALLIED), new RelationEventRecord(Relation.ALLIED, Relation.NEUTRAL)), seen);
    }

    record RelationEventRecord(Relation before, Relation after) {
    }

    // ------------------------------------------------------------------ menus

    private String title(PlayerMock p) {
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(p.getOpenInventory().title());
    }

    private int slotOf(PlayerMock p, org.bukkit.Material m) {
        var inv = p.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if (inv.getItem(i) != null && inv.getItem(i).getType() == m) {
                return i;
            }
        }
        return -1;
    }

    private void click(PlayerMock p, int slot) {
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, slot);
        settle();
    }

    @Test
    void theMenuFlowFromEmptyToWarAndBack() {
        ann.performCommand("alliance");
        settle();
        assertTrue(title(ann).contains("DIPLOMACY"), title(ann));
        assertTrue(slotOf(ann, org.bukkit.Material.STRUCTURE_VOID) >= 0, "empty state shown");
        click(ann, slotOf(ann, org.bukkit.Material.EMERALD));
        assertTrue(title(ann).contains("PICK"), title(ann));
        // The picker lists the other two organisations as banners; choose the first.
        int first = slotOf(ann, org.bukkit.Material.WHITE_BANNER);
        assertTrue(first >= 0);
        click(ann, first);
        assertTrue(title(ann).contains("RELATION"), title(ann));
        // 'ask for an alliance' is the lime dye.
        click(ann, slotOf(ann, org.bukkit.Material.LIME_DYE));
        assertEquals(1, svc.outgoing(red).size(), "alliance request sent from the menu");
        // Withdraw it again via the paper button.
        click(ann, slotOf(ann, org.bukkit.Material.PAPER));
        assertEquals(0, svc.outgoing(red).size());
        // War needs a confirmation.
        int sword = slotOf(ann, org.bukkit.Material.IRON_SWORD);
        click(ann, sword);
        assertInstanceOf(dev.nexus.menus.ConfirmMenu.class, ann.getOpenInventory().getTopInventory().getHolder(), "war asks for confirmation");
        assertTrue(svc.related(red, Relation.WAR).isEmpty(), "war is not declared before confirming");
        // Cancel goes back to the relation menu, nothing changed.
        click(ann, slotOf(ann, org.bukkit.Material.RED_STAINED_GLASS_PANE));
        assertTrue(title(ann).contains("RELATION"), title(ann));
        assertTrue(svc.related(red, Relation.WAR).isEmpty());
        click(ann, slotOf(ann, org.bukkit.Material.IRON_SWORD));
        click(ann, slotOf(ann, org.bukkit.Material.LIME_STAINED_GLASS_PANE));
        assertEquals(1, svc.related(red, Relation.WAR).size(), "war declared after confirming");
        assertTrue(title(ann).contains("RELATION"), "back on the relation menu: " + title(ann));
        // Now at war: the truce button is offered, the war button is gone.
        assertTrue(slotOf(ann, org.bukkit.Material.IRON_SWORD) < 0);
        // Back goes to the picker, close closes.
        click(ann, 3 * 9 + 4);
        assertTrue(title(ann).contains("PICK"), title(ann));
        ann.closeInventory();
    }

    @Test
    void aNonLeaderCannotChangeRelationsThroughTheMenu() {
        dan.performCommand("alliance");
        settle();
        click(dan, slotOf(dan, org.bukkit.Material.EMERALD));
        click(dan, slotOf(dan, org.bukkit.Material.WHITE_BANNER));
        int ally = slotOf(dan, org.bukkit.Material.LIME_DYE);
        if (ally >= 0) {
            click(dan, ally);
        }
        assertTrue(svc.outgoing(red).isEmpty(), "Dan is not a leader");
    }

    @Test
    void menuClicksCanNeverMoveOrStealItems() {
        ann.getInventory().addItem(new org.bukkit.inventory.ItemStack(org.bukkit.Material.DIAMOND, 3));
        ann.performCommand("alliance");
        settle();
        for (ClickType t : new ClickType[]{ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT, ClickType.DOUBLE_CLICK, ClickType.NUMBER_KEY, ClickType.DROP, ClickType.CONTROL_DROP, ClickType.MIDDLE, ClickType.RIGHT}) {
            for (int slot : new int[]{0, 4, 10, 12, 44, 45, 49, 53}) {
                ann.simulateInventoryClick(ann.getOpenInventory(), t, slot);
            }
            if (ann.getOpenInventory().getTopInventory().getSize() == 0 || !title(ann).contains("DIPLOMACY")) {
                ann.performCommand("alliance");
                settle();
            }
        }
        int diamonds = Arrays.stream(ann.getInventory().getContents()).filter(Objects::nonNull).filter(i -> i.getType() == org.bukkit.Material.DIAMOND).mapToInt(org.bukkit.inventory.ItemStack::getAmount).sum();
        assertEquals(3, diamonds, "own items untouched");
        for (var item : ann.getInventory().getContents()) {
            if (item != null) {
                assertEquals(org.bukkit.Material.DIAMOND, item.getType(), "no menu item reaches the inventory: " + item.getType());
            }
        }
    }
}
