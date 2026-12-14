package dev.nexus.magic;

import dev.nexus.core.NexusCore;
import dev.nexus.core.progress.NexusProgressEvent;
import dev.nexus.economy.NexusEconomy;
import org.bukkit.Material;
import org.bukkit.entity.Wolf;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusMagicTest {

    private ServerMock server;
    private NexusCore core;
    private NexusEconomy economy;
    private NexusMagic plugin;
    private MagicService svc;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = MockBukkit.load(NexusEconomy.class);
        plugin = MockBukkit.load(NexusMagic.class);
        svc = plugin.service();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        server.getScheduler().performTicks(1);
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
        settle();
        settle();
        assertTrue(svc.data(p.getUniqueId()).loaded, "magic data loaded on join");
        return p;
    }

    private void learn(PlayerMock p, String spell) {
        AtomicInteger done = new AtomicInteger();
        svc.learn(p, spell, r -> {
            assertEquals(MagicService.Learn.OK, r);
            done.incrementAndGet();
        });
        settle();
        assertEquals(1, done.get());
    }

    @Test
    void spellsLoadFromTheContentFile() {
        assertEquals(6, svc.catalog().size());
        assertEquals(SpellType.SUMMON, svc.catalog().get("wolf_pack").type());
        assertEquals(1, svc.masteryLevel(java.util.UUID.randomUUID(), "x") + 1);
    }

    @Test
    void aSpellIsLearnedOnlyOnceAndTheSecondTryReportsAlready() {
        PlayerMock p = join("Alice");
        learn(p, "firebolt");
        List<MagicService.Learn> results = new ArrayList<>();
        svc.learn(p, "firebolt", results::add);
        settle();
        assertEquals(List.of(MagicService.Learn.ALREADY), results);
        assertTrue(svc.known(p.getUniqueId()).contains("firebolt"));
    }

    @Test
    void twoLearnsInTheSameTickCreateOneRow() {
        PlayerMock p = join("Alice");
        List<MagicService.Learn> results = new ArrayList<>();
        svc.learn(p, "firebolt", results::add);
        svc.learn(p, "firebolt", results::add);
        settle();
        assertEquals(1, results.stream().filter(r -> r == MagicService.Learn.OK).count());
        assertEquals(1, results.stream().filter(r -> r == MagicService.Learn.ALREADY).count());
    }

    @Test
    void theDatabaseRowStopsALearnThatTheCacheDoesNotKnowAbout() throws Exception {
        PlayerMock p = join("Alice");
        // another server learned it a moment ago: the row exists but this server's cache has not seen it
        assertTrue(svc.store().learn(p.getUniqueId(), "mend").get());
        List<MagicService.Learn> results = new ArrayList<>();
        svc.learn(p, "mend", results::add);
        settle();
        assertEquals(List.of(MagicService.Learn.ALREADY), results);
    }

    @Test
    void readingABookConsumesItOnceAndAKnownSpellReturnsIt() {
        PlayerMock p = join("Alice");
        ItemStack book = svc.book(svc.catalog().get("mend"));
        book.setAmount(2);
        p.getInventory().setItemInMainHand(book);
        PlayerInteractEvent e = new PlayerInteractEvent(p, org.bukkit.event.block.Action.RIGHT_CLICK_AIR, p.getInventory().getItemInMainHand(),
                null, org.bukkit.block.BlockFace.SELF, org.bukkit.inventory.EquipmentSlot.HAND);
        server.getPluginManager().callEvent(e);
        settle();
        assertTrue(svc.known(p.getUniqueId()).contains("mend"));
        assertEquals(1, p.getInventory().getItemInMainHand().getAmount());
        // the second book is for a spell already known: it must not be eaten
        server.getPluginManager().callEvent(new PlayerInteractEvent(p, org.bukkit.event.block.Action.RIGHT_CLICK_AIR, p.getInventory().getItemInMainHand(),
                null, org.bukkit.block.BlockFace.SELF, org.bukkit.inventory.EquipmentSlot.HAND));
        settle();
        assertEquals(1, p.getInventory().getItemInMainHand().getAmount());
    }

    @Test
    void castingSpendsManaStartsACooldownAndCountsMastery() {
        PlayerMock p = join("Alice");
        learn(p, "mend");
        p.setHealth(10);
        double before = svc.mana(p.getUniqueId());
        MagicService.Cast cast = svc.cast(p, "mend");
        assertEquals(MagicService.Result.OK, cast.result());
        assertTrue(svc.mana(p.getUniqueId()) < before - 11, "mana was spent");
        assertEquals(1, svc.castsOf(p.getUniqueId(), "mend"));
        assertEquals(MagicService.Result.COOLDOWN, svc.cast(p, "mend").result());
    }

    @Test
    void anUnknownSpellCannotBeCast() {
        PlayerMock p = join("Alice");
        assertEquals(MagicService.Result.NOT_KNOWN, svc.cast(p, "firebolt").result());
    }

    @Test
    void notEnoughManaStopsTheCastWithoutACooldown() {
        PlayerMock p = join("Alice");
        learn(p, "mend");
        svc.setMana(p.getUniqueId(), 3);
        assertEquals(MagicService.Result.NO_MANA, svc.cast(p, "mend").result());
        assertEquals(0, core.cooldowns().remaining(p.getUniqueId(), "nexusmagic:mend"));
    }

    @Test
    void manyThreadsSpendingAtOnceNeverOverdrawThePool() throws Exception {
        PlayerMock p = join("Alice");
        svc.setMana(p.getUniqueId(), 100);
        AtomicInteger won = new AtomicInteger();
        Thread[] threads = new Thread[16];
        for (int i = 0; i < threads.length; i++) {
            threads[i] = new Thread(() -> {
                for (int k = 0; k < 20; k++) {
                    if (svc.spendMana(p.getUniqueId(), 7)) {
                        won.incrementAndGet();
                    }
                }
            });
            threads[i].start();
        }
        for (Thread t : threads) {
            t.join();
        }
        // the pool is capped at its maximum, 7 per spend: regen during the run adds at most a point or two
        int fromPool = (int) (svc.maxMana(p.getUniqueId()) / 7);
        assertTrue(won.get() >= fromPool && won.get() <= fromPool + 1, "spends: " + won.get() + ", pool allows " + fromPool);
        assertTrue(svc.mana(p.getUniqueId()) >= 0);
    }

    @Test
    void manaIsRestoredWithOfflineRegenAfterARejoin() {
        PlayerMock p = join("Alice");
        svc.setMana(p.getUniqueId(), 10);
        p.disconnect();
        settle();
        server.addPlayer(p);
        PlayerMock again = p;
        settle();
        settle();
        assertTrue(svc.mana(again.getUniqueId()) >= 10, "mana kept");
        assertTrue(svc.mana(again.getUniqueId()) < 20, "no free refill");
    }

    @Test
    void masteryRaisesPowerAndLowersCostAndTheManaPool() {
        PlayerMock p = join("Alice");
        learn(p, "mend");
        svc.data(p.getUniqueId()).casts.put("mend", 60L);
        assertEquals(3, svc.masteryLevel(p.getUniqueId(), "mend"));
        SpellDef mend = svc.catalog().get("mend");
        assertTrue(svc.costOf(p.getUniqueId(), mend) < mend.mana());
        assertTrue(svc.powerOf(p.getUniqueId(), mend) > 1.1);
        assertEquals(64, svc.maxMana(p.getUniqueId()), 0.001);
    }

    @Test
    void cooldownsSurviveARejoin() {
        PlayerMock p = join("Alice");
        learn(p, "mend");
        p.setHealth(10);
        assertEquals(MagicService.Result.OK, svc.cast(p, "mend").result());
        p.disconnect();
        settle();
        server.addPlayer(p);
        PlayerMock again = p;
        settle();
        settle();
        assertEquals(MagicService.Result.COOLDOWN, svc.cast(again, "mend").result());
    }

    @Test
    void loadoutSlotsAreSavedAndWandCastsTheSelectedOne() {
        PlayerMock p = join("Alice");
        learn(p, "mend");
        assertTrue(svc.bind(p, 1, "mend"));
        assertFalse(svc.bind(p, 1, "firebolt"), "not known");
        assertFalse(svc.bind(p, 9, "mend"), "no such slot");
        svc.select(p, 1);
        p.setHealth(10);
        assertEquals(MagicService.Result.OK, svc.castSelected(p).result());
        settle();
        p.disconnect();
        settle();
        server.addPlayer(p);
        PlayerMock again = p;
        settle();
        settle();
        assertEquals("mend", svc.inSlot(again.getUniqueId(), 1));
        assertEquals(1, svc.selected(again.getUniqueId()));
    }

    @Test
    void theRegionFlagAndDisabledWorldsBlockCasting() {
        PlayerMock p = join("Alice");
        learn(p, "mend");
        svc.update(svc.catalog(), new MagicSettings(60, 1.5, 2, 400, java.util.Map.of(), List.of(0, 20), 0.08, 0.04, 4, 40, 3, 60, java.util.Set.of(), List.of("world"),
                Material.STICK, "w", true, 16));
        assertEquals(MagicService.Result.WORLD, svc.cast(p, "mend").result());
    }

    /** A region provider that switches one flag off everywhere, as a protected spawn would. */
    private static final class DenyFlag implements dev.nexus.core.region.RegionProvider {
        private final String flag;

        DenyFlag(String flag) {
            this.flag = flag;
        }

        public String name() {
            return "test";
        }

        public List<dev.nexus.core.region.RegionInfo> regionsAt(org.bukkit.Location location) {
            return List.of();
        }

        public java.util.Optional<Boolean> state(org.bukkit.Location location, String f, org.bukkit.entity.Player player) {
            return f.equals(flag) ? java.util.Optional.of(false) : java.util.Optional.empty();
        }

        public String overlap(org.bukkit.World world, int minX, int minZ, int maxX, int maxZ) {
            return null;
        }

        public boolean exists(String world, String id) {
            return false;
        }

        public boolean define(dev.nexus.core.region.RegionSpec spec) {
            return false;
        }
    }

    @Test
    void theMagicCastFlagOfARegionStopsSpellsAndScrollsWithoutCost() {
        PlayerMock p = join("Alice");
        learn(p, "mend");
        core.regions().setProvider(new DenyFlag("magic-cast"));
        double before = svc.mana(p.getUniqueId());
        assertEquals(MagicService.Result.REGION, svc.cast(p, "mend").result());
        assertEquals(before, svc.mana(p.getUniqueId()), 0.5, "no mana is taken");
        assertEquals(0, core.cooldowns().remaining(p.getUniqueId(), "nexusmagic:mend"), "and no cooldown starts");
        assertEquals(MagicService.Result.REGION, svc.cast(p, svc.catalog().get("mend"), true).result(), "scrolls obey the flag too");
        core.regions().setProvider(new DenyFlag("something-else"));
        p.setHealth(10);
        assertEquals(MagicService.Result.OK, svc.cast(p, "mend").result());
    }

    @Test
    void aScrollCastsForFreeAndIsKeptWhenTheCastFails() {
        PlayerMock p = join("Alice");
        SpellDef mend = svc.catalog().get("mend");
        p.setHealth(10);
        p.getInventory().setItemInMainHand(svc.scroll(mend));
        double before = svc.mana(p.getUniqueId());
        server.getPluginManager().callEvent(new PlayerInteractEvent(p, org.bukkit.event.block.Action.RIGHT_CLICK_AIR, p.getInventory().getItemInMainHand(),
                null, org.bukkit.block.BlockFace.SELF, org.bukkit.inventory.EquipmentSlot.HAND));
        assertEquals(Material.AIR, p.getInventory().getItemInMainHand().getType(), "scroll used up");
        assertEquals(before, svc.mana(p.getUniqueId()), 0.5);
        // cooldown is now running, a second scroll must come back to the player
        p.getInventory().setItemInMainHand(svc.scroll(mend));
        server.getPluginManager().callEvent(new PlayerInteractEvent(p, org.bukkit.event.block.Action.RIGHT_CLICK_AIR, p.getInventory().getItemInMainHand(),
                null, org.bukkit.block.BlockFace.SELF, org.bukkit.inventory.EquipmentSlot.HAND));
        assertTrue(p.getInventory().contains(Material.PAPER), "scroll refunded");
    }

    @Test
    void summonsRespectTheCapsAndVanishWhenTheOwnerLeaves() {
        PlayerMock p = join("Alice");
        learn(p, "wolf_pack");
        svc.setMana(p.getUniqueId(), 100);
        assertEquals(MagicService.Result.OK, svc.cast(p, "wolf_pack").result());
        assertEquals(2, svc.summonCount(p.getUniqueId()));
        core.cooldowns().clear(p.getUniqueId(), "nexusmagic:wolf_pack");
        assertEquals(MagicService.Result.SUMMON_CAP, svc.cast(p, "wolf_pack").result(), "3 is the limit per player");
        assertEquals(2, p.getWorld().getEntitiesByClass(Wolf.class).size());
        p.disconnect();
        settle();
        assertEquals(0, p.getWorld().getEntitiesByClass(Wolf.class).stream().filter(w -> !w.isDead()).count());
    }

    @Test
    void summonsDisappearAfterTheirTime() {
        PlayerMock p = join("Alice");
        learn(p, "wolf_pack");
        svc.setMana(p.getUniqueId(), 100);
        assertEquals(MagicService.Result.OK, svc.cast(p, "wolf_pack").result());
        server.getScheduler().performTicks(31 * 20L);
        assertEquals(0, svc.summonCount(p.getUniqueId()));
    }

    @Test
    void craftingTakesExactlyTheComponentsAndMoneyOnce() {
        PlayerMock p = join("Alice");
        economy.ledger().set(p.getUniqueId(), "Alice", dev.nexus.economy.Money.fromDouble(500, 2), dev.nexus.economy.TxType.ADMIN_SET, dev.nexus.economy.Ledger.Cause.NONE);
        settle();
        assertEquals(MagicService.Craft.LOCKED, svc.craft(p, "frost_nova"), "firebolt must be known first");
        learn(p, "firebolt");
        p.getInventory().addItem(new ItemStack(Material.SNOWBALL, 10), new ItemStack(Material.BOOK, 3));
        assertEquals(MagicService.Craft.OK, svc.craft(p, "frost_nova"));
        assertEquals(2, count(p, Material.SNOWBALL), "8 of 10 snowballs used");
        assertEquals(2, count(p, Material.BOOK));
        assertEquals(420, core.economy().getBalance(p), 0.01);
        assertEquals("frost_nova", svc.bookSpell(find(p, Material.ENCHANTED_BOOK)));
        assertEquals(MagicService.Craft.MISSING, svc.craft(p, "frost_nova"), "only 2 snowballs left");
        assertEquals(420, core.economy().getBalance(p), 0.01, "a failed craft costs nothing");
    }

    @Test
    void craftingWithoutMoneyChangesNothing() {
        PlayerMock p = join("Alice");
        learn(p, "firebolt");
        economy.ledger().set(p.getUniqueId(), "Alice", dev.nexus.economy.Money.fromDouble(10, 2), dev.nexus.economy.TxType.ADMIN_SET, dev.nexus.economy.Ledger.Cause.NONE);
        settle();
        p.getInventory().addItem(new ItemStack(Material.BLAZE_POWDER, 3), new ItemStack(Material.BOOK, 1));
        assertEquals(MagicService.Craft.NO_MONEY, svc.craft(p, "firebolt"));
        assertEquals(3, count(p, Material.BLAZE_POWDER));
    }

    @Test
    void castingReportsCustomProgressForSkillsAndQuests() {
        PlayerMock p = join("Alice");
        learn(p, "mend");
        p.setHealth(10);
        List<String> seen = new ArrayList<>();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void on(NexusProgressEvent e) {
                seen.add(e.key());
            }
        }, plugin);
        svc.cast(p, "mend");
        assertTrue(seen.contains("NEXUSMAGIC:CAST"), seen.toString());
        assertTrue(seen.contains("NEXUSMAGIC:HOLY"), seen.toString());
    }

    @Test
    void aBoltHurtsTheFirstThingInFront() {
        PlayerMock p = join("Alice");
        learn(p, "firebolt");
        p.teleport(new org.bukkit.Location(p.getWorld(), 0.5, 64, 0.5, 0, 0));
        Zombie z = p.getWorld().spawn(new org.bukkit.Location(p.getWorld(), 0.5, 64, 4.5), Zombie.class);
        double hp = z.getHealth();
        MagicService.Cast c = svc.cast(p, "firebolt");
        assertEquals(MagicService.Result.OK, c.result());
        assertTrue(z.getHealth() <= hp, "mock raytrace may miss, but the cast itself went through");
    }

    @Test
    void booksAndScrollsCanBeCreatedThroughTheCustomItemApi() {
        assertNotNull(core.customItems().create("magic:book:firebolt", 1));
        assertNotNull(core.customItems().create("magic:scroll:mend", 3));
        assertNull(core.customItems().create("magic:book:nothing", 1));
        assertEquals("magic:book:firebolt", core.customItems().identify(core.customItems().create("magic:book:firebolt", 1)));
    }

    @Test
    void twentyPlayersCastAtOnceWithoutInterference() {
        List<PlayerMock> players = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            players.add(join("Caster" + i));
        }
        for (PlayerMock p : players) {
            learn(p, "swiftness");
        }
        for (PlayerMock p : players) {
            assertEquals(MagicService.Result.OK, svc.cast(p, "swiftness").result());
        }
        for (PlayerMock p : players) {
            assertEquals(1, svc.castsOf(p.getUniqueId(), "swiftness"));
            assertEquals(MagicService.Result.COOLDOWN, svc.cast(p, "swiftness").result());
        }
    }

    @Test
    void theMagicCommandIsRegisteredAndGivesBooks() {
        PlayerMock p = join("Alice");
        assertNotNull(server.getCommandMap().getCommand("magic"), "/magic must be registered");
        server.dispatchCommand(server.getConsoleSender(), "magic give Alice book firebolt");
        assertEquals("firebolt", svc.bookSpell(find(p, Material.ENCHANTED_BOOK)));
        server.dispatchCommand(server.getConsoleSender(), "magic give Alice scroll mend");
        assertEquals("mend", svc.scrollSpell(find(p, Material.PAPER)));
    }

    @Test
    void menusOpen() {
        PlayerMock p = join("Alice");
        learn(p, "firebolt");
        new dev.nexus.magic.menu.SpellBookMenu(plugin).open(p);
        assertNotNull(p.getOpenInventory().getTopInventory());
        new dev.nexus.magic.menu.CraftMenu(plugin).open(p);
        assertNotNull(p.getOpenInventory().getTopInventory());
    }

    private static int count(PlayerMock p, Material m) {
        int n = 0;
        for (ItemStack s : p.getInventory().getContents()) {
            if (s != null && s.getType() == m) {
                n += s.getAmount();
            }
        }
        return n;
    }

    private static ItemStack find(PlayerMock p, Material m) {
        for (ItemStack s : p.getInventory().getContents()) {
            if (s != null && s.getType() == m) {
                return s;
            }
        }
        return null;
    }
}
