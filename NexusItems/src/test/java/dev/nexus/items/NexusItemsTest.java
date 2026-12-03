package dev.nexus.items;

import dev.nexus.core.NexusCore;
import dev.nexus.core.item.CustomItemService;
import dev.nexus.core.item.ItemParser;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.reward.RewardBundle;
import dev.nexus.core.reward.RewardItems;
import dev.nexus.items.event.ItemAbilityEvent;
import dev.nexus.items.menu.BrowseMenu;
import dev.nexus.items.menu.CategoryMenu;
import dev.nexus.items.menu.EditorMenu;
import dev.nexus.items.menu.ItemEditMenu;
import dev.nexus.items.menu.RecipeMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffectType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusItemsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusItems plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        core.economy().setProvider(new TestEconomy());
        plugin = MockBukkit.load(NexusItems.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        server.getScheduler().performTicks(2); // recipes register one tick after start
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        for (int i = 0; i < 2; i++) {
            org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
            server.getScheduler().performTicks(2);
        }
    }

    private PlayerMock join(String name) throws Exception {
        PlayerMock p = server.addPlayer(name);
        settle();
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

    private String run(PlayerMock p, String command) throws Exception {
        p.performCommand(command);
        settle();
        return drain(p);
    }

    private static void has(String out, String text) {
        assertTrue(out.contains(text), "expected \"" + text + "\" in: " + out);
    }

    private static String name(ItemStack item) {
        return item == null || item.getItemMeta() == null || item.getItemMeta().displayName() == null
                ? "" : TextFormatter.plain(item.getItemMeta().displayName());
    }

    private static String lore(ItemStack item) {
        if (item == null || item.getItemMeta() == null || item.lore() == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        item.lore().forEach(l -> sb.append(TextFormatter.plain(l)).append(" / "));
        return sb.toString();
    }

    private static Inventory top(PlayerMock p) {
        return p.getOpenInventory().getTopInventory();
    }

    private ItemStack find(PlayerMock p, String text) {
        Inventory inv = top(p);
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                return inv.getItem(i);
            }
        }
        return null;
    }

    private void click(PlayerMock p, String text, ClickType type) {
        Inventory inv = top(p);
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                p.simulateInventoryClick(p.getOpenInventory(), type, i);
                server.getScheduler().performTicks(1);
                return;
            }
        }
        throw new AssertionError("no item named " + text);
    }

    private ItemStack make(String id) {
        return plugin.factory().create(plugin.catalog().get(id), 1);
    }

    /** Adds an item section to items.yml and reloads the items. */
    private void define(String id, Map<String, Object> values) {
        plugin.itemsFile().raw().createSection("items." + id, values);
        plugin.rebuild();
    }

    private PlayerInteractEvent rightClick(PlayerMock p, ItemStack item) {
        p.getInventory().setItemInMainHand(item);
        PlayerInteractEvent event = new PlayerInteractEvent(p, Action.RIGHT_CLICK_AIR, item, null, BlockFace.SELF, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(event);
        return event;
    }

    @Test
    void rightClickAbilityStopsTheVanillaUse() {
        PlayerMock p = server.addPlayer();
        // (Blink itself needs ray tracing, which MockBukkit lacks; an EFFECTS ability on a pearl tests the same rule.)
        define("haste_pearl", Map.of("material", "ENDER_PEARL", "name", "Haste Pearl", "abilities",
                Map.of("haste", Map.of("trigger", "RIGHT_CLICK", "type", "EFFECTS", "effects", List.of(Map.of("effect", "haste", "amplifier", 0, "seconds", 5))))));
        PlayerInteractEvent pearl = rightClick(p, make("haste_pearl"));
        assertEquals(org.bukkit.event.Event.Result.DENY, pearl.useItemInHand(), "a pearl with a right-click ability must not be thrown");
        PlayerInteractEvent plain = rightClick(p, new ItemStack(org.bukkit.Material.ENDER_PEARL));
        assertNotEquals(org.bukkit.event.Event.Result.DENY, plain.useItemInHand(), "a normal pearl is untouched");
    }

    @Test
    void itemsRaritiesAndCategoriesLoad() {
        assertEquals(List.of("ruby", "ruby_blade", "storm_hammer", "swift_boots", "miners_charm", "blink_pearl", "healing_draught"),
                plugin.catalog().ids()); // cursed_tome is turned off
        assertEquals(6, plugin.catalog().rarities().size());
        assertEquals(6, plugin.catalog().categories().size());
        CustomItem blade = plugin.catalog().get("ruby_blade");
        assertEquals("epic", blade.rarity().id());
        assertEquals(2, blade.attributes().size());
        assertEquals(org.bukkit.inventory.EquipmentSlotGroup.MAINHAND, blade.attributes().get(0).slot());
        assertEquals(CustomItem.Trigger.HIT, blade.ability("wither_touch").trigger());
        assertEquals(25, blade.ability("wither_touch").chance(), 1e-9);
        assertEquals(20, plugin.catalog().get("storm_hammer").restrictions().minLevel());
        assertEquals(java.util.Set.of("dwarf", "human"), plugin.catalog().get("miners_charm").restrictions().origins());
        assertEquals(64, plugin.catalog().get("ruby").maxStack());
    }

    @Test
    void stacksCarryIdNameLoreAttributesAndAreFoundById() {
        ItemStack blade = make("ruby_blade");
        assertEquals(Material.DIAMOND_SWORD, blade.getType());
        assertEquals("Ruby Blade", name(blade));
        String lore = lore(blade);
        has(lore, "Forged from rubies.");
        has(lore, "Flame Burst (Right-click)");
        has(lore, "Cooldown: 8s");
        has(lore, "Chance: 25%");
        has(lore, "EPIC");
        ItemMeta meta = blade.getItemMeta();
        assertEquals(1002, meta.getCustomModelData());
        assertEquals(3, meta.getEnchantLevel(Enchantment.UNBREAKING));
        assertEquals(1, meta.getAttributeModifiers(Attribute.ATTACK_DAMAGE).size());
        assertEquals("ruby_blade", plugin.factory().idOf(blade));
        // A renamed copy is still the item; a look-alike is not.
        ItemStack renamed = blade.clone();
        ItemMeta rm = renamed.getItemMeta();
        rm.displayName(Component.text("Bob"));
        renamed.setItemMeta(rm);
        assertEquals("ruby_blade", plugin.factory().idOf(renamed));
        ItemStack fake = new ItemStack(Material.DIAMOND_SWORD);
        ItemMeta fm = fake.getItemMeta();
        fm.displayName(Component.text("Ruby Blade"));
        fake.setItemMeta(fm);
        assertNull(plugin.factory().idOf(fake));
        // Through NexusCore, as every Nexus plugin sees it.
        CustomItemService ci = core.customItems();
        assertEquals("nexus:ruby_blade", ci.identify(blade));
        assertEquals(5, ci.create("nexus:ruby", 5).getAmount());
        assertNull(ci.create("nexus:nope", 1));
        assertTrue(ci.references().contains("nexus:storm_hammer"));
        assertEquals(64, make("ruby").getMaxStackSize());
    }

    @Test
    void otherItemPluginsAreUsedByIdOnly() {
        assertNull(core.customItems().create("itemsadder:myitems:gem", 1)); // not installed
        MockBukkit.createMockPlugin("ItemsAdder");
        core.integrations().detect();
        ItemStack gem = core.customItems().create("itemsadder:myitems:gem", 3);
        assertNotNull(gem);
        assertEquals(Material.EMERALD, gem.getType());
        assertEquals(3, gem.getAmount());
        assertEquals("itemsadder:myitems:gem", core.customItems().identify(gem));
        assertNull(core.customItems().create("itemsadder:myitems:none", 1));
        assertTrue(core.customItems().references().contains("itemsadder:myitems:gem"));
        // Allowed to be switched off in integrations.yml.
        core.integrations().setAllowed("ItemsAdder", false);
        core.integrations().detect();
        assertNull(core.customItems().create("itemsadder:myitems:gem", 1));
    }

    @Test
    void rewardsAndMenuItemsCanNameCustomItems() throws Exception {
        PlayerMock p = join("Rewarded");
        MemoryConfiguration c = new MemoryConfiguration();
        c.set("items", List.of(Map.of("item", "nexus:ruby", "amount", 3), Map.of("material", "DIRT")));
        List<ItemStack> parsed = RewardItems.parseList(c, "items", Logger.getLogger("test"));
        assertEquals("nexus:ruby", CustomItemService.referenceOf(parsed.get(0)));
        RewardBundle bundle = new RewardBundle(parsed, 0, 0, 0, List.of(), List.of(), List.of(), List.of(), List.of());
        assertTrue(bundle.give(core, p, RewardBundle.Overflow.DROP, Placeholders.create()));
        ItemStack first = p.getInventory().getItem(0);
        assertEquals("ruby", plugin.factory().idOf(first));
        assertEquals(3, first.getAmount());
        // GUI items: start from a custom item.
        MemoryConfiguration g = new MemoryConfiguration();
        g.set("icon.item", "nexus:blink_pearl");
        g.set("icon.material", "STONE");
        assertEquals(Material.ENDER_EYE, ItemParser.parse(g.getConfigurationSection("icon"), null).getType());
        g.set("icon.item", "nexus:missing");
        assertEquals(Material.STONE, ItemParser.parse(g.getConfigurationSection("icon"), null).getType());
    }

    @Test
    void clickAbilitiesHaveCooldownsAndCanBeCancelled() throws Exception {
        define("wand", Map.of("material", "STICK", "name", "Wand",
                "abilities", Map.of("mend", Map.of("trigger", "RIGHT_CLICK", "type", "HEAL", "amount", 6, "cooldown", 5),
                        "shout", Map.of("trigger", "SNEAK_RIGHT_CLICK", "type", "COMMAND", "commands", List.of("say {player} shouts")))));
        PlayerMock p = join("Mage");
        p.setHealth(10);
        rightClick(p, make("wand"));
        assertEquals(16, p.getHealth(), 1e-9);
        rightClick(p, p.getInventory().getItemInMainHand());
        assertEquals(16, p.getHealth(), 1e-9); // cooldown
        assertEquals("5", core.placeholders().resolve(p, "items_cooldown_wand_mend"));
        assertEquals("wand", core.placeholders().resolve(p, "items_held_id"));
        // Full health: nothing to heal, no cooldown starts.
        PlayerMock q = join("Healthy");
        rightClick(q, make("wand"));
        assertEquals(0, plugin.items().cooldown(q, plugin.catalog().get("wand"), plugin.catalog().get("wand").ability("mend")));
        // Sneak: the COMMAND ability.
        q.setSneaking(true);
        List<String> seen = new ArrayList<>();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void on(ItemAbilityEvent e) {
                seen.add(e.getAbility().id());
                if (e.getPlayer().getName().equals("Blocked")) {
                    e.setCancelled(true);
                }
            }
        }, plugin);
        rightClick(q, make("wand"));
        assertEquals(List.of("shout"), seen);
        PlayerMock b = join("Blocked");
        b.setHealth(5);
        rightClick(b, make("wand"));
        assertEquals(5, b.getHealth(), 1e-9);
    }

    @Test
    void hitAbilitiesAndRestrictions() throws Exception {
        PlayerMock p = join("Fighter");
        plugin.editor().setAbilityNumber("ruby_blade", "wither_touch", "chance", 100);
        p.getInventory().setItemInMainHand(make("ruby_blade"));
        Zombie z = (Zombie) p.getWorld().spawnEntity(p.getLocation(), EntityType.ZOMBIE);
        var hit = new EntityDamageByEntityEvent(p, z, EntityDamageEvent.DamageCause.ENTITY_ATTACK,
                org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.PLAYER_ATTACK).withCausingEntity(p).withDirectEntity(p).build(), 5);
        server.getPluginManager().callEvent(hit);
        assertFalse(hit.isCancelled());
        assertNotNull(z.getPotionEffect(PotionEffectType.WITHER));
        // The hammer needs level 20: hits are cancelled and abilities don't run.
        PlayerMock w = join("Weak");
        w.getInventory().setItemInMainHand(make("storm_hammer"));
        var hit2 = new EntityDamageByEntityEvent(w, z, EntityDamageEvent.DamageCause.ENTITY_ATTACK,
                org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.PLAYER_ATTACK).withCausingEntity(w).withDirectEntity(w).build(), 5);
        server.getPluginManager().callEvent(hit2);
        assertTrue(hit2.isCancelled());
        CustomItem hammer = plugin.catalog().get("storm_hammer");
        assertEquals(ItemService.Check.LEVEL, plugin.items().check(w, hammer));
        assertEquals(ItemService.AbilityResult.RESTRICTED, plugin.items().use(w, hammer, hammer.ability("quake"), null, true));
        w.setLevel(20);
        assertEquals(ItemService.Check.OK, plugin.items().check(w, hammer));
        w.setLevel(0);
        w.addAttachment(plugin, "nexusitems.bypass.restrictions", true);
        assertEquals(ItemService.Check.OK, plugin.items().check(w, hammer));
        // Permission and world limits.
        plugin.editor().setPermission("ruby", "items.ruby");
        assertEquals(ItemService.Check.PERMISSION, plugin.items().check(p, plugin.catalog().get("ruby")));
        define("local", Map.of("material", "STICK", "restrictions", Map.of("worlds", List.of("nether"))));
        assertEquals(ItemService.Check.WORLD, plugin.items().check(p, plugin.catalog().get("local")));
        // Origin limits are skipped (with a warning) when NexusOrigins isn't installed.
        assertEquals(ItemService.Check.OK, plugin.items().check(p, plugin.catalog().get("miners_charm")));
    }

    @Test
    void consumeAbilitiesAndHeldAndWornEffects() throws Exception {
        PlayerMock p = join("Wearer");
        ItemStack draught = make("healing_draught");
        server.getPluginManager().callEvent(new PlayerItemConsumeEvent(p, draught, EquipmentSlot.HAND));
        assertNotNull(p.getPotionEffect(PotionEffectType.REGENERATION));
        p.getInventory().setBoots(make("swift_boots"));
        plugin.items().tickEffects();
        assertNotNull(p.getPotionEffect(PotionEffectType.JUMP_BOOST));
        p.getInventory().setItemInOffHand(make("miners_charm"));
        plugin.items().tickEffects();
        assertEquals(1, p.getPotionEffect(PotionEffectType.HASTE).getAmplifier());
        p.getInventory().setBoots(null);
        plugin.items().tickEffects();
        assertNull(p.getPotionEffect(PotionEffectType.JUMP_BOOST));
        // An effect from a potion is never taken away.
        p.addPotionEffect(new org.bukkit.potion.PotionEffect(PotionEffectType.JUMP_BOOST, 6000, 0));
        plugin.items().tickEffects();
        assertNotNull(p.getPotionEffect(PotionEffectType.JUMP_BOOST));
        plugin.items().shutdown();
        assertNull(p.getPotionEffect(PotionEffectType.HASTE));
        assertNotNull(p.getPotionEffect(PotionEffectType.JUMP_BOOST));
    }

    @Test
    void recipesUseCustomIngredientsAndPermissions() throws Exception {
        assertEquals(3, plugin.recipes().keys().size());
        ShapedRecipe blade = (ShapedRecipe) server.getRecipe(ItemRecipes.key(plugin, "ruby_blade"));
        assertNotNull(blade);
        RecipeChoice r = blade.getChoiceMap().get('R');
        assertInstanceOf(RecipeChoice.ExactChoice.class, r);
        assertEquals("ruby", plugin.factory().idOf(((RecipeChoice.ExactChoice) r).getItemStack()));
        assertEquals("ruby_blade", plugin.factory().idOf(blade.getResult()));
        PlayerMock p = join("Crafter");
        assertTrue(plugin.recipes().allowed(p, blade));
        plugin.itemsFile().set("items.ruby_blade.recipe.permission", "craft.blade");
        plugin.rebuild();
        blade = (ShapedRecipe) server.getRecipe(ItemRecipes.key(plugin, "ruby_blade"));
        assertFalse(plugin.recipes().allowed(p, blade));
        p.addAttachment(plugin, "craft.blade", true);
        assertTrue(plugin.recipes().allowed(p, blade));
        // A recipe naming a missing item is skipped, not broken.
        define("broken", Map.of("material", "STICK", "recipe", Map.of("type", "shapeless", "ingredients", List.of("nexus:nothing"))));
        assertNull(server.getRecipe(ItemRecipes.key(plugin, "broken")));
        plugin.recipes().unload();
        assertNull(server.getRecipe(ItemRecipes.key(plugin, "ruby_blade")));
    }

    @Test
    void customBlocksAreNotPlacedUnlessAllowed() throws Exception {
        define("rune_stone", Map.of("material", "STONE"));
        PlayerMock p = join("Builder");
        ItemStack stone = make("rune_stone");
        var block = p.getWorld().getBlockAt(0, 64, 0);
        var place = new BlockPlaceEvent(block, block.getState(), block.getRelative(BlockFace.DOWN), stone, p, true, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(place);
        assertTrue(place.isCancelled());
        plugin.editor().toggle("rune_stone", "placeable");
        var place2 = new BlockPlaceEvent(block, block.getState(), block.getRelative(BlockFace.DOWN), make("rune_stone"), p, true, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(place2);
        assertFalse(place2.isCancelled());
    }

    @Test
    void changedItemsAreRefreshedKeepingWhatPlayersAdded() throws Exception {
        PlayerMock p = join("Owner");
        ItemStack blade = make("ruby_blade");
        ItemMeta m = blade.getItemMeta();
        m.addEnchant(Enchantment.SHARPNESS, 4, true);
        ((org.bukkit.inventory.meta.Damageable) m).setDamage(100);
        blade.setItemMeta(m);
        p.getInventory().setItem(0, blade);
        ItemStack rubies = make("ruby");
        rubies.setAmount(20);
        p.getInventory().setItem(1, rubies);
        assertEquals(0, plugin.items().refreshInventory(p));
        plugin.editor().setName("ruby_blade", "Crimson Blade");
        plugin.editor().addLore("ruby", "<gray>Shiny.");
        assertEquals(2, plugin.items().refreshInventory(p));
        ItemStack now = p.getInventory().getItem(0);
        assertEquals("Crimson Blade", name(now));
        assertEquals(4, now.getEnchantmentLevel(Enchantment.SHARPNESS));
        assertEquals(100, ((org.bukkit.inventory.meta.Damageable) now.getItemMeta()).getDamage());
        assertEquals(20, p.getInventory().getItem(1).getAmount());
        has(lore(p.getInventory().getItem(1)), "Shiny.");
    }

    @Test
    void commandsGiveListAndIdentify() throws Exception {
        PlayerMock admin = join("Admin");
        admin.setOp(true);
        PlayerMock t = join("Target");
        has(run(admin, "nitems give Target ruby 70"), "Gave 70x Ruby to Target");
        has(drain(t), "You received 70x Ruby");
        assertEquals(70, plugin.items().counts(t).get("ruby"));
        assertEquals("70", core.placeholders().resolve(t, "items_count_ruby"));
        has(run(admin, "nitems give Target nope"), "Unknown item");
        has(run(admin, "nitems get blink_pearl"), "You got 1x Blink Pearl");
        has(run(admin, "nitems info"), "nexus:blink_pearl");
        admin.getInventory().setItemInMainHand(new ItemStack(Material.DIRT));
        has(run(admin, "nitems info"), "plain DIRT");
        has(run(admin, "nitems list weapons"), "storm_hammer");
        has(run(t, "nitems give Admin ruby"), "permission");
        // Create from the held item.
        ItemStack held = new ItemStack(Material.GOLDEN_HOE);
        ItemMeta hm = held.getItemMeta();
        hm.displayName(Component.text("Sun Hoe"));
        hm.setCustomModelData(77);
        held.setItemMeta(hm);
        admin.getInventory().setItemInMainHand(held);
        has(run(admin, "nitems create sun_hoe"), "Created item sun_hoe");
        CustomItem hoe = plugin.catalog().get("sun_hoe");
        assertEquals(Material.GOLDEN_HOE, hoe.material());
        assertEquals(77, hoe.customModelData());
        assertInstanceOf(ItemEditMenu.class, top(admin).getHolder());
        has(run(admin, "nitems create sun_hoe"), "not a free, valid id");
    }

    @Test
    void browseCategoriesRecipesAndAdminGive() throws Exception {
        PlayerMock p = join("Browser");
        run(p, "nitems");
        assertInstanceOf(BrowseMenu.class, top(p).getHolder());
        click(p, "Weapons", ClickType.LEFT);
        assertInstanceOf(CategoryMenu.class, top(p).getHolder());
        assertNotNull(find(p, "Storm Hammer"));
        has(lore(find(p, "Ruby Blade")), "Click to see the recipe");
        assertFalse(lore(find(p, "Ruby Blade")).contains("Shift-click"));
        click(p, "Ruby Blade", ClickType.SHIFT_LEFT);
        assertNull(plugin.items().counts(p).get("ruby_blade")); // players can't take items
        click(p, "Ruby Blade", ClickType.LEFT);
        assertInstanceOf(RecipeMenu.class, top(p).getHolder());
        assertNotNull(find(p, "Ruby"));
        PlayerMock admin = join("Giver");
        admin.setOp(true);
        run(admin, "nitems browse weapons");
        click(admin, "Ruby Blade", ClickType.SHIFT_LEFT);
        assertEquals(1, plugin.items().counts(admin).get("ruby_blade"));
    }

    @Test
    void editorChangesItemsInGame() throws Exception {
        ItemEditor ed = plugin.editor();
        assertTrue(ed.create("frost_staff", Material.BLAZE_ROD));
        assertFalse(ed.create("frost_staff", Material.STICK));
        assertFalse(ed.create("Bad Id!", Material.STICK));
        assertTrue(ed.setRarity("frost_staff", "legendary"));
        assertFalse(ed.setRarity("frost_staff", "ultra"));
        assertTrue(ed.setCategory("frost_staff", "weapons"));
        assertTrue(ed.addLore("frost_staff", "<aqua>Cold."));
        assertTrue(ed.setModel("frost_staff", "myserver:frost_staff"));
        assertTrue(ed.setAttribute("frost_staff", "attack_damage 5 mainhand"));
        assertTrue(ed.setAttribute("frost_staff", "movement_speed 10%"));
        assertFalse(ed.setAttribute("frost_staff", "attack_damage 5 elbow"));
        assertFalse(ed.setAttribute("frost_staff", "nonsense 5"));
        assertTrue(ed.setMinLevel("frost_staff", 5));
        CustomItem staff = plugin.catalog().get("frost_staff");
        assertEquals("legendary", staff.rarity().id());
        assertEquals("weapons", staff.category());
        assertEquals("myserver:frost_staff", staff.itemModel());
        assertEquals(2, staff.attributes().size());
        assertEquals(org.bukkit.inventory.EquipmentSlotGroup.MAINHAND, staff.attributes().get(0).slot());
        assertEquals(org.bukkit.attribute.AttributeModifier.Operation.ADD_SCALAR, staff.attributes().get(1).operation());
        has(lore(make("frost_staff")), "Needs level 5");
        assertTrue(ed.removeAttribute("frost_staff", "movement_speed"));
        assertEquals(1, plugin.catalog().get("frost_staff").attributes().size());
        assertTrue(ed.setEnabled("frost_staff", false));
        assertNull(plugin.catalog().get("frost_staff"));
        assertTrue(ed.delete("frost_staff"));
        assertFalse(ed.exists("frost_staff"));
        // Saved to items.yml.
        plugin.itemsFile().reload();
        assertNull(plugin.itemsFile().getSection("items.frost_staff"));
        PlayerMock admin = join("Editor");
        admin.setOp(true);
        run(admin, "nitems editor");
        assertInstanceOf(EditorMenu.class, top(admin).getHolder());
        click(admin, "Storm Hammer", ClickType.LEFT);
        assertInstanceOf(ItemEditMenu.class, top(admin).getHolder());
        assertNotNull(find(admin, "attack_damage"));
        assertNotNull(find(admin, "Thunder"));
        click(admin, "Rarity", ClickType.LEFT);
        assertEquals("mythic", plugin.catalog().get("storm_hammer").rarity().id());
    }
}
