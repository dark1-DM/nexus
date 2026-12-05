package dev.nexus.origins;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.progress.NexusProgressEvent;
import dev.nexus.core.progress.ProgressType;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.origins.event.OriginAbilityEvent;
import dev.nexus.origins.event.OriginLevelUpEvent;
import dev.nexus.origins.menu.EditorMenu;
import dev.nexus.origins.menu.OriginEditMenu;
import dev.nexus.origins.menu.OriginMenu;
import dev.nexus.origins.menu.SelectMenu;
import dev.nexus.origins.menu.StatsMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExhaustionEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerExpChangeEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusOriginsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusOrigins plugin;
    private TestEconomy economy;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        plugin = MockBukkit.load(NexusOrigins.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        for (int i = 0; i < 3; i++) {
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

    private Origin origin(String id) {
        return plugin.catalog().get(id);
    }

    private void become(PlayerMock p, String id) {
        assertEquals(OriginService.ChangeResult.OK, plugin.origins().choose(p, origin(id), true));
    }

    private static Inventory top(PlayerMock p) {
        return p.getOpenInventory().getTopInventory();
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

    private ItemStack find(PlayerMock p, String text) {
        Inventory inv = top(p);
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                return inv.getItem(i);
            }
        }
        return null;
    }

    private void click(PlayerMock p, String text) {
        Inventory inv = top(p);
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, i);
                server.getScheduler().performTicks(1);
                return;
            }
        }
        throw new AssertionError("no item named " + text);
    }

    private double maxHealth(PlayerMock p) {
        return p.getAttribute(Attribute.MAX_HEALTH).getValue();
    }

    @Test
    void tenExampleOriginsLoadWithTheirRules() {
        assertEquals(List.of("human", "elf", "dwarf", "vampire", "werewolf", "angel", "demon", "orc", "shadowborn", "aquatic"),
                plugin.catalog().ids());
        Origin elf = origin("elf");
        assertEquals(2, elf.attributes().size());
        assertEquals(0.1, elf.attributes().get(0).amount(), 1e-9);
        assertEquals(org.bukkit.attribute.AttributeModifier.Operation.ADD_SCALAR, elf.attributes().get(0).operation());
        assertEquals(3, elf.passives().size());
        assertEquals(dev.nexus.core.ability.AbilityType.LEAP, elf.ability("leap").type());
        assertEquals(List.of("elven_bread"), elf.recipes());
        assertEquals(8.2, origin("orc").attributes().get(0).at(2), 1e-9); // 8 + 0.2 per level
        assertEquals(2, plugin.recipes().ids().size());
    }

    @Test
    void newPlayersGetTheSelectionAndItReopensUntilTheyPick() throws Exception {
        PlayerMock p = server.addPlayer("Newbie");
        settle();
        server.getScheduler().performTicks(45);
        assertInstanceOf(SelectMenu.class, top(p).getHolder());
        p.closeInventory();
        server.getScheduler().performTicks(25);
        assertInstanceOf(SelectMenu.class, top(p).getHolder()); // forced
        // Clicking an origin shows its details with strengths and weaknesses, then choosing asks first.
        assertTrue(lore(find(p, "Elf")).contains("Faster movement"), lore(find(p, "Elf")));
        assertTrue(lore(find(p, "Elf")).contains("Can't eat meat"));
        click(p, "Elf");
        assertInstanceOf(OriginMenu.class, top(p).getHolder());
        assertTrue(name(find(p, "Become")).contains("Elf"));
        assertTrue(lore(find(p, "Become")).contains("free"));
        click(p, "Become");
        assertInstanceOf(ConfirmMenu.class, top(p).getHolder());
        click(p, "Confirm");
        settle();
        assertEquals("elf", plugin.origins().origin(p.getUniqueId()).id());
        server.getScheduler().performTicks(25);
        assertFalse(top(p) != null && top(p).getHolder() instanceof SelectMenu);
    }

    @Test
    void switchingCostsMoneyHasACooldownAndRespectsPermissions() throws Exception {
        PlayerMock p = join("Switcher");
        has(run(p, "origin choose human"), "You are now Human");
        has(run(p, "origin choose elf"), "again in"); // any pick starts the switch cooldown
        p.addAttachment(plugin, "nexusorigins.bypass.cooldown", true);
        has(run(p, "origin choose elf"), "Switching costs");
        economy.deposit(p, 1500);
        has(run(p, "origin choose elf"), "You are now Elf");
        assertEquals(500, economy.getBalance(p), 1e-9);
        economy.deposit(p, 1000);
        has(run(p, "origin choose dwarf"), "You are now Dwarf");
        assertEquals(2, plugin.origins().data(p.getUniqueId()).switches);
        p.addAttachment(plugin, "nexusorigins.switch", false);
        has(run(p, "origin choose human"), "can't switch");
        // An origin with a permission can't be picked without it.
        plugin.editor().setPermission("vampire", "origins.vampire");
        PlayerMock q = join("Mortal");
        has(run(q, "origin choose vampire"), "can't become");
    }

    @Test
    void attributesApplyPerOriginAndLevelAndAreRemovedOnSwitch() throws Exception {
        PlayerMock p = join("Body");
        assertEquals(20, maxHealth(p), 1e-9);
        become(p, "elf");
        assertEquals(16, maxHealth(p), 1e-9);
        assertTrue(p.getHealth() <= 16);
        become(p, "orc");
        assertEquals(28, maxHealth(p), 1e-9);
        plugin.origins().setLevel(p, 11);
        assertEquals(30, maxHealth(p), 1e-9); // 8 + 0.2 * 10
        var done = plugin.origins().reset(p.getUniqueId());
        settle();
        assertTrue(done.isDone());
        assertEquals(20, maxHealth(p), 1e-9);
        // Shutdown removes them too (nothing stays in player files).
        become(p, "elf");
        plugin.origins().shutdown();
        assertEquals(20, maxHealth(p), 1e-9);
    }

    @Test
    void conditionalEffectsComeAndGo() throws Exception {
        PlayerMock p = join("Glow");
        become(p, "angel");
        assertNull(p.getPotionEffect(PotionEffectType.SLOW_FALLING));
        p.setSneaking(true);
        plugin.origins().tick();
        assertNotNull(p.getPotionEffect(PotionEffectType.SLOW_FALLING));
        p.setSneaking(false);
        plugin.origins().tick();
        assertNull(p.getPotionEffect(PotionEffectType.SLOW_FALLING));
        become(p, "elf");
        assertNotNull(p.getPotionEffect(PotionEffectType.NIGHT_VISION));
        become(p, "dwarf");
        assertNull(p.getPotionEffect(PotionEffectType.NIGHT_VISION)); // removed on switch
    }

    @Test
    void passiveStrengthsAndWeaknesses() throws Exception {
        PlayerMock angel = join("Angel");
        become(angel, "angel");
        var fall = new EntityDamageEvent(angel, EntityDamageEvent.DamageCause.FALL,
                org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.FALL).build(), 6);
        server.getPluginManager().callEvent(fall);
        assertTrue(fall.isCancelled());
        PlayerMock elf = join("Elf");
        become(elf, "elf");
        var fall2 = new EntityDamageEvent(elf, EntityDamageEvent.DamageCause.FALL,
                org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.FALL).build(), 6);
        server.getPluginManager().callEvent(fall2);
        assertEquals(3, fall2.getDamage(), 1e-9);
        // Elves can't eat meat.
        var eat = new PlayerItemConsumeEvent(elf, new ItemStack(Material.COOKED_BEEF), EquipmentSlot.HAND);
        server.getPluginManager().callEvent(eat);
        assertTrue(eat.isCancelled());
        var bread = new PlayerItemConsumeEvent(elf, new ItemStack(Material.BREAD), EquipmentSlot.HAND);
        server.getPluginManager().callEvent(bread);
        assertFalse(bread.isCancelled());
        // Orcs hit harder, humans learn faster, werewolves get hungry.
        PlayerMock orc = join("Orc");
        become(orc, "orc");
        Zombie z = (Zombie) orc.getWorld().spawnEntity(orc.getLocation(), EntityType.ZOMBIE);
        var hit = new EntityDamageByEntityEvent(orc, z, EntityDamageEvent.DamageCause.ENTITY_ATTACK,
                org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.PLAYER_ATTACK).withCausingEntity(orc)
                        .withDirectEntity(orc).build(), 10);
        server.getPluginManager().callEvent(hit);
        assertEquals(11.5, hit.getDamage(), 1e-9);
        PlayerMock human = join("Human");
        become(human, "human");
        var exp = new PlayerExpChangeEvent(human, 8);
        server.getPluginManager().callEvent(exp);
        assertEquals(10, exp.getAmount());
        PlayerMock wolf = join("Wolf");
        become(wolf, "werewolf");
        var ex = new EntityExhaustionEvent(wolf, EntityExhaustionEvent.ExhaustionReason.SPRINT, 1f);
        server.getPluginManager().callEvent(ex);
        assertEquals(1.5f, ex.getExhaustion(), 1e-6);
        // Vampires heal from melee hits.
        PlayerMock vamp = join("Vamp");
        become(vamp, "vampire");
        vamp.setHealth(10);
        var bite = new EntityDamageByEntityEvent(vamp, z, EntityDamageEvent.DamageCause.ENTITY_ATTACK,
                org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.PLAYER_ATTACK).withCausingEntity(vamp)
                        .withDirectEntity(vamp).build(), 10);
        server.getPluginManager().callEvent(bite);
        assertEquals(11.5, vamp.getHealth(), 1e-6);
    }

    @Test
    void abilitiesUnlockByLevelHaveCooldownsAndCanBeCancelled() throws Exception {
        PlayerMock p = join("Caster");
        become(p, "human");
        p.setHealth(4);
        assertEquals(OriginService.AbilityResult.LOCKED, plugin.origins().useAbility(p, "second_wind"));
        plugin.origins().setLevel(p, 5);
        assertEquals(OriginService.AbilityResult.OK, plugin.origins().useAbility(p, "second_wind"));
        assertEquals(12, p.getHealth(), 1e-9);
        assertEquals(OriginService.AbilityResult.COOLDOWN, plugin.origins().useAbility(p, "second_wind"));
        assertEquals(1, plugin.origins().data(p.getUniqueId()).current().abilityUses);
        // Dash pushes the player; other plugins can cancel abilities.
        PlayerMock d = join("Dasher");
        become(d, "vampire");
        List<String> seen = new ArrayList<>();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void on(OriginAbilityEvent e) {
                seen.add(e.getAbility());
                if (e.getPlayer().getName().equals("Blocked")) {
                    e.setCancelled(true);
                }
            }
        }, plugin);
        assertEquals(OriginService.AbilityResult.OK, plugin.origins().useAbility(d, null)); // first ready ability
        assertTrue(d.getVelocity().length() > 1);
        PlayerMock b = join("Blocked");
        become(b, "vampire");
        assertEquals(OriginService.AbilityResult.CANCELLED, plugin.origins().useAbility(b, "bat_dash"));
        assertEquals(0, plugin.origins().abilityCooldown(b, origin("vampire").ability("bat_dash")));
        assertEquals(List.of("bat_dash", "bat_dash"), seen);
        // Sneak + swap hands uses it.
        PlayerMock s = join("Swapper");
        become(s, "orc");
        plugin.origins().setLevel(s, 3);
        s.setSneaking(true);
        var swap = new org.bukkit.event.player.PlayerSwapHandItemsEvent(s, new ItemStack(Material.AIR), new ItemStack(Material.AIR));
        server.getPluginManager().callEvent(swap);
        assertTrue(swap.isCancelled());
        assertNotNull(s.getPotionEffect(PotionEffectType.STRENGTH));
    }

    @Test
    void originXpFromActionsLevelsUpWithRewards() throws Exception {
        PlayerMock p = join("Learner");
        become(p, "dwarf");
        List<Integer> levels = new ArrayList<>();
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void on(OriginLevelUpEvent e) {
                levels.add(e.getLevel());
            }
        }, plugin);
        for (int i = 0; i < 30; i++) {
            server.getPluginManager().callEvent(new NexusProgressEvent(p, ProgressType.BLOCK_BREAK, "IRON_ORE", 1, p.getLocation(), false, null));
        }
        assertEquals(150, plugin.origins().data(p.getUniqueId()).current().total, 1e-9);
        assertEquals(List.of(2), levels); // 150 XP for level 1 -> 2
        has(drain(p), "level 2");
        // Level 3 unlocks Stoneskin.
        plugin.origins().addXp(p, origin("dwarf"), origin("dwarf").xpFor(2));
        has(drain(p), "New ability: Stoneskin");
        // Reaching level 10 pays the every-10 reward.
        double need = 0;
        for (int lv = 3; lv < 10; lv++) {
            need += origin("dwarf").xpFor(lv);
        }
        plugin.origins().addXp(p, origin("dwarf"), need);
        assertEquals(10, plugin.origins().data(p.getUniqueId()).level());
        assertEquals(500, economy.getBalance(p), 1e-9);
    }

    @Test
    void originRecipesOnlyForTheirOrigin() throws Exception {
        PlayerMock elf = join("Baker");
        become(elf, "elf");
        PlayerMock dwarf = join("Smith");
        become(dwarf, "dwarf");
        NamespacedKey bread = new NamespacedKey(plugin, "origin_elven_bread");
        assertNotNull(server.getRecipe(bread));
        assertTrue(elf.hasDiscoveredRecipe(bread));
        assertFalse(dwarf.hasDiscoveredRecipe(bread));
        assertTrue(plugin.recipes().allowed(elf, server.getRecipe(bread)));
        assertFalse(plugin.recipes().allowed(dwarf, server.getRecipe(bread)));
        assertTrue(plugin.recipes().allowed(dwarf, server.getRecipe(new NamespacedKey(plugin, "origin_dwarven_lantern"))));
        plugin.recipes().unload();
        assertNull(server.getRecipe(bread));
    }

    @Test
    void progressIsSavedAndKeptPerOrigin() throws Exception {
        PlayerMock p = join("Keeper");
        become(p, "elf");
        plugin.origins().setLevel(p, 7);
        become(p, "demon");
        plugin.origins().setLevel(p, 3);
        p.disconnect();
        settle();
        PlayerOrigin back = plugin.origins().repository().load(p.getUniqueId()).get(5, TimeUnit.SECONDS);
        assertEquals("demon", back.origin);
        assertEquals(7, back.progress.get("elf").level);
        assertEquals(3, back.progress.get("demon").level);
        assertEquals(1, back.switches); // the first pick is not a switch
    }

    @Test
    void adminCommandsSetResetAndLevel() throws Exception {
        PlayerMock admin = join("Admin");
        admin.setOp(true);
        PlayerMock t = join("Target");
        has(run(admin, "origin set Target shadowborn"), "Target is now Shadowborn");
        has(drain(t), "An admin made you Shadowborn");
        has(run(admin, "origin setlevel Target 12"), "to 12");
        assertNotNull(t.getPotionEffect(PotionEffectType.NIGHT_VISION));
        String info = run(admin, "origin info Target");
        assertTrue(info.contains("Shadowborn level 12/30"), info);
        assertTrue(info.contains("Blink"), info);
        has(run(admin, "origin xp Target 50"), "Gave 50");
        t.disconnect();
        settle();
        has(run(admin, "origin reset Target"), "Reset the origin of Target");
        PlayerOrigin gone = plugin.origins().repository().load(t.getUniqueId()).get(5, TimeUnit.SECONDS);
        assertNull(gone.origin);
        assertTrue(gone.progress.isEmpty());
        has(run(t, "origin set Admin elf"), "permission");
    }

    @Test
    void placeholdersAndStatistics() throws Exception {
        PlayerMock p = join("Holder");
        become(p, "aquatic");
        plugin.origins().setLevel(p, 4);
        var ph = core.placeholders();
        assertTrue(ph.resolve(p, "origins_name").endsWith("Aquatic"));
        assertEquals("aquatic", ph.resolve(p, "origins_id"));
        assertEquals("4", ph.resolve(p, "origins_level"));
        assertEquals("1", ph.resolve(p, "origins_members_aquatic"));
        assertEquals("0", ph.resolve(p, "origins_ability_riptide_cooldown"));
        plugin.origins().useAbility(p, "riptide");
        assertEquals("10", ph.resolve(p, "origins_ability_riptide_cooldown"));
        // Statistics of an offline player.
        PlayerMock viewer = join("Viewer");
        become(viewer, "human");
        p.disconnect();
        settle();
        StatsMenu menu = new StatsMenu(plugin, viewer, p.getUniqueId(), "Holder");
        menu.open(viewer);
        settle();
        assertTrue(menu.loaded());
        assertTrue(lore(find(viewer, "Aquatic")).contains("Abilities used: 1"), lore(find(viewer, "Aquatic")));
    }

    @Test
    void editorChangesOriginsInGame() throws Exception {
        OriginEditor ed = plugin.editor();
        assertTrue(ed.create("golem"));
        assertFalse(ed.create("golem"));
        assertNotNull(origin("golem"));
        assertTrue(ed.setAttribute("golem", "max_health 10"));
        assertTrue(ed.setAttribute("golem", "movement_speed -20%"));
        assertFalse(ed.setAttribute("golem", "not_an_attribute 3"));
        assertFalse(ed.setAttribute("golem", "max_health lots"));
        assertEquals(2, origin("golem").attributes().size());
        PlayerMock p = join("Rock");
        become(p, "golem");
        assertEquals(30, maxHealth(p), 1e-9);
        assertTrue(ed.setAttribute("golem", "max_health 4"));
        assertEquals(24, maxHealth(p), 1e-9); // re-applied to online players at once
        assertTrue(ed.removeAttribute("golem", "max_health"));
        assertEquals(20, maxHealth(p), 1e-9);
        assertTrue(ed.setAbilityNumber("elf", "leap", "cooldown", 5));
        assertEquals(5, origin("elf").ability("leap").cooldownSeconds());
        assertTrue(ed.setEnabled("golem", false));
        assertNull(origin("golem"));
        assertTrue(ed.delete("golem"));
        assertFalse(ed.exists("golem"));
        // Menus open for admins.
        PlayerMock admin = join("Editor");
        admin.setOp(true);
        run(admin, "origin editor");
        assertInstanceOf(EditorMenu.class, top(admin).getHolder());
        click(admin, "Elf");
        assertInstanceOf(OriginEditMenu.class, top(admin).getHolder());
        assertNotNull(find(admin, "movement_speed"));
        assertNotNull(find(admin, "Forest Leap"));
    }

    @Test
    void abilityCooldownBarIsFullWhenReadyAndEmptyRightAfterUse() throws Exception {
        PlayerMock p = join("Barry");
        Origin origin = plugin.catalog().all().stream().filter(o -> o.abilities().stream().anyMatch(a -> a.cooldownSeconds() > 0))
                .findFirst().orElseThrow();
        Origin.Ability a = origin.abilities().stream().filter(x -> x.cooldownSeconds() > 0).findFirst().orElseThrow();
        String ready = plugin.origins().cooldownBar(p, a);
        core.cooldowns().set(p.getUniqueId(), "nexusorigins:ability:" + a.id(), a.cooldownSeconds() * 1000L);
        String used = plugin.origins().cooldownBar(p, a);
        assertTrue(ready.contains("#5CE1A0") && !ready.contains("dark_gray"), ready);
        assertTrue(used.contains("dark_gray"), used);
    }
}
