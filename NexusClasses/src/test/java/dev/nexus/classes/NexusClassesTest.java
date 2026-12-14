package dev.nexus.classes;

import dev.nexus.combat.NexusCombat;
import dev.nexus.core.NexusCore;
import dev.nexus.core.progress.NexusProgressEvent;
import dev.nexus.core.progress.ProgressType;
import dev.nexus.economy.NexusEconomy;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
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
class NexusClassesTest {

    private ServerMock server;
    private NexusCore core;
    private NexusEconomy economy;
    private NexusClasses plugin;
    private ClassService svc;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = MockBukkit.load(NexusEconomy.class);
        plugin = MockBukkit.load(NexusClasses.class);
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

    private PlayerMock join(String name, double wallet) {
        PlayerMock p = server.addPlayer(name);
        settle();
        settle();
        economy.ledger().set(p.getUniqueId(), name, dev.nexus.economy.Money.fromDouble(wallet, 2), dev.nexus.economy.TxType.ADMIN_SET, dev.nexus.economy.Ledger.Cause.NONE);
        settle();
        assertNotNull(svc.data(p.getUniqueId()), "class data loaded on join");
        return p;
    }

    private void unlockCasting(PlayerMock p) {
        core.cooldowns().clear(p.getUniqueId(), "nexusclasses:swaplock");
    }

    private double wallet(PlayerMock p) {
        return core.economy().getBalance(p);
    }

    private long classModifiers(PlayerMock p) {
        long n = 0;
        for (Attribute a : org.bukkit.Registry.ATTRIBUTE) {
            AttributeInstance inst = p.getAttribute(a);
            if (inst != null) {
                n += inst.getModifiers().stream().filter(m -> m.getKey().getNamespace().equals("nexusclasses")).count();
            }
        }
        return n;
    }

    @Test
    void definitionsLoadWithRolesAndSpecs() {
        assertEquals(4, svc.catalog().size());
        assertEquals(Role.TANK, svc.catalog().get("guardian").role());
        assertEquals(Role.HEALER, svc.catalog().get("cleric").role());
        assertEquals(2, svc.catalog().get("warrior").specs().size());
    }

    @Test
    void choosingAClassAppliesAttributesAndFillsTheLoadout() {
        PlayerMock p = join("Alice", 0);
        double before = p.getAttribute(Attribute.MAX_HEALTH).getValue();
        assertEquals(ClassService.Result.OK, svc.choose(p, "warrior", false));
        assertEquals("warrior", svc.classOf(p.getUniqueId()).id());
        assertEquals(Role.DAMAGE, svc.roleOf(p.getUniqueId()));
        assertEquals(before + 2, p.getAttribute(Attribute.MAX_HEALTH).getValue(), 0.001);
        assertEquals("charge", svc.inSlot(p.getUniqueId(), 0).id());
        assertEquals("cleave", svc.inSlot(p.getUniqueId(), 1).id());
        assertEquals(ClassService.Result.ALREADY, svc.choose(p, "warrior", false));
        assertEquals(ClassService.Result.UNKNOWN, svc.choose(p, "wizard", false));
    }

    @Test
    void pricesSwitchCooldownAndReturningForFree() {
        PlayerMock p = join("Bob", 100);
        svc.choose(p, "warrior", false);
        assertEquals(ClassService.Result.COOLDOWN, svc.choose(p, "guardian", false), "24 hour wait between changes");
        core.cooldowns().clearPersistent(p.getUniqueId(), "nexusclasses:switch");
        assertEquals(ClassService.Result.NO_MONEY, svc.choose(p, "guardian", false));
        assertEquals(100, wallet(p), 0.01, "nothing taken");
        core.cooldowns().clearPersistent(p.getUniqueId(), "nexusclasses:switch");
        economy.ledger().set(p.getUniqueId(), "Bob", dev.nexus.economy.Money.fromDouble(1000, 2), dev.nexus.economy.TxType.ADMIN_SET, dev.nexus.economy.Ledger.Cause.NONE);
        settle();
        assertEquals(ClassService.Result.OK, svc.choose(p, "guardian", false));
        assertEquals(750, wallet(p), 0.01);
        core.cooldowns().clearPersistent(p.getUniqueId(), "nexusclasses:switch");
        assertEquals(ClassService.Result.OK, svc.choose(p, "warrior", false), "back to a class you owned is free");
        assertEquals(750, wallet(p), 0.01);
        assertEquals(1, classModifiers(p) > 0 ? 1 : 0, "modifiers belong to the warrior now");
    }

    @Test
    void anAbilityRunsOnlyAfterTheSwapLockAndThenKeepsItsCooldown() {
        PlayerMock p = join("Cara", 0);
        svc.choose(p, "warrior", false);
        assertEquals(ClassService.Result.SWAP_LOCK, svc.cast(p, 0).result(), "just chose the class");
        unlockCasting(p);
        assertEquals(ClassService.Result.OK, svc.cast(p, 0).result());
        ClassService.Cast again = svc.cast(p, 0);
        assertEquals(ClassService.Result.ABILITY_COOLDOWN, again.result());
        assertTrue(again.waitMs() > 0);
        assertTrue(core.cooldowns().remaining(p.getUniqueId(), "nexusclasses:warrior:charge") > 0);
        assertEquals(ClassService.Result.LOCKED, svc.cast(p, 1).result(), "cleave needs level 5");
    }

    @Test
    void switchingClassDoesNotResetAnAbilityCooldown() {
        PlayerMock p = join("Dan", 5000);
        svc.choose(p, "warrior", false);
        unlockCasting(p);
        svc.cast(p, 0);
        core.cooldowns().clearPersistent(p.getUniqueId(), "nexusclasses:switch");
        svc.choose(p, "guardian", false);
        core.cooldowns().clearPersistent(p.getUniqueId(), "nexusclasses:switch");
        svc.choose(p, "warrior", false);
        unlockCasting(p);
        assertEquals(ClassService.Result.ABILITY_COOLDOWN, svc.cast(p, 0).result(), "the warrior's charge is still cooling down");
    }

    @Test
    void xpFromProgressEventsRaisesLevelsAndUnlocksAbilities() {
        PlayerMock p = join("Eve", 0);
        svc.choose(p, "warrior", false);
        unlockCasting(p);
        for (int i = 0; i < 40; i++) {
            server.getPluginManager().callEvent(new NexusProgressEvent(p, ProgressType.MOB_KILL, "ZOMBIE", 1, p.getLocation(), false, null));
        }
        // 40 kills * 4 xp = 160: level 1 needs 100, level 2 needs 135 -> level 2
        assertEquals(2, svc.levelOf(p.getUniqueId()));
        svc.addXp(p, 2000);
        assertTrue(svc.levelOf(p.getUniqueId()) >= 5);
        assertEquals(ClassService.Result.FAILED, svc.cast(p, 1).result(), "cleave is open but nothing is around, so no cooldown starts");
        assertEquals(0, core.cooldowns().remaining(p.getUniqueId(), "nexusclasses:warrior:cleave"));
        p.getWorld().spawnEntity(p.getLocation().add(1, 0, 0), org.bukkit.entity.EntityType.ZOMBIE);
        assertEquals(ClassService.Result.OK, svc.cast(p, 1).result(), "with a target it works");
        assertTrue(core.cooldowns().remaining(p.getUniqueId(), "nexusclasses:warrior:cleave") > 0);
    }

    @Test
    void blocksPlacedByPlayersGiveNoXp() {
        PlayerMock p = join("Finn", 0);
        svc.choose(p, "warrior", false);
        double before = svc.data(p.getUniqueId()).current().total;
        server.getPluginManager().callEvent(new NexusProgressEvent(p, ProgressType.BLOCK_BREAK, "STONE", 1, p.getLocation(), true, null));
        assertEquals(before, svc.data(p.getUniqueId()).current().total, 0.0001);
    }

    @Test
    void levelAndLoadoutSurviveAReconnect() {
        PlayerMock p = join("Gus", 0);
        svc.choose(p, "ranger", true);
        svc.addXp(p, 5000);
        int level = svc.levelOf(p.getUniqueId());
        assertTrue(level > 3);
        assertEquals(ClassService.Result.OK, svc.assign(p, 2, "sprint"));
        assertEquals("sprint", svc.inSlot(p.getUniqueId(), 2).id());
        assertNull(svc.inSlot(p.getUniqueId(), 0), "sprint moved out of slot 1 into slot 3: one ability, one slot");
        p.disconnect();
        settle();
        assertNull(svc.data(p.getUniqueId()), "memory freed on quit");
        server.addPlayer(p);
        PlayerMock back = p;
        settle();
        settle();
        assertEquals("ranger", svc.classOf(back.getUniqueId()).id());
        assertEquals(level, svc.levelOf(back.getUniqueId()));
        assertEquals("sprint", svc.inSlot(back.getUniqueId(), 2).id());
    }

    @Test
    void specialisationNeedsTheLevelAndAChangeCostsMoney() {
        PlayerMock p = join("Hana", 2000);
        svc.choose(p, "warrior", false);
        assertEquals(ClassService.Result.LOW_LEVEL, svc.chooseSpec(p, "berserker", false));
        svc.addXp(p, 100000);
        assertEquals(30, svc.levelOf(p.getUniqueId()));
        assertEquals(ClassService.Result.NO_SPEC, svc.chooseSpec(p, "paladin", false));
        assertEquals(ClassService.Result.OK, svc.chooseSpec(p, "berserker", false));
        assertEquals(2000, wallet(p), 0.01, "the first choice is free");
        assertTrue(svc.abilitiesOf(p.getUniqueId()).stream().anyMatch(a -> a.id().equals("rage")));
        assertEquals(ClassService.Result.ALREADY, svc.chooseSpec(p, "berserker", false));
        assertEquals(ClassService.Result.OK, svc.chooseSpec(p, "duelist", false));
        assertEquals(1500, wallet(p), 0.01, "changing costs 500");
        assertFalse(svc.abilitiesOf(p.getUniqueId()).stream().anyMatch(a -> a.id().equals("rage")), "abilities of the old spec are gone");
    }

    @Test
    void modifiersAreRemovedOnQuitAndOnShutdown() {
        PlayerMock p = join("Ivy", 0);
        svc.choose(p, "guardian", true);
        assertTrue(classModifiers(p) > 0);
        svc.clearAll();
        assertEquals(0, classModifiers(p), "taken off for a reload or shutdown");
        svc.apply(p);
        assertTrue(classModifiers(p) > 0);
        svc.unload(p);
        assertEquals(0, classModifiers(p));
    }

    @Test
    void attributeCapsLimitWhatAClassCanAdd() {
        PlayerMock p = join("Jon", 0);
        plugin.settingsFile().set("caps.attributes.max_health", 3.0);
        svc.update(svc.catalog(), ClassSettings.from(plugin.settingsFile()));
        double base = p.getAttribute(Attribute.MAX_HEALTH).getValue();
        svc.choose(p, "guardian", true);
        svc.addXp(p, 100000); // level 30 would give 4 + 0.3 * 29 = 12.7
        assertEquals(base + 3, p.getAttribute(Attribute.MAX_HEALTH).getValue(), 0.001);
    }

    @Test
    void meleeDamageIsScaledByTheClassAndTheWeaponTraining() {
        PlayerMock p = join("Kay", 0);
        svc.choose(p, "warrior", true);
        Zombie z = (Zombie) p.getWorld().spawnEntity(p.getLocation(), org.bukkit.entity.EntityType.ZOMBIE);
        p.getInventory().setItemInMainHand(new ItemStack(Material.IRON_SWORD));
        EntityDamageByEntityEvent trained = hit(p, z, 10);
        assertEquals(11.0, trained.getDamage(), 0.01, "trained with swords, class multiplier 1.1");
        p.getInventory().setItemInMainHand(new ItemStack(Material.BOW));
        // bow is not in the warrior's list: 1.1 * 0.7
        EntityDamageByEntityEvent untrained = hit(p, z, 10);
        assertEquals(7.7, untrained.getDamage(), 0.01);
        plugin.settingsFile().set("caps.damage-multiplier", 1.05);
        svc.update(svc.catalog(), ClassSettings.from(plugin.settingsFile()));
        p.getInventory().setItemInMainHand(new ItemStack(Material.IRON_SWORD));
        assertEquals(10.5, hit(p, z, 10).getDamage(), 0.01, "capped");
    }

    private EntityDamageByEntityEvent hit(PlayerMock p, Zombie z, double damage) {
        EntityDamageByEntityEvent e = new EntityDamageByEntityEvent(p, z, EntityDamageEvent.DamageCause.ENTITY_ATTACK,
                org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.PLAYER_ATTACK).build(), damage);
        server.getPluginManager().callEvent(e);
        return e;
    }

    @Test
    void abilityDamageAndHealingAreScaledAndCapped() {
        PlayerMock p = join("Lou", 0);
        svc.choose(p, "warrior", true);
        ClassDef def = svc.classOf(p.getUniqueId());
        ClassDef.AbilityDef cleave = def.ability("cleave");
        assertEquals(5.5, (Double) svc.scaled(p, def, cleave).params().get("damage"), 0.01, "5 * class multiplier 1.1 at level 1");
        svc.addXp(p, 100000);
        double high = (Double) svc.scaled(p, def, cleave).params().get("damage");
        assertTrue(high > 5.5);
        plugin.settingsFile().set("caps.ability-damage", 6.0);
        svc.update(svc.catalog(), ClassSettings.from(plugin.settingsFile()));
        assertEquals(6.0, (Double) svc.scaled(p, def, cleave).params().get("damage"), 0.001);
        ClassDef.AbilityDef heal = def.ability("second_wind");
        plugin.settingsFile().set("caps.heal", 2.0);
        svc.update(svc.catalog(), ClassSettings.from(plugin.settingsFile()));
        assertEquals(2.0, (Double) svc.scaled(p, def, heal).params().get("amount"), 0.001);
    }

    @Test
    void simulationGivesTheSameOutputEveryTime() {
        ClassDef def = svc.catalog().get("guardian");
        List<String> a = svc.simulate(def, 15);
        List<String> b = svc.simulate(def, 15);
        assertEquals(a, b);
        assertTrue(a.get(0).contains("Guardian level 15"));
        assertTrue(a.stream().anyMatch(l -> l.contains("max_health")));
        assertTrue(a.stream().anyMatch(l -> l.contains("taunting_roar")), "unlocks at level 10: " + a);
        assertTrue(svc.simulate(def, 8).stream().noneMatch(l -> l.contains("taunting_roar")), "not shown below its unlock level");
        assertNotEquals(a, svc.simulate(def, 3), "levels differ");
    }

    @Test
    void anOriginThatCannotTakeAClassIsRefused() {
        PlayerMock p = join("Max", 5000);
        core.placeholders().register("origins", (player, params) -> params.equals("id") ? "human" : null);
        plugin.reload();
        var defs = core.configs().loadContent(plugin, "classes.yml");
        defs.set("classes.guardian.incompatible-origins", List.of("human"));
        svc.update(ClassCatalog.load(defs, plugin.getLogger()), svc.settings());
        assertEquals(ClassService.Result.ORIGIN, svc.choose(p, "guardian", false));
        assertEquals(ClassService.Result.OK, svc.choose(p, "guardian", true), "an admin can still set it");
    }

    @Test
    void combatBlocksAClassChange() {
        NexusCombat combat = MockBukkit.load(NexusCombat.class);
        server.getScheduler().performTicks(1);
        PlayerMock a = join("Ned", 5000);
        PlayerMock b = join("Oma", 0);
        svc.choose(a, "warrior", false);
        core.cooldowns().clearPersistent(a.getUniqueId(), "nexusclasses:switch");
        combat.combat().tag(a, b);
        assertEquals(ClassService.Result.IN_COMBAT, svc.choose(a, "guardian", false));
        assertEquals("warrior", svc.classOf(a.getUniqueId()).id());
    }

    @Test
    void regionsThatDenyClassAbilitiesStopTheCast() {
        PlayerMock p = join("Pia", 0);
        svc.choose(p, "ranger", true);
        unlockCasting(p);
        core.regions().setProvider(new DenyAllRegions());
        assertEquals(ClassService.Result.REGION, svc.cast(p, 0).result());
        core.regions().clearProvider(null);
    }

    @Test
    void menusOpenAndTheSlotButtonCasts() {
        PlayerMock p = join("Quin", 5000);
        p.performCommand("class");
        assertInstanceOf(dev.nexus.classes.menu.ClassMenu.class, p.getOpenInventory().getTopInventory().getHolder(false));
        p.closeInventory();
        svc.choose(p, "ranger", true);
        unlockCasting(p);
        p.performCommand("class");
        var menu = (dev.nexus.menus.Menu) p.getOpenInventory().getTopInventory().getHolder(false);
        int slot = dev.nexus.menus.MenuTemplate.from(plugin.menus().getSection("class")).slots('1').get(0);
        menu.performClick(p, slot);
        settle();
        assertTrue(core.cooldowns().remaining(p.getUniqueId(), "nexusclasses:ranger:sprint") > 0, "left click on slot 1 cast sprint");
        p.closeInventory();
        p.performCommand("class list");
        assertInstanceOf(dev.nexus.classes.menu.PickerMenu.class, p.getOpenInventory().getTopInventory().getHolder(false));
    }

    @Test
    void sneakAndSwapHandsCastsTheSelectedSlotAndTheFocusItemWorks() {
        PlayerMock p = join("Ray", 0);
        svc.choose(p, "ranger", true);
        unlockCasting(p);
        svc.select(p, 0);
        p.setSneaking(true);
        var swap = new org.bukkit.event.player.PlayerSwapHandItemsEvent(p, new ItemStack(Material.AIR), new ItemStack(Material.AIR));
        server.getPluginManager().callEvent(swap);
        assertTrue(swap.isCancelled(), "swap is taken over for casting");
        assertTrue(core.cooldowns().remaining(p.getUniqueId(), "nexusclasses:ranger:sprint") > 0);
        // focus item: sneak + right click picks the next slot
        ItemStack wand = plugin.listener().wand();
        p.getInventory().setItemInMainHand(wand);
        server.getPluginManager().callEvent(new org.bukkit.event.player.PlayerInteractEvent(p, org.bukkit.event.block.Action.RIGHT_CLICK_AIR, wand, null, org.bukkit.block.BlockFace.SELF, org.bukkit.inventory.EquipmentSlot.HAND));
        assertEquals(1, svc.selected(p.getUniqueId()));
    }

    @Test
    void adminCommandsNeedThePermission() {
        PlayerMock p = join("Sam", 0);
        PlayerMock victim = join("Tia", 0);
        p.performCommand("class set Tia warrior");
        assertNull(svc.classOf(victim.getUniqueId()));
        p.addAttachment(plugin, "nexusclasses.admin", true);
        p.performCommand("class set Tia warrior");
        assertEquals("warrior", svc.classOf(victim.getUniqueId()).id());
        p.performCommand("class reset Tia");
        settle();
        settle();
        assertNull(svc.classOf(victim.getUniqueId()));
    }

    private static final class DenyAllRegions implements dev.nexus.core.region.RegionProvider {
        @Override
        public String name() {
            return "test";
        }

        @Override
        public List<dev.nexus.core.region.RegionInfo> regionsAt(org.bukkit.Location location) {
            return List.of();
        }

        @Override
        public java.util.Optional<Boolean> state(org.bukkit.Location location, String flag, org.bukkit.entity.Player player) {
            return java.util.Optional.of(false);
        }

        @Override
        public String overlap(org.bukkit.World world, int minX, int minZ, int maxX, int maxZ) {
            return null;
        }

        @Override
        public boolean exists(String world, String id) {
            return false;
        }

        @Override
        public boolean define(dev.nexus.core.region.RegionSpec spec) {
            return false;
        }
    }

    @Test
    void theClassAbilitiesFlagOfARegionBlocksCastsWithoutACooldown() {
        PlayerMock p = join("Ivy", 0);
        svc.choose(p, "warrior", true);
        unlockCasting(p);
        core.regions().setProvider(new dev.nexus.core.region.RegionProvider() {
            public String name() {
                return "test";
            }

            public List<dev.nexus.core.region.RegionInfo> regionsAt(org.bukkit.Location location) {
                return List.of();
            }

            public java.util.Optional<Boolean> state(org.bukkit.Location location, String flag, org.bukkit.entity.Player player) {
                return flag.equals("class-abilities") ? java.util.Optional.of(false) : java.util.Optional.empty();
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
        });
        assertEquals(ClassService.Result.REGION, svc.cast(p, 0).result());
        assertEquals(0, core.cooldowns().remaining(p.getUniqueId(), "nexusclasses:warrior:charge"));
    }
}
