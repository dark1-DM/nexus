package dev.nexus.forge;

import dev.nexus.core.NexusCore;
import dev.nexus.economy.NexusEconomy;
import dev.nexus.items.NexusItems;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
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
class NexusForgeTest {

    private ServerMock server;
    private NexusCore core;
    private NexusEconomy economy;
    private NexusForge plugin;
    private ForgeService forge;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = MockBukkit.load(NexusEconomy.class);
        MockBukkit.load(NexusItems.class);
        plugin = MockBukkit.load(NexusForge.class);
        forge = plugin.service();
        forge.saver(p -> { }); // MockBukkit cannot write player data
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        server.getScheduler().performTicks(1);
        chances(100);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    /** Every upgrade step gets this chance, so tests do not depend on luck. */
    private void chances(double percent) {
        plugin.settingsFile().set("upgrade.chances", List.of(percent));
        reload();
    }

    private void reload() {
        forge.update(ForgeSettings.load(plugin.settingsFile(), loadDefs(), plugin.getLogger()), plugin.settingsFile());
    }

    private dev.nexus.core.config.ConfigFile loadDefs() {
        return core.configs().loadContent(plugin, "forge.yml");
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(3);
    }

    private PlayerMock join(String name, double wallet) {
        PlayerMock p = server.addPlayer(name);
        settle();
        settle();
        economy.ledger().set(p.getUniqueId(), name, dev.nexus.economy.Money.fromDouble(wallet, 2), dev.nexus.economy.TxType.ADMIN_SET, dev.nexus.economy.Ledger.Cause.NONE);
        settle();
        return p;
    }

    private double wallet(PlayerMock p) {
        return core.economy().getBalance(p);
    }

    private ItemStack sword(PlayerMock p) {
        p.getInventory().setHeldItemSlot(8); // slot 8 so materials added to the first free slots never overwrite the sword
        p.getInventory().setItemInMainHand(new ItemStack(Material.IRON_SWORD));
        return p.getInventory().getItemInMainHand();
    }

    private ForgeState held(PlayerMock p) {
        return forge.state(p.getInventory().getItemInMainHand());
    }

    private void materials(PlayerMock p, int n) {
        p.getInventory().addItem(new ItemStack(Material.IRON_INGOT, n));
    }

    @Test
    void anItemIsAppraisedOnceAndKeepsItsQuality() {
        PlayerMock p = join("Alice", 1000);
        sword(p);
        ForgeState first = forge.appraise(p.getInventory().getItemInMainHand());
        assertTrue(first.appraised());
        ItemStack stack = p.getInventory().getItemInMainHand();
        assertTrue(forge.state(stack).appraised(), "written to the item");
        String quality = forge.state(stack).quality();
        ForgeState second = forge.appraise(stack);
        assertEquals(quality, second.quality(), "the roll is made once");
        assertTrue(second.sockets() <= forge.settings().maxSockets().get(ForgeCategory.WEAPON));
    }

    @Test
    void aSuccessfulUpgradeChargesMoneyAndMaterialsAndRaisesTheLevelByOne() {
        PlayerMock p = join("Bob", 1000);
        sword(p);
        materials(p, 10);
        ForgeService.Attempt a = forge.upgrade(p, null, false);
        assertEquals(ForgeService.Outcome.SUCCESS, a.outcome());
        assertEquals(1, held(p).level());
        assertEquals(1000 - 50, wallet(p), 0.01, "step 0 costs 50");
        assertEquals(10 - 2, p.getInventory().all(Material.IRON_INGOT).values().stream().mapToInt(ItemStack::getAmount).sum());
        settle();
        assertEquals(1, forge.store().recent(p.getUniqueId(), 5).join().size(), "attempt is logged");
    }

    @Test
    void missingMoneyOrMaterialsCostNothing() {
        PlayerMock poor = join("Cara", 10);
        sword(poor);
        materials(poor, 10);
        assertEquals(ForgeService.Outcome.NO_MONEY, forge.upgrade(poor, null, false).outcome());
        assertEquals(10, wallet(poor), 0.01);
        assertEquals(0, held(poor).level());
        PlayerMock noMat = join("Dan", 1000);
        sword(noMat);
        assertEquals(ForgeService.Outcome.NO_MATERIAL, forge.upgrade(noMat, null, false).outcome());
        assertEquals(1000, wallet(noMat), 0.01, "money is only taken when the materials are there too");
    }

    @Test
    void failureRulesKeepDowngradeOrBreakTheItem() {
        // three failures in a row would otherwise raise the chance through the pity bonus and make the third roll luck
        plugin.settingsFile().set("upgrade.pity-per-fail", 0);
        chances(0);
        PlayerMock p = join("Eve", 100000);
        materials(p, 64);
        sword(p);
        assertEquals(ForgeService.Outcome.KEPT, forge.upgrade(p, null, false).outcome());
        assertEquals(0, held(p).level());
        forge.codec().write(p.getInventory().getItemInMainHand(), held(p).withLevel(5));
        assertEquals(ForgeService.Outcome.DOWNGRADED, forge.upgrade(p, null, false).outcome());
        assertEquals(4, held(p).level());
        forge.codec().write(p.getInventory().getItemInMainHand(), held(p).withLevel(8));
        assertEquals(ForgeService.Outcome.BROKEN, forge.upgrade(p, null, false).outcome());
        assertTrue(p.getInventory().getItemInMainHand().getType().isAir(), "the item is gone");
    }

    @Test
    void aProtectionCharmSavesTheItemOnceAndIsUsedUp() {
        chances(0);
        PlayerMock p = join("Finn", 100000);
        materials(p, 64);
        sword(p);
        forge.codec().write(p.getInventory().getItemInMainHand(), held(p).withLevel(8));
        assertEquals(ForgeService.Outcome.NO_CHARM, forge.upgrade(p, null, true).outcome());
        assertEquals(8, held(p).level());
        p.getInventory().addItem(forge.charmItem());
        ForgeService.Attempt a = forge.upgrade(p, null, true);
        assertEquals(ForgeService.Outcome.SAVED, a.outcome());
        assertEquals(8, held(p).level());
        assertEquals(0, forge.charmCount(p));
    }

    @Test
    void anOldMenuCannotActOnAnItemThatChangedAndTwoSessionsCannotBothWin() {
        PlayerMock p = join("Gus", 5000);
        materials(p, 20);
        sword(p);
        String rev = forge.appraise(p.getInventory().getItemInMainHand()).rev();
        assertEquals(ForgeService.Outcome.SUCCESS, forge.upgrade(p, rev, false).outcome(), "first click with this revision works");
        double after = wallet(p);
        assertEquals(ForgeService.Outcome.STALE, forge.upgrade(p, rev, false).outcome(), "second click with the same revision is refused");
        assertEquals(after, wallet(p), 0.01);
        assertEquals(1, held(p).level());
    }

    @Test
    void pityGrowsWithFailsAndResetsOnSuccess() throws Exception {
        chances(-100); // the pity bonus is added to the chance, so 0 would let the second try succeed now and then
        PlayerMock p = join("Hana", 100000);
        materials(p, 64);
        sword(p);
        forge.upgrade(p, null, false);
        forge.upgrade(p, null, false);
        assertEquals(2, forge.fails(p.getUniqueId()));
        assertEquals(4.0, forge.odds(p, p.getInventory().getItemInMainHand()).pityBonus(), 0.01);
        chances(100);
        forge.upgrade(p, null, false);
        assertEquals(0, forge.fails(p.getUniqueId()));
        settle();
        assertEquals(0, forge.store().fails(p.getUniqueId()), "reset is stored too");
    }

    @Test
    void forgeBonusesStayUnderTheConfiguredCapAndKeepVanillaModifiers() {
        PlayerMock p = join("Ivy", 100000);
        sword(p);
        plugin.settingsFile().set("caps.attack_damage", 1.0);
        plugin.settingsFile().set("upgrade.weapon-damage-per-level", 5.0);
        reload();
        ItemStack stack = p.getInventory().getItemInMainHand();
        forge.appraise(stack);
        forge.codec().write(stack, forge.state(stack).withLevel(10));
        double total = forge.codec().totals(stack).getOrDefault(Attribute.ATTACK_DAMAGE, 0.0);
        assertTrue(total <= 1.0001, "capped, was " + total);
        long forgeMods = stack.getItemMeta().getAttributeModifiers(Attribute.ATTACK_DAMAGE).stream().filter(m -> m.getKey().getNamespace().equals("nexusforge")).count();
        assertTrue(forgeMods >= 1);
        // writing again replaces the forge modifiers instead of stacking them
        forge.codec().write(stack, forge.state(stack).withLevel(10));
        long again = stack.getItemMeta().getAttributeModifiers(Attribute.ATTACK_DAMAGE).stream().filter(m -> m.getKey().getNamespace().equals("nexusforge")).count();
        assertEquals(forgeMods, again);
    }

    @Test
    void gemsGoIntoFreeSocketsMatchingTheGearAndComeBackOrBreakOnExtract() {
        PlayerMock p = join("Jon", 100000);
        sword(p);
        ItemStack stack = p.getInventory().getItemInMainHand();
        forge.appraise(stack);
        forge.codec().write(stack, forge.state(stack).appraisedAs("fine", 2));
        p.getInventory().setItemInMainHand(stack);
        assertEquals(ForgeService.Outcome.NO_GEM, forge.socket(p, null).outcome());
        p.getInventory().setItemInOffHand(forge.gemItem(forge.settings().gems().get("sapphire")));
        assertEquals(ForgeService.Outcome.WRONG_GEM, forge.socket(p, null).outcome(), "an armour gem does not fit a sword");
        p.getInventory().setItemInOffHand(forge.gemItem(forge.settings().gems().get("ruby")));
        assertEquals(ForgeService.Outcome.SUCCESS, forge.socket(p, null).outcome());
        assertTrue(p.getInventory().getItemInOffHand().getType().isAir(), "the gem was used up");
        assertEquals(List.of("ruby", ""), held(p).gems());
        assertTrue(forge.codec().totals(p.getInventory().getItemInMainHand()).get(Attribute.ATTACK_DAMAGE) >= 0.8 - 0.0001);
        // extract: keep chance 100% hands the gem back
        plugin.settingsFile().set("sockets.extract-keep-chance", 1.0);
        reload();
        assertEquals(ForgeService.Outcome.SUCCESS, forge.extract(p, null).outcome());
        assertEquals(List.of("", ""), held(p).gems());
        assertTrue(forge.gemOf(p.getInventory().getItem(p.getInventory().first(Material.RED_DYE))).isPresent());
        // keep chance 0: the gem breaks
        p.getInventory().setItemInOffHand(forge.gemItem(forge.settings().gems().get("ruby")));
        forge.socket(p, null);
        plugin.settingsFile().set("sockets.extract-keep-chance", 0.0);
        reload();
        int before = p.getInventory().all(Material.RED_DYE).size();
        assertEquals(ForgeService.Outcome.BROKEN, forge.extract(p, null).outcome());
        assertEquals(before, p.getInventory().all(Material.RED_DYE).size(), "no gem came back");
    }

    @Test
    void salvageRemovesTheItemOnceAndGivesMaterials() {
        PlayerMock p = join("Kay", 1000);
        sword(p);
        ForgeService.Attempt a = forge.salvage(p, null);
        assertEquals(ForgeService.Outcome.SUCCESS, a.outcome());
        assertTrue(p.getInventory().getItemInMainHand().getType().isAir());
        assertTrue(p.getInventory().contains(Material.IRON_INGOT) || p.getInventory().contains(Material.GOLD_NUGGET));
        assertEquals(ForgeService.Outcome.NOT_FORGEABLE, forge.salvage(p, null).outcome(), "nothing left to salvage twice");
    }

    @Test
    void repairRestoresDurabilityAndChargesByTheMissingPercent() {
        PlayerMock p = join("Lou", 1000);
        sword(p);
        ItemStack stack = p.getInventory().getItemInMainHand();
        Damageable meta = (Damageable) stack.getItemMeta();
        meta.setDamage(Material.IRON_SWORD.getMaxDurability() / 2);
        stack.setItemMeta(meta);
        double cost = forge.repairCost(stack);
        assertEquals(50 * 2, cost, 2.01, "about 50 percent missing at 2 per percent");
        assertEquals(ForgeService.Outcome.SUCCESS, forge.repair(p, null).outcome());
        assertEquals(0, ((Damageable) p.getInventory().getItemInMainHand().getItemMeta()).getDamage());
        assertEquals(1000 - cost, wallet(p), 0.01);
        assertEquals(ForgeService.Outcome.NOTHING_TO_DO, forge.repair(p, null).outcome());
    }

    @Test
    void stacksAndNonGearAreNotForgeable() {
        PlayerMock p = join("Max", 1000);
        p.getInventory().setItemInMainHand(new ItemStack(Material.STICK));
        assertEquals(ForgeService.Outcome.NOT_FORGEABLE, forge.upgrade(p, null, false).outcome());
        p.getInventory().setItemInMainHand(new ItemStack(Material.IRON_SWORD, 2));
        assertEquals(ForgeService.Outcome.NOT_FORGEABLE, forge.upgrade(p, null, false).outcome());
    }

    @Test
    void setBonusesAppearWithEnoughPiecesAndLeaveWhenOneIsRemoved() {
        PlayerMock p = join("Nia", 1000);
        NexusItems items = (NexusItems) server.getPluginManager().getPlugin("NexusItems");
        var def = items.catalog().all().iterator().next();
        plugin.settingsFile().raw().set("dummy", 1);
        var set = new ForgeSettings.SetDef("test", "Test", List.of(def.id()), List.of(new ForgeSettings.SetBonus(1, Attribute.MAX_HEALTH, 3.0,
                org.bukkit.attribute.AttributeModifier.Operation.ADD_NUMBER, "")));
        ForgeSettings s = forge.settings();
        forge.update(new ForgeSettings(s.maxLevel(), s.chances(), s.moneyCosts(), s.upgradeMaterial(), s.materialPerLevel(), s.failureRules(), s.pityPerFail(), s.pityCap(),
                s.weaponPerLevel(), s.armorPerLevel(), s.caps(), s.qualities(), s.maxSockets(), s.mods(), s.gems(), java.util.Map.of("test", set), s.reforgeCost(),
                s.socketCost(), s.extractCost(), s.extractKeep(), s.repairPerPercent(), s.requireStation(), s.stationRadius(), s.salvage(), s.charmMaterial(), s.charmName(),
                s.setCap()), plugin.settingsFile());
        double base = p.getAttribute(Attribute.MAX_HEALTH).getValue();
        p.getInventory().setHelmet(items.factory().create(def, 1));
        plugin.sets().refresh(p);
        assertEquals(base + 3.0, p.getAttribute(Attribute.MAX_HEALTH).getValue(), 0.001);
        p.getInventory().setHelmet(null);
        plugin.sets().refresh(p);
        assertEquals(base, p.getAttribute(Attribute.MAX_HEALTH).getValue(), 0.001);
        p.getInventory().setHelmet(items.factory().create(def, 1));
        plugin.sets().refresh(p);
        plugin.sets().clearAll();
        assertEquals(base, p.getAttribute(Attribute.MAX_HEALTH).getValue(), 0.001, "taken off on shutdown");
    }

    @Test
    void anItemRebuiltByNexusItemsKeepsItsForgeState() {
        NexusItems items = (NexusItems) server.getPluginManager().getPlugin("NexusItems");
        var def = items.catalog().all().stream().filter(i -> i.material().name().endsWith("_SWORD")).findFirst().orElseThrow();
        ItemStack sword = items.factory().create(def, 1);
        forge.appraise(sword);
        forge.codec().write(sword, forge.state(sword).withLevel(3));
        ItemStack rebuilt = items.factory().refresh(sword, def);
        assertEquals(3, forge.state(rebuilt).level());
        assertEquals(forge.state(sword).quality(), forge.state(rebuilt).quality());
        long levelLines = rebuilt.getItemMeta().lore().stream().map(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()::serialize)
                .filter(t -> t.startsWith("Upgrade +")).count();
        assertEquals(1, levelLines, "lore drawn once");
    }

    @Test
    void menuShowsOddsAndRefusesAStaleClick() {
        PlayerMock p = join("Oz", 5000);
        sword(p);
        materials(p, 20);
        p.performCommand("forge");
        var menu = p.getOpenInventory().getTopInventory().getHolder(false);
        assertInstanceOf(dev.nexus.forge.menu.ForgeMenu.class, menu);
        var template = dev.nexus.menus.MenuTemplate.from(plugin.menus().getSection("forge"));
        int upgradeSlot = template.slots('U').get(0);
        // change the item behind the open menu's back
        p.getInventory().setItemInMainHand(new ItemStack(Material.IRON_SWORD));
        ((dev.nexus.menus.Menu) menu).performClick(p, upgradeSlot);
        settle();
        assertEquals(0, forge.state(p.getInventory().getItemInMainHand()).level());
        assertEquals(5000, wallet(p), 0.01, "no charge for a stale click");
        // a fresh menu works
        p.closeInventory();
        p.performCommand("forge");
        var fresh = (dev.nexus.menus.Menu) p.getOpenInventory().getTopInventory().getHolder(false);
        fresh.performClick(p, upgradeSlot);
        settle();
        assertEquals(1, forge.state(p.getInventory().getItemInMainHand()).level());
    }

    @Test
    void gemsAndCharmsAreAvailableToOtherPluginsByReference() {
        ItemStack gem = core.customItems().create("forge:gem:ruby", 3);
        assertNotNull(gem);
        assertEquals(3, gem.getAmount());
        assertEquals("forge:gem:ruby", core.customItems().identify(gem));
        assertNotNull(core.customItems().create("forge:charm", 1));
        assertNull(core.customItems().create("forge:gem:nothing", 1));
    }

    @Test
    void theStationRuleNeedsASmithingTableNearby() {
        PlayerMock p = join("Pia", 5000);
        sword(p);
        materials(p, 10);
        plugin.settingsFile().set("station.required", true);
        reload();
        assertEquals(ForgeService.Outcome.NO_STATION, forge.upgrade(p, null, false).outcome());
        p.getWorld().getBlockAt(p.getLocation().getBlockX() + 2, p.getLocation().getBlockY(), p.getLocation().getBlockZ()).setType(Material.SMITHING_TABLE);
        assertEquals(ForgeService.Outcome.SUCCESS, forge.upgrade(p, null, false).outcome());
    }
}
