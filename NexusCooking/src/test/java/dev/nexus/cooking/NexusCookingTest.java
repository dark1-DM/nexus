package dev.nexus.cooking;

import dev.nexus.core.NexusCore;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusCookingTest {

    private ServerMock server;
    private NexusCore core;
    private NexusCooking plugin;
    private CookingService service;
    private PlayerMock player;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusCooking.class);
        service = plugin.service();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        player = server.addPlayer("Ada");
        settle();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000));
        server.getScheduler().performTicks(3);
        assertTrue(core.database().awaitQueued(5000));
    }

    private Station station(Station.Kind kind, int x) {
        Block b = server.getWorld("world").getBlockAt(x, 64, 0);
        b.setType(service.settings().blocks().get(kind));
        BlockPlaceEvent ev = new BlockPlaceEvent(b, b.getState(), b.getRelative(BlockFace.DOWN), service.stationItem(kind, 1), player, true, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(ev);
        assertFalse(ev.isCancelled());
        Station s = service.stationAt(b);
        assertNotNull(s);
        return s;
    }

    private CookingService.Add put(Station s, Material m, int times) {
        CookingService.Add last = null;
        for (int i = 0; i < times; i++) {
            last = service.add(player, s, new ItemStack(m, 1));
        }
        return last;
    }

    private Station stew(int x) {
        Station s = station(Station.Kind.POT, x);
        put(s, Material.CARROT, 2);
        put(s, Material.POTATO, 2);
        assertEquals(CookingService.Add.STARTED, put(s, Material.COOKED_BEEF, 1));
        return s;
    }

    @Test
    void commandIsRegistered() {
        assertNotNull(server.getCommandMap().getCommand("cooking"));
    }

    @Test
    void shippedContentLoads() {
        assertEquals(5, service.dishes().size());
        assertEquals(5, service.recipes().size());
        assertEquals(2, service.books().size());
        assertTrue(service.recipes().get("hearty_stew").feast());
        assertEquals(Material.IRON_AXE, service.recipes().get("sliced_roots").tool());
    }

    @Test
    void stationRecipesAreKeptApart() {
        Station grill = station(Station.Kind.GRILL, 0);
        put(grill, Material.CARROT, 2);
        put(grill, Material.POTATO, 2);
        assertEquals(CookingService.Add.STARTED == put(grill, Material.COOKED_BEEF, 1) ? "started" : "no", "no", "the stew is a pot recipe");
        assertEquals(Station.State.IDLE, grill.state);
    }

    @Test
    void exactIngredientsStartTheCook() throws Exception {
        Station s = stew(2);
        assertEquals(Station.State.COOKING, s.state);
        assertEquals("hearty_stew", s.recipe);
        assertEquals(4, s.outputs);
        assertTrue(s.feast);
        assertTrue(service.store().discovered(player.getUniqueId()).contains("hearty_stew"));
    }

    @Test
    void feastGivesOnePortionPerCollectAndNoMore() {
        Station s = stew(4);
        assertNull(service.collect(player, s), "not ready");
        s.readyAt = System.currentTimeMillis() - 1;
        service.tick();
        assertEquals(Station.State.READY, s.state);
        PlayerMock other = server.addPlayer("Bob");
        ItemStack a = service.collect(player, s);
        ItemStack b = service.collect(other, s);
        ItemStack c = service.collect(player, s);
        ItemStack d = service.collect(other, s);
        assertNotNull(a);
        assertNotNull(b);
        assertNotNull(c);
        assertNotNull(d);
        assertEquals(1, a.getAmount());
        assertNull(service.collect(player, s), "four portions only");
        assertEquals(Station.State.IDLE, s.state);
        assertEquals(4, service.cooked());
        assertEquals(4, service.served());
    }

    @Test
    void feastRowCannotBeOverdrawnEvenWithAStaleCopy() throws Exception {
        Station s = stew(6);
        s.readyAt = System.currentTimeMillis() - 1;
        service.tick();
        assertTrue(service.store().takeOutputs(s.id, 4));
        assertFalse(service.store().takeOutputs(s.id, 1), "the database refuses once portions are gone");
    }

    @Test
    void normalRecipeHandsOutEveryPortionAtOnce() {
        Station s = station(Station.Kind.POT, 8);
        put(s, Material.SWEET_BERRIES, 2);
        put(s, Material.WHEAT, 1);
        assertEquals(CookingService.Add.STARTED, put(s, Material.SUGAR, 1));
        s.readyAt = System.currentTimeMillis() - 1;
        service.tick();
        ItemStack dish = service.collect(player, s);
        assertEquals(2, dish.getAmount());
        assertEquals("berry_porridge", service.dishOf(dish));
        assertEquals(Station.State.IDLE, s.state);
    }

    @Test
    void toolIsRequiredInTheOffHandAndWearsDown() {
        Station s = station(Station.Kind.BOARD, 10);
        put(s, Material.POTATO, 2);
        assertEquals(CookingService.Add.NO_TOOL, put(s, Material.CARROT, 1));
        assertEquals(2, s.contents.size(), "the carrot was not taken in");
        player.getInventory().setItemInOffHand(new ItemStack(Material.IRON_AXE));
        ItemStack carrot = new ItemStack(Material.CARROT, 1);
        assertEquals(CookingService.Add.STARTED, service.add(player, s, carrot));
        assertEquals(0, carrot.getAmount());
        var meta = (org.bukkit.inventory.meta.Damageable) player.getInventory().getItemInOffHand().getItemMeta();
        assertEquals(1, meta.getDamage());
    }

    @Test
    void returnedIngredientsComeBackOnce() {
        Station s = station(Station.Kind.POT, 12);
        put(s, Material.CARROT, 2);
        assertEquals(2, service.emptyStation(s).size());
        assertTrue(service.emptyStation(s).isEmpty());
    }

    @Test
    void cookbookTeachesOnceAndIsOnlyUsedWhenItTaughtSomething() throws Exception {
        ItemStack book = service.cookbook(service.books().get("farmers_primer"), 2);
        assertEquals(2, service.readBook(player, book));
        assertEquals(1, book.getAmount());
        assertEquals(0, service.readBook(player, book));
        assertEquals(1, book.getAmount(), "nothing new, so the book stays");
        assertTrue(service.store().discovered(player.getUniqueId()).contains("berry_porridge"));
        assertEquals(-1, service.readBook(player, new ItemStack(Material.WRITTEN_BOOK)));
    }

    @Test
    void aBlockPlacedOverAnOrphanedRowReplacesIt() {
        Block b = server.getWorld("world").getBlockAt(40, 64, 0);
        Station first = service.place(player.getUniqueId(), b, Station.Kind.POT);
        Station second = service.place(player.getUniqueId(), b, Station.Kind.GRILL);
        assertNotNull(first);
        assertNotNull(second);
        assertEquals(Station.Kind.GRILL, service.stationAt(b).kind);
    }

    @Test
    void rightClickingABookInTheAirLearnsItsRecipes() throws Exception {
        ItemStack book = service.cookbook(service.books().get("autumn_pages"), 1);
        player.getInventory().setItemInMainHand(book);
        PlayerInteractEvent e = new PlayerInteractEvent(player, Action.RIGHT_CLICK_AIR, book, null, BlockFace.SELF, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(e);
        assertTrue(e.isCancelled());
        assertTrue(service.store().discovered(player.getUniqueId()).contains("hearty_stew"));
    }

    @Test
    void eatingAppliesBuffsOnceThenTheCooldownBlocks() {
        service.update(service.dishes(), service.recipes(), service.books(), service.qualities(),
                new CookingSettings(8, 2, 30, 6, 0.6, service.settings().blocks(), true));
        ItemStack stew = service.dishItem(service.dishes().get("hearty_stew"), 1, 1);
        assertEquals(CookingService.Eat.BUFFED, service.eat(player, stew));
        assertNotNull(player.getPotionEffect(PotionEffectType.RESISTANCE));
        assertEquals(CookingService.Eat.COOLDOWN, service.eat(player, service.dishItem(service.dishes().get("sliced_roots"), 0, 1)));
        assertNull(player.getPotionEffect(PotionEffectType.SPEED));
    }

    @Test
    void theBuffCapStopsAThirdDish() {
        service.update(service.dishes(), service.recipes(), service.books(), service.qualities(),
                new CookingSettings(8, 2, 0, 6, 0.6, service.settings().blocks(), true));
        assertEquals(CookingService.Eat.BUFFED, service.eat(player, service.dishItem(service.dishes().get("hearty_stew"), 1, 1)));
        assertEquals(CookingService.Eat.BUFFED, service.eat(player, service.dishItem(service.dishes().get("sliced_roots"), 1, 1)));
        assertEquals(CookingService.Eat.CAPPED, service.eat(player, service.dishItem(service.dishes().get("harvest_pie"), 1, 1)));
        assertEquals(CookingService.Eat.BUFFED, service.eat(player, service.dishItem(service.dishes().get("hearty_stew"), 1, 1)), "the same dish only refreshes");
        assertEquals(2, service.activeBuffs(player.getUniqueId()).size());
    }

    @Test
    void qualityLengthensTheBuff() {
        service.update(service.dishes(), service.recipes(), service.books(), service.qualities(), new CookingSettings(8, 2, 0, 6, 0.6, service.settings().blocks(), true));
        service.eat(player, service.dishItem(service.dishes().get("sliced_roots"), 3, 1));
        assertEquals(Math.round(90 * 1.7) * 20, player.getPotionEffect(PotionEffectType.SPEED).getDuration());
    }

    @Test
    void consumeEventTriggersTheBuff() {
        ItemStack pie = service.dishItem(service.dishes().get("harvest_pie"), 2, 1);
        PlayerItemConsumeEvent e = new PlayerItemConsumeEvent(player, pie, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(e);
        assertNotNull(player.getPotionEffect(PotionEffectType.ABSORPTION));
        assertEquals(1, service.eaten());
    }

    @Test
    void plainFoodIsNotTouched() {
        PlayerItemConsumeEvent e = new PlayerItemConsumeEvent(player, new ItemStack(Material.BREAD), EquipmentSlot.HAND);
        server.getPluginManager().callEvent(e);
        assertEquals(0, service.eaten());
    }

    @Test
    void breakingAStationReturnsItAndDeletesTheRow() throws Exception {
        Station s = station(Station.Kind.GRILL, 14);
        put(s, Material.SALMON, 1);
        Block b = server.getWorld("world").getBlockAt(14, 64, 0);
        server.getPluginManager().callEvent(new BlockBreakEvent(b, player));
        assertNull(service.stationAt(b));
        assertEquals(0, service.store().loadStations().size());
    }

    @Test
    void stationStateSurvivesAReloadFromTheDatabase() throws Exception {
        Station s = stew(16);
        var back = service.store().loadStations().get(0);
        assertEquals(Station.State.COOKING, back.state);
        assertEquals(s.readyAt, back.readyAt);
        assertTrue(back.feast);
        assertEquals(5, back.contents.size());
    }

    @Test
    void interactionCancelsTheVanillaBlockUse() {
        Station s = station(Station.Kind.GRILL, 18);
        Block b = server.getWorld("world").getBlockAt(18, 64, 0);
        ItemStack fish = new ItemStack(Material.SALMON, 2);
        player.getInventory().setItemInMainHand(fish);
        PlayerInteractEvent e = new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, fish, b, BlockFace.UP, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(e);
        assertTrue(e.isCancelled());
        assertEquals(1, s.contents.size());
    }

    @Test
    void farmingQualityLiftsTheDish() {
        ItemStack berry = new ItemStack(Material.SWEET_BERRIES);
        var meta = berry.getItemMeta();
        meta.getPersistentDataContainer().set(new org.bukkit.NamespacedKey("nexusfarming", "quality"), org.bukkit.persistence.PersistentDataType.STRING, "perfect");
        berry.setItemMeta(meta);
        assertEquals(3, service.rankOfIngredient(berry));
        assertEquals(0, service.rankOfIngredient(new ItemStack(Material.SWEET_BERRIES)));
    }

    @Test
    void tickDropsExpiredBuffsAndFinishedCooldowns() {
        long now = System.currentTimeMillis();
        java.util.UUID idle = java.util.UUID.randomUUID();
        service.buffs.put(idle, new java.util.ArrayList<>(List.of(new CookingService.ActiveBuff("hearty_stew", now - 1))));
        service.lastBuff.put(idle, 0L);
        java.util.UUID active = java.util.UUID.randomUUID();
        service.buffs.put(active, new java.util.ArrayList<>(List.of(new CookingService.ActiveBuff("hearty_stew", now + 60_000))));
        service.lastBuff.put(active, now);
        service.tick();
        assertFalse(service.buffs.containsKey(idle));
        assertFalse(service.lastBuff.containsKey(idle));
        assertEquals(1, service.buffs.get(active).size());
        assertTrue(service.lastBuff.containsKey(active), "the cooldown still runs");
    }
}
