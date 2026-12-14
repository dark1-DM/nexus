package dev.nexus.enchants;

import dev.nexus.core.NexusCore;
import dev.nexus.items.NexusItems;
import dev.nexus.items.event.ItemRefreshedEvent;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusEnchantsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusEnchants plugin;
    private EnchantService service;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        MockBukkit.load(NexusItems.class);
        plugin = MockBukkit.load(NexusEnchants.class);
        service = plugin.service();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        server.getScheduler().performTicks(1);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private PlayerMock join(String name) {
        PlayerMock p = server.addPlayer(name);
        assertTrue(core.database().awaitQueued(5000));
        server.getScheduler().performTicks(3);
        return p;
    }

    @Test
    void definitionsLoadAndEveryEffectHasAnEntry() {
        assertEquals(8, service.catalog().size());
        for (EnchantEffect effect : EnchantEffect.values()) {
            assertTrue(service.catalog().all().stream().anyMatch(d -> d.effect() == effect), "no definition for " + effect);
        }
    }

    @Test
    void levelsNeverGoOverTheMaximumAndLowerLevelsDoNothing() {
        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
        assertEquals(EnchantService.Result.BAD_LEVEL, service.apply(sword, "lifesteal", 4, true), "admin force still respects the cap");
        assertEquals(EnchantService.Result.OK, service.apply(sword, "lifesteal", 2, false));
        assertEquals(2, service.levelOf(sword, "lifesteal"));
        assertEquals(EnchantService.Result.NOT_BETTER, service.apply(sword, "lifesteal", 1, false));
        assertEquals(EnchantService.Result.OK, service.apply(sword, "lifesteal", 3, false));
        assertEquals(3, service.levelOf(sword, "lifesteal"));
    }

    @Test
    void itemTypeConflictsAndPerItemLimitAreEnforced() {
        ItemStack sword = new ItemStack(Material.IRON_SWORD);
        assertEquals(EnchantService.Result.WRONG_ITEM, service.apply(sword, "magnet", 1, false));
        assertEquals(EnchantService.Result.OK, service.apply(sword, "lifesteal", 1, false));
        assertEquals(EnchantService.Result.CONFLICT, service.apply(sword, "venom", 1, false), "conflicts work from either side");
        assertEquals(EnchantService.Result.OK, service.apply(sword, "venom", 1, true), "admins can force past a conflict");
        plugin.settingsFile().set("limits.per-item", 2);
        ItemStack axe = new ItemStack(Material.IRON_AXE);
        assertEquals(EnchantService.Result.OK, service.apply(axe, "venom", 1, false));
        assertEquals(EnchantService.Result.OK, service.apply(axe, "scholar", 1, false));
        assertEquals(EnchantService.Result.LIMIT, service.apply(axe, "magnet", 1, false));
    }

    @Test
    void stacksAreRejectedSoAnEnchantCannotBeCopiedAcrossAStack() {
        ItemStack stack = new ItemStack(Material.DIAMOND_SWORD, 2);
        assertEquals(EnchantService.Result.NO_ITEM, service.apply(stack, "lifesteal", 1, true));
        assertTrue(service.enchantsOf(stack).isEmpty());
    }

    @Test
    void loreIsDrawnOnceAndKeepsTheItemsOwnLines() {
        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
        var meta = sword.getItemMeta();
        meta.lore(java.util.List.of(net.kyori.adventure.text.Component.text("Family heirloom")));
        sword.setItemMeta(meta);
        service.apply(sword, "lifesteal", 1, false);
        service.apply(sword, "lifesteal", 2, false);
        service.apply(sword, "magnet", 1, true);
        var lore = sword.getItemMeta().lore();
        assertEquals(3, lore.size(), "two enchantment lines plus the original line, no duplicates");
        assertEquals("Family heirloom", net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(lore.get(2)));
        assertTrue(service.remove(sword, "magnet"));
        assertEquals(2, sword.getItemMeta().lore().size());
        assertTrue(service.clear(sword));
        assertEquals(1, sword.getItemMeta().lore().size());
    }

    @Test
    void anvilCombinesBookAndItemWithinTheRules() {
        ItemStack sword = new ItemStack(Material.IRON_SWORD);
        var def = service.catalog().get("venom");
        var plan = service.anvil(sword, service.book(def, 2));
        assertNotNull(plan);
        assertEquals(2, service.levelOf(plan.result(), "venom"));
        assertEquals(0, service.levelOf(sword, "venom"), "the input item is left alone");
        // same level raises it by one, but never past the maximum
        var up = service.anvil(plan.result(), service.book(def, 2));
        assertEquals(3, service.levelOf(up.result(), "venom"));
        assertNull(service.anvil(up.result(), service.book(def, 3)), "already at the maximum level");
        // a weaker book changes nothing
        assertNull(service.anvil(plan.result(), service.book(def, 1)));
        // wrong item type and conflict
        assertNull(service.anvil(new ItemStack(Material.DIAMOND_PICKAXE), service.book(def, 1)));
        service.apply(sword, "lifesteal", 1, false);
        assertNull(service.anvil(sword, service.book(def, 1)), "venom clashes with lifesteal");
    }

    @Test
    void booksCombineOnlyWithTheirOwnKind() {
        var venom = service.catalog().get("venom");
        var lifesteal = service.catalog().get("lifesteal");
        var plan = service.anvil(service.book(venom, 1), service.book(venom, 1));
        assertNotNull(plan);
        assertEquals(2, service.bookInfo(plan.result()).orElseThrow().level());
        assertNull(service.anvil(service.book(venom, 1), service.book(lifesteal, 1)));
        assertNull(service.anvil(service.book(venom, 3), service.book(venom, 3)));
        assertTrue(service.bookInfo(new ItemStack(Material.ENCHANTED_BOOK)).isEmpty(), "a plain enchanted book is not one of ours");
    }

    @Test
    void lifestealHealsCappedByTheConfiguredLimit() {
        PlayerMock p = join("Alice");
        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
        service.apply(sword, "lifesteal", 3, false);
        p.getInventory().setItemInMainHand(sword);
        p.setHealth(10);
        Zombie z = (Zombie) p.getWorld().spawnEntity(p.getLocation(), org.bukkit.entity.EntityType.ZOMBIE);
        server.getPluginManager().callEvent(new EntityDamageByEntityEvent(p, z, EntityDamageEvent.DamageCause.ENTITY_ATTACK, org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.PLAYER_ATTACK).build(), 10));
        assertEquals(12, p.getHealth(), 0.01, "20% of 10 damage");
        plugin.settingsFile().set("caps.lifesteal-per-hit", 1);
        server.getPluginManager().callEvent(new EntityDamageByEntityEvent(p, z, EntityDamageEvent.DamageCause.ENTITY_ATTACK, org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.PLAYER_ATTACK).build(), 10));
        assertEquals(13, p.getHealth(), 0.01);
    }

    @Test
    void thornmailReflectIsCappedAndDoesNotChain() {
        PlayerMock p = join("Bob");
        ItemStack chest = new ItemStack(Material.DIAMOND_CHESTPLATE);
        ItemStack legs = new ItemStack(Material.DIAMOND_LEGGINGS);
        service.apply(chest, "thornmail", 3, false);
        service.apply(legs, "thornmail", 3, false);
        p.getInventory().setChestplate(chest);
        p.getInventory().setLeggings(legs);
        Zombie z = (Zombie) p.getWorld().spawnEntity(p.getLocation(), org.bukkit.entity.EntityType.ZOMBIE);
        double before = z.getHealth();
        server.getPluginManager().callEvent(new EntityDamageByEntityEvent(z, p, EntityDamageEvent.DamageCause.ENTITY_ATTACK, org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.MOB_ATTACK).build(), 10));
        double lost = before - z.getHealth();
        // 0.20 + 0.20 = 0.40, under the 0.5 cap
        assertEquals(4.0, lost, 0.01);
    }

    @Test
    void grindstoneStripsCustomEnchantments() {
        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
        service.apply(sword, "lifesteal", 2, false);
        assertTrue(service.clear(sword));
        assertTrue(service.enchantsOf(sword).isEmpty());
        assertFalse(sword.getItemMeta().hasLore());
    }

    @Test
    void anItemRebuiltByNexusItemsKeepsItsEnchantmentsAndLore() {
        NexusItems items = (NexusItems) server.getPluginManager().getPlugin("NexusItems");
        var def = items.catalog().all().stream().filter(i -> i.material().name().endsWith("_SWORD")).findFirst().orElseThrow();
        ItemStack sword = items.factory().create(def, 1);
        assertEquals(EnchantService.Result.OK, service.apply(sword, "lifesteal", 2, false));
        ItemStack rebuilt = items.factory().refresh(sword, def);
        assertEquals(def.id(), items.factory().idOf(rebuilt), "still the same custom item");
        assertEquals(2, service.levelOf(rebuilt, "lifesteal"));
        String first = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(rebuilt.getItemMeta().lore().get(0));
        assertEquals("Lifesteal II", first);
        long lines = rebuilt.getItemMeta().lore().stream().map(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()::serialize)
                .filter(t -> t.startsWith("Lifesteal")).count();
        assertEquals(1, lines, "the line is drawn once");
    }

    @Test
    void magnetAndSmelterChangeWhatABrokenBlockDrops() {
        PlayerMock p = join("Frank");
        ItemStack pick = new ItemStack(Material.DIAMOND_PICKAXE);
        service.apply(pick, "magnet", 1, false);
        service.apply(pick, "smelter", 2, false);
        p.getInventory().setItemInMainHand(pick);
        server.addRecipe(new org.bukkit.inventory.FurnaceRecipe(new org.bukkit.NamespacedKey("test", "raw_iron"), new ItemStack(Material.IRON_INGOT),
                Material.RAW_IRON, 0.7f, 200));
        var block = p.getWorld().getBlockAt(5, 64, 5);
        block.setType(Material.IRON_ORE);
        var drop = p.getWorld().dropItem(block.getLocation(), new ItemStack(Material.RAW_IRON, 3));
        var event = new org.bukkit.event.block.BlockDropItemEvent(block, block.getState(), p, new java.util.ArrayList<>(java.util.List.of(drop)));
        server.getPluginManager().callEvent(event);
        assertTrue(event.getItems().isEmpty(), "everything went into the inventory");
        assertEquals(3, p.getInventory().all(Material.IRON_INGOT).values().stream().mapToInt(ItemStack::getAmount).sum());
        assertEquals(0, p.getInventory().all(Material.RAW_IRON).size());
    }

    @Test
    void aFullInventoryLeavesTheRestOnTheGround() {
        PlayerMock p = join("Gina");
        ItemStack pick = new ItemStack(Material.DIAMOND_PICKAXE);
        service.apply(pick, "magnet", 1, false);
        p.getInventory().setItemInMainHand(pick);
        for (int i = 0; i < p.getInventory().getSize(); i++) { // the mock also offers the armour slots to addItem
            if (p.getInventory().getItem(i) == null) {
                p.getInventory().setItem(i, new ItemStack(Material.STONE, 64));
            }
        }
        var block = p.getWorld().getBlockAt(6, 64, 6);
        var drop = p.getWorld().dropItem(block.getLocation(), new ItemStack(Material.DIAMOND, 2));
        var event = new org.bukkit.event.block.BlockDropItemEvent(block, block.getState(), p, new java.util.ArrayList<>(java.util.List.of(drop)));
        server.getPluginManager().callEvent(event);
        assertEquals(1, event.getItems().size());
        assertEquals(2, event.getItems().get(0).getItemStack().getAmount());
    }

    @Test
    void booksAreAvailableToOtherPluginsByReference() {
        ItemStack book = core.customItems().create("enchants:venom:2", 1);
        assertNotNull(book);
        assertEquals("venom:2", core.customItems().identify(book).replace("enchants:", ""));
        assertNull(core.customItems().create("enchants:venom:9", 1), "levels past the maximum do not exist");
        assertNull(core.customItems().create("enchants:nothing", 1));
    }

    @Test
    void playerCommandsApplyAndRespectPermissions() {
        PlayerMock p = join("Carol");
        p.getInventory().setItemInMainHand(new ItemStack(Material.IRON_SWORD));
        p.performCommand("enchants apply venom 1");
        assertEquals(0, service.levelOf(p.getInventory().getItemInMainHand(), "venom"), "needs nexusenchants.apply");
        p.addAttachment(plugin, "nexusenchants.apply", true);
        p.performCommand("enchants apply venom 2");
        assertEquals(2, service.levelOf(p.getInventory().getItemInMainHand(), "venom"));
        p.performCommand("enchants apply magnet 1");
        assertEquals(0, service.levelOf(p.getInventory().getItemInMainHand(), "magnet"), "wrong item type without admin");
    }

    @Test
    void browserOpensAndListsEveryEnchantment() {
        PlayerMock p = join("Dave");
        p.performCommand("enchants");
        assertInstanceOf(dev.nexus.enchants.menu.BrowseMenu.class, p.getOpenInventory().getTopInventory().getHolder(false));
        long books = java.util.Arrays.stream(p.getOpenInventory().getTopInventory().getContents()).filter(i -> i != null && i.getType() == Material.ENCHANTED_BOOK).count();
        assertEquals(8, books);
    }

    @Test
    void worldsListedAsDisabledSwitchEffectsOff() {
        PlayerMock p = join("Erin");
        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
        service.apply(sword, "lifesteal", 3, false);
        p.getInventory().setItemInMainHand(sword);
        p.setHealth(10);
        plugin.settingsFile().set("disabled-worlds", java.util.List.of(p.getWorld().getName()));
        Zombie z = (Zombie) p.getWorld().spawnEntity(p.getLocation(), org.bukkit.entity.EntityType.ZOMBIE);
        server.getPluginManager().callEvent(new EntityDamageByEntityEvent(p, z, EntityDamageEvent.DamageCause.ENTITY_ATTACK, org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.PLAYER_ATTACK).build(), 10));
        assertEquals(10, p.getHealth(), 0.01);
    }
}
