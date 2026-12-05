package dev.nexus.cosmetics;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.cosmetics.menu.CosmeticsMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Fox;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.permissions.PermissionAttachment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusCosmeticsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusCosmetics plugin;
    private TestEconomy economy;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        plugin = MockBukkit.load(NexusCosmetics.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        for (int i = 0; i < 4; i++) {
            org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
            server.getScheduler().performTicks(1);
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

    private Cosmetic c(String id) {
        return plugin.catalog().get(id);
    }

    private static String name(ItemStack item) {
        return item == null || item.getItemMeta() == null || item.getItemMeta().displayName() == null
                ? "" : TextFormatter.plain(item.getItemMeta().displayName());
    }

    private static String lore(ItemStack item) {
        if (item == null || item.lore() == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        item.lore().forEach(l -> sb.append(TextFormatter.plain(l)).append(" / "));
        return sb.toString();
    }

    private ItemStack find(PlayerMock p, String text) {
        Inventory inv = p.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                return inv.getItem(i);
            }
        }
        return null;
    }

    private void click(PlayerMock p, String text) throws Exception {
        Inventory inv = p.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, i);
                settle();
                return;
            }
        }
        throw new AssertionError("no item named " + text);
    }

    private void perm(PlayerMock p, String node, boolean value) {
        PermissionAttachment a = p.addAttachment(plugin);
        a.setPermission(node, value);
    }

    private static void optional(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException ignored) {
            // not implemented by the test server
        }
    }

    @Test
    void exampleCosmeticsLoadAndBrokenOnesAreSkipped() throws Exception {
        assertEquals(16, plugin.catalog().size());
        assertEquals(4, plugin.catalog().of(CosmeticType.PARTICLE).size());
        assertEquals(3, plugin.catalog().of(CosmeticType.TRAIL).size());
        assertEquals(2, plugin.catalog().of(CosmeticType.JOIN).size());
        assertEquals(2, plugin.catalog().of(CosmeticType.KILL).size());
        assertEquals(2, plugin.catalog().of(CosmeticType.VICTORY).size());
        assertEquals(3, plugin.catalog().of(CosmeticType.PET).size());
        Cosmetic halo = c("flame-halo");
        assertEquals(Cosmetic.Unlock.PURCHASE, halo.unlock());
        assertEquals(2500, halo.price());
        assertEquals("nexuscosmetics.cosmetic.flame-halo", halo.permission());
        assertEquals(EffectSpec.Shape.HALO, halo.effect().shape());
        assertEquals(org.bukkit.Particle.DustTransition.class, c("rainbow-trail").effect().data().getClass());
        assertNotNull(c("firework-entrance").effect().firework());
        assertTrue(c("thunder-strike").effect().lightning());
        assertEquals(org.bukkit.entity.EntityType.FOX, c("snow-fox-pet").pet().entity());
        assertEquals("SNOW", c("snow-fox-pet").pet().variant());

        var raw = plugin.cosmeticsFile().raw();
        raw.set("cosmetics.bad-particle.type", "particle");
        raw.set("cosmetics.bad-particle.effect.particle", "NOT_A_PARTICLE");
        raw.set("cosmetics.bad-type.type", "hat");
        raw.set("cosmetics.bad-pet.type", "pet");
        raw.set("cosmetics.bad-pet.pet.entity", "ARMOR_STAND");
        raw.set("cosmetics.no-price.type", "trail");
        raw.set("cosmetics.no-price.unlock", "purchase");
        raw.set("cosmetics.no-price.effect.particle", "FLAME");
        raw.set("cosmetics.bad-color.type", "trail");
        raw.set("cosmetics.bad-color.effect.particle", "DUST");
        raw.set("cosmetics.bad-color.effect.color", "purple");
        raw.set("cosmetics.good-one.type", "trail");
        raw.set("cosmetics.good-one.unlock", "free");
        raw.set("cosmetics.good-one.effect.particle", "CLOUD");
        CosmeticCatalog reloaded = CosmeticCatalog.load(plugin.cosmeticsFile(), plugin.getLogger());
        assertEquals(17, reloaded.size(), "only the valid new cosmetic is added");
        assertNotNull(reloaded.get("good-one"));
        assertNull(reloaded.get("bad-particle"));
        assertNull(reloaded.get("bad-pet"));
        assertNull(reloaded.get("no-price"));
        assertNull(reloaded.get("bad-color"));
    }

    @Test
    void ownershipFreePermissionAndTypePermissions() throws Exception {
        PlayerMock p = join("Ann");
        CosmeticService s = plugin.cosmetics();
        assertTrue(s.owns(p, c("cherry-cloud")), "free");
        assertFalse(s.owns(p, c("arcane-aura")), "permission only");
        assertFalse(s.owns(p, c("flame-halo")), "purchase");
        perm(p, "nexuscosmetics.cosmetic.arcane-aura", true);
        assertTrue(s.owns(p, c("arcane-aura")));
        assertEquals(CosmeticService.EquipResult.NOT_OWNED, s.equip(p, c("flame-halo")));
        assertEquals(CosmeticService.EquipResult.OK, s.equip(p, c("arcane-aura")));
        assertEquals("arcane-aura", s.active(p, CosmeticType.PARTICLE).id());
        // Denying the type hides the equipped one and refuses new ones.
        perm(p, "nexuscosmetics.type.particle", false);
        assertNull(s.active(p, CosmeticType.PARTICLE));
        assertEquals(CosmeticService.EquipResult.TYPE_DENIED, s.equip(p, c("cherry-cloud")));
        assertTrue(run(p, "cosmetics equip cherry-cloud").contains("can't use Particle effect"));
        // Losing the permission means it is no longer shown either.
        PlayerMock q = join("Ben");
        PermissionAttachment a = q.addAttachment(plugin);
        a.setPermission("nexuscosmetics.cosmetic.angel-wings", true);
        assertEquals(CosmeticService.EquipResult.OK, s.equip(q, c("angel-wings")));
        a.unsetPermission("nexuscosmetics.cosmetic.angel-wings");
        assertNull(s.active(q, CosmeticType.PARTICLE));
        assertEquals("angel-wings", s.equipped(q, CosmeticType.PARTICLE).id(), "the choice is kept for when it comes back");
    }

    @Test
    void buyingTakesMoneyStoresTheUnlockAndSurvivesRejoin() throws Exception {
        PlayerMock p = join("Cat");
        economy.balances.put(p.getUniqueId(), 3000.0);
        plugin.settingsFile().raw().set("purchase.confirm", false);
        String out = run(p, "cosmetics buy flame-halo");
        assertTrue(out.contains("You bought Flame Halo"), out);
        assertEquals(500.0, economy.balances.get(p.getUniqueId()), 0.001);
        assertTrue(plugin.cosmetics().owns(p, c("flame-halo")));
        assertEquals("flame-halo", plugin.cosmetics().active(p, CosmeticType.PARTICLE).id(), "bought cosmetics are equipped");
        assertTrue(run(p, "cosmetics buy flame-halo").contains("already own"));
        assertEquals(500.0, economy.balances.get(p.getUniqueId()), 0.001, "nothing taken twice");
        assertTrue(run(p, "cosmetics buy soul-trail").contains("You need"), "not enough money");
        assertTrue(run(p, "cosmetics buy arcane-aura").contains("can't be bought"));
        assertEquals(1, core.audit().recent(10, "Cat").get(5, TimeUnit.SECONDS).size(), "purchase in the admin log");
        // Rejoin: unlock and choice come back from the database.
        p.disconnect();
        settle();
        assertFalse(plugin.cosmetics().isLoaded(p));
        p.reconnect();
        settle();
        assertTrue(plugin.cosmetics().owns(p, c("flame-halo")));
        assertEquals("flame-halo", plugin.cosmetics().active(p, CosmeticType.PARTICLE).id());
    }

    @Test
    void buyingThroughTheMenuAsksForConfirmation() throws Exception {
        PlayerMock p = join("Dan");
        economy.balances.put(p.getUniqueId(), 10000.0);
        p.performCommand("cosmetics");
        settle();
        assertInstanceOf(CosmeticsMenu.class, p.getOpenInventory().getTopInventory().getHolder());
        assertTrue(lore(find(p, "Trails")).contains("Owned: 1/3"), lore(find(p, "Trails")));
        click(p, "Trails");
        assertTrue(lore(find(p, "Soul Trail")).contains("Locked"), lore(find(p, "Soul Trail")));
        assertTrue(lore(find(p, "Heart Trail")).contains("Owned"));
        click(p, "Soul Trail");
        assertNotNull(find(p, "Buy for"), "buy button for a buyable cosmetic");
        assertNotNull(find(p, "Locked"), "no equip button while locked");
        click(p, "Buy for");
        assertNotNull(find(p, "Confirm"));
        click(p, "Confirm");
        settle();
        assertEquals(8500.0, economy.balances.get(p.getUniqueId()), 0.001);
        assertNotNull(find(p, "Unequip"), "back on the cosmetic, now equipped");
        assertNull(find(p, "Buy for"));
        click(p, "Unequip");
        assertNull(plugin.cosmetics().active(p, CosmeticType.TRAIL));
        click(p, "Equip");
        assertEquals("soul-trail", plugin.cosmetics().active(p, CosmeticType.TRAIL).id());
    }

    @Test
    void loopingEffectsAreDrawnForOwnerAndNearbyPlayersUnlessHidden() throws Exception {
        PlayerMock owner = join("Eve");
        PlayerMock near = join("Fay");
        PlayerMock far = join("Gus");
        Location base = new Location(server.getWorld("world"), 0, 64, 0);
        owner.teleport(base);
        near.teleport(base.clone().add(5, 0, 0));
        far.teleport(base.clone().add(200, 0, 0));
        perm(owner, "nexuscosmetics.cosmetic.arcane-aura", true);
        plugin.cosmetics().equip(owner, c("arcane-aura")); // helix with 2 points, 1 particle each
        plugin.engine().update();
        assertEquals(4, plugin.engine().lastParticles(), "owner and the nearby player, not the far one");
        String hid = run(near, "cosmetics hide");
        assertTrue(hid.contains("hidden"), hid);
        plugin.engine().update();
        assertEquals(2, plugin.engine().lastParticles(), "only the owner after the other hid cosmetics");
        // Invisible owners show nothing.
        owner.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.INVISIBILITY, 200, 0));
        plugin.engine().update();
        assertEquals(0, plugin.engine().lastParticles());
        owner.removePotionEffect(org.bukkit.potion.PotionEffectType.INVISIBILITY);
        // The budget caps an update.
        plugin.settingsFile().raw().set("engine.max-particles-per-tick", 1);
        plugin.engine().update();
        assertTrue(plugin.engine().lastParticles() <= 2);
        // Disabled worlds show nothing and refuse equipping.
        plugin.settingsFile().raw().set("engine.max-particles-per-tick", 4000);
        plugin.settingsFile().raw().set("engine.disabled-worlds", List.of("world"));
        plugin.engine().update();
        assertEquals(0, plugin.engine().lastParticles());
        assertEquals(CosmeticService.EquipResult.DISABLED_WORLD, plugin.cosmetics().equip(owner, c("cherry-cloud")));
    }

    @Test
    void trailsOnlyShowWhileMoving() throws Exception {
        PlayerMock p = join("Hal");
        p.teleport(new Location(server.getWorld("world"), 0, 64, 0));
        plugin.cosmetics().equip(p, c("heart-trail")); // interval 3
        plugin.engine().update();
        int total = 0;
        for (int i = 0; i < 6; i++) {
            plugin.engine().update();
            total += plugin.engine().lastParticles();
        }
        assertEquals(0, total, "standing still");
        for (int i = 0; i < 6; i++) {
            p.teleport(p.getLocation().add(0.5, 0, 0));
            plugin.engine().update();
            total += plugin.engine().lastParticles();
        }
        assertTrue(total >= 1, "moving leaves a trail");
    }

    @Test
    void joinKillAndVictoryEffectsPlay() throws Exception {
        PlayerMock p = join("Ivy");
        plugin.cosmetics().equip(p, c("portal-arrival"));
        plugin.cosmetics().equip(p, c("blood-burst"));
        plugin.cosmetics().equip(p, c("notes-victory"));
        // Join effect on the next join.
        p.disconnect();
        settle();
        p.reconnect();
        settle();
        assertEquals(1, plugin.engine().animationCount(), "join animation running");
        plugin.engine().update();
        assertTrue(plugin.engine().lastParticles() > 0);
        for (int i = 0; i < 20; i++) {
            plugin.engine().update();
        }
        assertEquals(0, plugin.engine().animationCount(), "animation ends after its duration");
        // PvP kill: kill effect where the victim fell and the victory effect.
        PlayerMock victim = join("Jay");
        victim.setKiller(p);
        victim.setHealth(0); // the death event is synchronous; check before the engine runs the 1-tick burst
        assertEquals(2, plugin.engine().animationCount(), "kill effect and victory effect");
        // Victory cooldown, and the admin command ignoring it.
        assertFalse(plugin.cosmetics().victory(p, false));
        p.setOp(true);
        assertTrue(run(p, "cosmetics victory Ivy").contains("Played the victory effect of Ivy"));
        assertTrue(run(p, "cosmetics victory Jay").contains("Jay has no victory effect"));
    }

    @Test
    void cosmeticFireworksDoNoDamage() throws Exception {
        PlayerMock p = join("Kim");
        perm(p, "nexuscosmetics.cosmetic.firework-entrance", true);
        Cosmetic c = c("firework-entrance");
        Firework[] fw = new Firework[1];
        optional(() -> {
            plugin.engine().play(p.getUniqueId(), c.effect(), p.getLocation(), null);
            fw[0] = p.getWorld().getEntitiesByClass(Firework.class).stream().findFirst().orElse(null);
        });
        if (fw[0] == null) {
            throw new AssertionError("the firework was not spawned");
        }
        var event = new org.bukkit.event.entity.EntityDamageByEntityEvent(fw[0], p, EntityDamageEvent.DamageCause.ENTITY_EXPLOSION,
                org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.FIREWORKS).build(), 5);
        server.getPluginManager().callEvent(event);
        assertTrue(event.isCancelled());
    }

    @Test
    void petsSpawnFollowAreProtectedAndGoAway() throws Exception {
        PlayerMock p = join("Lou");
        p.teleport(new Location(server.getWorld("world"), 0, 64, 0));
        assertTrue(run(p, "cosmetics equip snow-fox-pet").contains("don't own"));
        p.setOp(true);
        assertTrue(run(p, "cosmetics give Lou snow-fox-pet").contains("Gave Snow Fox to Lou"));
        p.setOp(false);
        assertTrue(run(p, "cosmetics equip snow-fox-pet").contains("Equipped Snow Fox"));
        Mob pet = plugin.pets().petOf(p.getUniqueId());
        assertNotNull(pet);
        Fox fox = assertInstanceOf(Fox.class, pet);
        assertEquals(Fox.Type.SNOW, fox.getFoxType());
        assertFalse(fox.isAdult());
        assertTrue(fox.isInvulnerable());
        assertFalse(fox.isPersistent());
        assertTrue(plugin.pets().isPet(fox));
        assertTrue(TextFormatter.plain(fox.customName()).contains("Lou's snow fox"));
        var damage = new EntityDamageEvent(fox, EntityDamageEvent.DamageCause.ENTITY_ATTACK,
                org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.PLAYER_ATTACK).build(), 4);
        server.getPluginManager().callEvent(damage);
        assertTrue(damage.isCancelled(), "pets can't be hurt");
        var interact = new org.bukkit.event.player.PlayerInteractEntityEvent(p, fox);
        server.getPluginManager().callEvent(interact);
        assertTrue(interact.isCancelled(), "pets can't be used");
        // Far away: teleported back next to the owner.
        p.teleport(new Location(server.getWorld("world"), 100, 64, 0));
        plugin.engine().update();
        assertTrue(fox.getLocation().distance(p.getLocation()) < 5, "teleported to the owner");
        // Unequip removes it; quitting removes it.
        run(p, "cosmetics unequip pet");
        assertNull(plugin.pets().petOf(p.getUniqueId()));
        assertFalse(fox.isValid());
        run(p, "cosmetics equip snow-fox-pet");
        Mob second = plugin.pets().petOf(p.getUniqueId());
        assertNotNull(second);
        p.disconnect();
        settle();
        assertFalse(second.isValid());
        assertEquals(0, plugin.pets().count());
        // Leftovers without an owner are swept.
        Fox stray = server.getWorld("world").spawn(new Location(server.getWorld("world"), 5, 64, 5), Fox.class,
                f -> f.getPersistentDataContainer().set(new org.bukkit.NamespacedKey(plugin, "pet"),
                        org.bukkit.persistence.PersistentDataType.STRING, "x"));
        assertEquals(1, plugin.pets().sweep(List.of(stray)));
        assertFalse(stray.isValid());
    }

    @Test
    void takingAStoredUnlockUnequipsIt() throws Exception {
        PlayerMock admin = join("Max");
        admin.setOp(true);
        PlayerMock p = join("Ned");
        assertTrue(run(admin, "cosmetics give Ned angel-wings").contains("Gave Angel Wings to Ned"));
        assertTrue(drain(p).contains("You unlocked Angel Wings"));
        assertTrue(run(admin, "cosmetics give Ned angel-wings").contains("already owns"));
        plugin.cosmetics().equip(p, c("angel-wings"));
        assertTrue(run(admin, "cosmetics take Ned angel-wings").contains("Took Angel Wings from Ned"));
        assertNull(plugin.cosmetics().equipped(p, CosmeticType.PARTICLE));
        assertTrue(run(admin, "cosmetics take Ned angel-wings").contains("doesn't own"));
        assertTrue(run(admin, "cosmetics give Nobody angel-wings").contains("No player named"));
        assertTrue(run(admin, "cosmetics give Ned nope").contains("no cosmetic called"));
        // Offline players can be given cosmetics too.
        p.disconnect();
        settle();
        assertTrue(run(admin, "cosmetics give Ned fox-pet").contains("Gave Fox Kit to Ned"));
        assertEquals(List.of("fox-pet"), plugin.cosmetics().repository().owned(p.getUniqueId()).get(5, TimeUnit.SECONDS)
                .stream().toList());
        // Non-staff can't.
        PlayerMock other = join("Oli");
        assertTrue(run(other, "cosmetics give Oli fox-pet").contains("permission"));
    }

    @Test
    void previewsAreOnlyForTheViewer() throws Exception {
        PlayerMock p = join("Pam");
        PlayerMock other = join("Quin");
        p.teleport(new Location(server.getWorld("world"), 0, 64, 0));
        other.teleport(new Location(server.getWorld("world"), 2, 64, 0));
        assertTrue(run(p, "cosmetics preview angel-wings").contains("") );
        int sent = 0;
        for (int i = 0; i < 4; i++) {
            plugin.engine().update();
            sent += plugin.engine().lastParticles();
        }
        assertTrue(sent > 0 && sent <= 22, "wings drawn once, for the viewer only: " + sent);
        assertTrue(run(p, "cosmetics preview cherry-cloud").contains("Wait for the current preview"));
        assertNull(plugin.cosmetics().active(p, CosmeticType.PARTICLE), "previewing doesn't equip");
        for (int i = 0; i < 70; i++) {
            plugin.engine().update();
        }
        int after = 0;
        for (int i = 0; i < 4; i++) {
            plugin.engine().update();
            after += plugin.engine().lastParticles();
        }
        assertEquals(0, after, "preview over");
        // One-shot previews play in front of the viewer only (no firework or lightning).
        run(p, "cosmetics preview thunder-strike");
        assertEquals(1, plugin.engine().animationCount());
    }

    @Test
    void placeholdersAndList() throws Exception {
        PlayerMock p = join("Ray");
        plugin.cosmetics().equip(p, c("heart-trail"));
        assertEquals("Heart Trail", core.placeholders().resolve(p, "cosmetics_trail"));
        assertEquals("heart-trail", core.placeholders().resolve(p, "cosmetics_trail_id"));
        assertEquals("", core.placeholders().resolve(p, "cosmetics_particle"));
        assertEquals("5", core.placeholders().resolve(p, "cosmetics_owned"), "the 5 free ones");
        assertEquals("16", core.placeholders().resolve(p, "cosmetics_total"));
        assertEquals("no", core.placeholders().resolve(p, "cosmetics_hidden"));
        String list = run(p, "cosmetics list trail");
        assertTrue(list.contains("Trail: 1/3 owned") && list.contains("Heart Trail") && list.contains("(soul-trail)"), list);
        assertTrue(run(p, "cosmetics list hats").contains("Unknown type"));
        assertTrue(run(p, "cosmetics unequip trail").contains("Took off Heart Trail"));
        assertTrue(run(p, "cosmetics unequip trail").contains("nothing equipped"));
    }

    @Test
    void reloadKeepsWorkingAndCountsCosmetics() throws Exception {
        PlayerMock p = join("Sam");
        p.setOp(true);
        plugin.cosmeticsFile().raw().set("cosmetics.cherry-cloud", null);
        plugin.cosmeticsFile().save();
        assertTrue(run(p, "cosmetics reload").contains("Reloaded 15 cosmetics"));
        assertNull(c("cherry-cloud"));
        assertTrue(run(p, "cosmetics stats").contains("Effects:"));
    }

    @Test
    void ownCosmeticsCanBeSwitchedOffPerWorld() throws Exception {
        PlayerMock p = join("Worldly");
        assertTrue(plugin.cosmetics().showsCosmetics(p));
        assertTrue(plugin.cosmetics().toggleWorld(p), "now off in this world");
        assertTrue(plugin.cosmetics().isOffHere(p));
        assertFalse(plugin.cosmetics().showsCosmetics(p));
        assertFalse(plugin.cosmetics().toggleWorld(p), "on again");
        assertTrue(plugin.cosmetics().showsCosmetics(p));
        assertEquals(0, plugin.cosmetics().previewEquipped(p), "nothing equipped");
    }
}
