package dev.nexus.alchemy;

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
class NexusAlchemyTest {

    private ServerMock server;
    private NexusCore core;
    private NexusAlchemy plugin;
    private AlchemyService service;
    private PlayerMock player;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusAlchemy.class);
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
        b.setType(kind == Station.Kind.CAULDRON ? Material.CAULDRON : Material.BARREL);
        BlockPlaceEvent ev = new BlockPlaceEvent(b, b.getState(), b.getRelative(BlockFace.DOWN), service.stationItem(kind, 1), player, true, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(ev);
        assertFalse(ev.isCancelled());
        Station s = service.stationAt(b);
        assertNotNull(s);
        return s;
    }

    private ItemStack ing(String id, int n) {
        return service.ingredient(service.ingredients().get(id), n, 0);
    }

    private Station brewSwiftness(int x) {
        Station s = station(Station.Kind.CAULDRON, x);
        player.getInventory().setItemInMainHand(ing("ember_dust", 1));
        assertEquals(AlchemyService.Add.ADDED, service.add(player, s, player.getInventory().getItemInMainHand()));
        player.getInventory().setItemInMainHand(new ItemStack(Material.SUGAR, 2));
        service.add(player, s, player.getInventory().getItemInMainHand());
        service.add(player, s, player.getInventory().getItemInMainHand());
        player.getInventory().setItemInMainHand(new ItemStack(Material.NETHER_WART, 1));
        assertEquals(AlchemyService.Add.STARTED, service.add(player, s, player.getInventory().getItemInMainHand()));
        return s;
    }

    @Test
    void aBlockPlacedOverAnOrphanedRowReplacesIt() {
        Block b = server.getWorld("world").getBlockAt(41, 64, 0);
        Station first = service.place(player.getUniqueId(), b, Station.Kind.CAULDRON);
        Station second = service.place(player.getUniqueId(), b, Station.Kind.BARREL);
        assertNotNull(first);
        assertNotNull(second);
        assertEquals(Station.Kind.BARREL, service.stationAt(b).kind);
    }

    @Test
    void aProtectionPluginCanStopAStrangerTakingABrew() {
        Station s = brewSwiftness(50);
        s.state = Station.State.READY;
        int outputs = s.outputs;
        PlayerMock stranger = server.addPlayer("Eve");
        settle();
        server.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void deny(dev.nexus.core.event.StationUseEvent e) {
                e.setCancelled(e.player().equals(stranger));
            }
        }, plugin);
        stranger.getInventory().setItemInMainHand(new ItemStack(Material.GLASS_BOTTLE));
        stranger.setSneaking(true);
        server.getPluginManager().callEvent(new org.bukkit.event.player.PlayerInteractEvent(stranger, org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK,
                stranger.getInventory().getItemInMainHand(), server.getWorld("world").getBlockAt(s.x, s.y, s.z), BlockFace.UP, EquipmentSlot.HAND));
        assertEquals(outputs, s.outputs);
        assertEquals(Material.GLASS_BOTTLE, stranger.getInventory().getItemInMainHand().getType());
    }

    @Test
    void commandIsRegistered() {
        assertNotNull(server.getCommandMap().getCommand("alchemy"));
    }

    @Test
    void shippedContentLoads() {
        assertEquals(5, service.potions().size());
        assertEquals(5, service.recipes().size());
        assertEquals(4, service.qualities().size());
        assertEquals(3, service.potions().get("swiftness_draught").effects().get(0).amplifier());
        assertNotNull(service.potions().get("strawberry_wine").aging());
        assertTrue(service.recipes().get("strawberry_wine").hidden());
    }

    @Test
    void placingAStationStoresItAndBreakingReturnsIt() throws Exception {
        Station s = station(Station.Kind.CAULDRON, 0);
        assertEquals(1, service.store().loadStations().size());
        Block b = server.getWorld("world").getBlockAt(0, 64, 0);
        BlockBreakEvent br = new BlockBreakEvent(b, player);
        server.getPluginManager().callEvent(br);
        assertFalse(br.isDropItems());
        assertNull(service.stationAt(b));
        assertEquals(0, service.store().loadStations().size());
    }

    @Test
    void ordinaryItemsDoNotEnterTheCauldron() {
        Station s = station(Station.Kind.CAULDRON, 2);
        ItemStack stick = new ItemStack(Material.STICK, 3);
        assertEquals(AlchemyService.Add.NOT_INGREDIENT, service.add(player, s, stick));
        assertEquals(3, stick.getAmount());
        assertTrue(s.contents.isEmpty());
    }

    @Test
    void exactIngredientsStartTheBrewAndDiscoverTheRecipe() throws Exception {
        Station s = brewSwiftness(4);
        assertEquals(Station.State.BREWING, s.state);
        assertEquals("swiftness_draught", s.recipe);
        assertEquals(3, s.outputs);
        assertTrue(s.readyAt > System.currentTimeMillis());
        assertTrue(service.store().discovered(player.getUniqueId()).contains("swiftness_draught"));
        assertEquals(AlchemyService.Add.BUSY, service.add(player, s, new ItemStack(Material.SUGAR)));
    }

    @Test
    void anIngredientAddedConsumesExactlyOne() {
        Station s = station(Station.Kind.CAULDRON, 6);
        ItemStack stack = ing("moonpetal", 5);
        service.add(player, s, stack);
        assertEquals(4, stack.getAmount());
        assertEquals(1, s.contents.size());
    }

    @Test
    void sneakingWithAnEmptyHandReturnsTheItems() {
        Station s = station(Station.Kind.CAULDRON, 8);
        ItemStack stack = ing("moonpetal", 2);
        service.add(player, s, stack);
        List<ItemStack> back = service.emptyCauldron(s);
        assertEquals(1, back.size());
        assertEquals("alchemy:moonpetal", service.refOf(back.get(0)));
        assertTrue(s.contents.isEmpty());
        assertTrue(service.emptyCauldron(s).isEmpty(), "nothing is returned twice");
    }

    @Test
    void brewingFinishesByTheClockAndFlasksAreTakenOneByOne() throws Exception {
        Station s = brewSwiftness(10);
        assertNull(service.takeFlask(player, s), "not ready yet");
        s.readyAt = System.currentTimeMillis() - 1;
        service.tick();
        assertEquals(Station.State.READY, s.state);
        ItemStack f1 = service.takeFlask(player, s);
        ItemStack f2 = service.takeFlask(player, s);
        ItemStack f3 = service.takeFlask(player, s);
        assertNotNull(f1);
        assertNotNull(f2);
        assertNotNull(f3);
        assertNull(service.takeFlask(player, s), "only three flasks come out of one brew");
        assertEquals(Station.State.IDLE, s.state);
        assertEquals("swiftness_draught", service.potionOf(f1));
        assertEquals(3, service.dosesOf(f1));
        assertEquals(3, service.brewed());
    }

    @Test
    void aStationReloadedFromTheDatabaseKeepsItsState() throws Exception {
        Station s = brewSwiftness(12);
        var rows = service.store().loadStations();
        assertEquals(1, rows.size());
        Station back = rows.get(0);
        assertEquals(Station.State.BREWING, back.state);
        assertEquals(s.readyAt, back.readyAt);
        assertEquals(s.contents.size(), back.contents.size());
        assertEquals(3, back.outputs);
    }

    @Test
    void breakingAFinishedCauldronDoesNotGiveBackIngredients() {
        Station s = brewSwiftness(14);
        List<ItemStack> held = service.remove(s);
        assertNotNull(held);
        assertTrue(held.isEmpty(), "ingredients are used up once the brew started");
    }

    @Test
    void drinkingAppliesEffectsBeyondVanillaAndUsesADose() {
        ItemStack flask = service.flask(service.potions().get("swiftness_draught"), 1, 3);
        assertEquals(AlchemyService.Drink.OK, service.drink(player, flask));
        var eff = player.getPotionEffect(PotionEffectType.SPEED);
        assertNotNull(eff);
        assertEquals(3, eff.getAmplifier());
        assertEquals(90 * 20, eff.getDuration());
        ItemStack next = service.afterDose(flask);
        assertEquals(2, service.dosesOf(next));
        assertEquals(Material.GLASS_BOTTLE, service.afterDose(service.flask(service.potions().get("night_eye"), 0, 1)).getType());
    }

    @Test
    void qualityScalesTheDuration() {
        ItemStack superb = service.flask(service.potions().get("night_eye"), 3, 4);
        service.drink(player, superb);
        assertEquals(Math.round(240 * 1.6) * 20, player.getPotionEffect(PotionEffectType.NIGHT_VISION).getDuration());
    }

    @Test
    void sicknessRefusesTooManyDrinksAndWearsOff() {
        ItemStack flask = service.flask(service.potions().get("giants_vigour"), 1, 2);
        assertEquals(AlchemyService.Drink.OK, service.drink(player, flask));
        assertEquals(AlchemyService.Drink.OK, service.drink(player, flask));
        assertEquals(4, service.sicknessOf(player.getUniqueId()));
        assertEquals(AlchemyService.Drink.SICK, service.drink(player, flask));
        assertEquals(AlchemyService.Drink.SICK, service.drink(player, service.flask(service.potions().get("night_eye"), 0, 1)));
    }

    @Test
    void notAFlaskIsNotDrunk() {
        assertEquals(AlchemyService.Drink.NOT_A_FLASK, service.drink(player, new ItemStack(Material.POTION)));
    }

    @Test
    void consumeEventSwapsInTheNextDose() {
        ItemStack flask = service.flask(service.potions().get("tide_breath"), 1, 3);
        player.getInventory().setItemInMainHand(flask);
        PlayerItemConsumeEvent e = new PlayerItemConsumeEvent(player, flask, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(e);
        assertFalse(e.isCancelled());
        assertNotNull(e.getReplacement());
        assertEquals(2, service.dosesOf(e.getReplacement()));
        assertNotNull(player.getPotionEffect(PotionEffectType.WATER_BREATHING));
    }

    @Test
    void agingImprovesQualityAndEarlyTakeBackDoesNot() {
        Station barrel = station(Station.Kind.BARREL, 16);
        ItemStack wine = service.flask(service.potions().get("strawberry_wine"), 1, 3);
        assertFalse(service.age(barrel, service.flask(service.potions().get("night_eye"), 1, 3)), "only flasks with an aging spec");
        assertTrue(service.age(barrel, wine));
        assertEquals(Station.State.AGING, barrel.state);
        ItemStack early = service.collect(barrel, true);
        assertEquals(1, service.qualityOf(early));
        assertTrue(service.age(barrel, wine));
        barrel.readyAt = System.currentTimeMillis() - 1;
        service.tick();
        assertEquals(Station.State.DONE, barrel.state);
        ItemStack aged = service.collect(barrel, false);
        assertEquals(2, service.qualityOf(aged));
        assertEquals(3, service.dosesOf(aged));
        assertNull(service.collect(barrel, false), "an empty barrel gives nothing");
    }

    @Test
    void farmingAndFishingItemsAreRecognisedByTheirTags() {
        ItemStack berry = new ItemStack(Material.SWEET_BERRIES);
        var meta = berry.getItemMeta();
        meta.getPersistentDataContainer().set(new org.bukkit.NamespacedKey("nexusfarming", "produce"), org.bukkit.persistence.PersistentDataType.STRING, "strawberry");
        meta.getPersistentDataContainer().set(new org.bukkit.NamespacedKey("nexusfarming", "quality"), org.bukkit.persistence.PersistentDataType.STRING, "excellent");
        berry.setItemMeta(meta);
        assertEquals("farming:strawberry", service.refOf(berry));
        assertEquals(2, service.rankOfIngredient(berry));
        assertEquals("material:SWEET_BERRIES", service.refOf(new ItemStack(Material.SWEET_BERRIES)));
    }

    @Test
    void interactionOnTheBlockAddsIngredientsAndCancelsTheVanillaAction() {
        Station s = station(Station.Kind.CAULDRON, 20);
        Block b = server.getWorld("world").getBlockAt(20, 64, 0);
        ItemStack petals = ing("moonpetal", 2);
        player.getInventory().setItemInMainHand(petals);
        PlayerInteractEvent e = new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, petals, b, BlockFace.UP, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(e);
        assertTrue(e.isCancelled());
        assertEquals(1, s.contents.size());
    }

    @Test
    void tickForgetsPlayersWhoseSicknessHasWornOff() {
        java.util.UUID gone = java.util.UUID.randomUUID();
        service.sickness.put(gone, new int[]{0});
        service.sicknessAt.put(gone, System.currentTimeMillis());
        java.util.UUID last = java.util.UUID.randomUUID();
        service.sickness.put(last, new int[]{1});
        service.sicknessAt.put(last, 0L);
        java.util.UUID sick = java.util.UUID.randomUUID();
        service.sickness.put(sick, new int[]{3});
        service.sicknessAt.put(sick, System.currentTimeMillis());
        service.tick();
        assertFalse(service.sickness.containsKey(gone));
        assertFalse(service.sicknessAt.containsKey(gone));
        assertFalse(service.sickness.containsKey(last), "the last point wore off in this tick");
        assertEquals(3, service.sickness.get(sick)[0], "recent sickness is kept");
        assertTrue(service.sicknessAt.containsKey(sick));
    }
}
