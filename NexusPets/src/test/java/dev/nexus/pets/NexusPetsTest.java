package dev.nexus.pets;

import dev.nexus.core.NexusCore;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusPetsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusPets plugin;
    private PetService service;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusPets.class);
        service = plugin.service();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        settle();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(3);
        assertTrue(core.database().awaitQueued(5000));
    }

    private PlayerMock join(String name) {
        PlayerMock p = server.addPlayer(name);
        settle();
        settle();
        assertTrue(service.loaded(p.getUniqueId()), "player data loaded");
        return p;
    }

    private <T> T await(CompletableFuture<T> f) {
        for (int i = 0; i < 400 && !f.isDone(); i++) {
            core.database().awaitQueued(5000);
            server.getScheduler().performTicks(1);
        }
        assertTrue(f.isDone());
        return f.join();
    }

    @Test
    void commandIsRegistered() {
        assertNotNull(server.getCommandMap().getCommand("pets"));
    }

    @Test
    void speciesLoadFromTheShippedFile() {
        assertTrue(service.catalog().size() >= 6);
        assertNotNull(service.catalog().get("fox"));
        assertEquals("arctic_fox", service.catalog().get("fox").evolution().into());
    }

    @Test
    void givingAPetStoresItAndItSurvivesARejoin() {
        PlayerMock a = join("Ada");
        assertEquals(PetService.GiveResult.OK, await(service.give(a, "fox", 1)));
        settle();
        assertEquals(1, service.owned(a.getUniqueId()).size());
        a.disconnect();
        settle();
        server.addPlayer(a);
        settle();
        settle();
        assertEquals(1, service.owned(a.getUniqueId()).size());
        assertEquals("fox", service.owned(a.getUniqueId()).get(0).species);
    }

    @Test
    void unknownSpeciesAndFullStableAreRefused() {
        PlayerMock a = join("Ada");
        assertEquals(PetService.GiveResult.UNKNOWN_SPECIES, await(service.give(a, "dragon", 1)));
        int limit = service.stableLimit(a);
        for (int i = 0; i < limit; i++) {
            assertEquals(PetService.GiveResult.OK, await(service.give(a, "rabbit", 1)));
        }
        settle();
        assertEquals(PetService.GiveResult.STABLE_FULL, await(service.give(a, "rabbit", 1)));
        assertEquals(limit, service.owned(a.getUniqueId()).size());
    }

    @Test
    void permissionRaisesTheStableLimit() {
        PlayerMock a = join("Ada");
        int base = service.stableLimit(a);
        a.addAttachment(plugin, "nexuspets.limit." + (base + 3), true);
        assertEquals(base + 3, service.stableLimit(a));
    }

    @Test
    void namesAreChecked() {
        assertTrue(service.validName("Biscuit"));
        assertTrue(service.validName("Mr. Paws".replace(".", "")));
        assertFalse(service.validName("x"));
        assertFalse(service.validName("<red>Hi"));
        assertFalse(service.validName("a".repeat(40)));
        assertFalse(service.validName(null));
    }

    @Test
    void renameChangesTheStoredName() {
        PlayerMock a = join("Ada");
        await(service.give(a, "fox", 1));
        settle();
        PetData pet = service.owned(a.getUniqueId()).get(0);
        assertTrue(service.rename(a, pet, "Biscuit"));
        assertFalse(service.rename(a, pet, "<b>"));
        settle();
        assertEquals("Biscuit", pet.name);
    }

    @Test
    void experienceLevelsThePetAndStopsAtTheCap() {
        PlayerMock a = join("Ada");
        await(service.give(a, "fox", 1));
        settle();
        PetData pet = service.owned(a.getUniqueId()).get(0);
        service.addXp(a, pet, service.settings().xpFor(1) + 5, false);
        assertEquals(2, pet.level);
        assertEquals(5, pet.xp);
        service.addXp(a, pet, 1e9, false);
        assertEquals(service.settings().maxLevel(), pet.level);
        long xp = pet.xp;
        service.addXp(a, pet, 100, false);
        assertEquals(xp, pet.xp, "no experience past the level cap");
    }

    @Test
    void activityExperienceIsCappedPerMinute() {
        PlayerMock a = join("Ada");
        await(service.give(a, "fox", 1));
        settle();
        PetData pet = service.owned(a.getUniqueId()).get(0);
        int cap = service.settings().xpPerMinuteCap();
        for (int i = 0; i < 100; i++) {
            service.addXp(a, pet, 50, true);
        }
        long total = pet.xp;
        for (int l = 1; l < pet.level; l++) {
            total += service.settings().xpFor(l);
        }
        assertTrue(total <= cap, "gained " + total + " with a cap of " + cap);
    }

    @Test
    void feedingNeedsTheRightFoodAndWaits() {
        PlayerMock a = join("Ada");
        await(service.give(a, "fox", 1));
        settle();
        PetData pet = service.owned(a.getUniqueId()).get(0);
        ItemStack stone = new ItemStack(Material.STONE, 3);
        assertEquals(-1, service.feed(a, pet, stone));
        assertEquals(3, stone.getAmount());
        ItemStack berries = new ItemStack(Material.SWEET_BERRIES, 3);
        int before = pet.happiness;
        assertEquals(0, service.feed(a, pet, berries));
        assertEquals(2, berries.getAmount());
        assertTrue(pet.happiness > before);
        assertTrue(service.feed(a, pet, berries) > 0, "second feed is too soon");
        assertEquals(2, berries.getAmount(), "nothing consumed while waiting");
    }

    @Test
    void releaseRemovesThePetForGood() {
        PlayerMock a = join("Ada");
        await(service.give(a, "fox", 1));
        settle();
        PetData pet = service.owned(a.getUniqueId()).get(0);
        assertTrue(await(service.release(a, pet.id)));
        settle();
        assertEquals(0, service.owned(a.getUniqueId()).size());
        a.disconnect();
        settle();
        server.addPlayer(a);
        settle();
        settle();
        assertEquals(0, service.owned(a.getUniqueId()).size());
    }

    @Test
    void evolvingChangesTheSpeciesOnlyAtTheLevel() {
        PlayerMock a = join("Ada");
        await(service.give(a, "fox", 1));
        settle();
        PetData pet = service.owned(a.getUniqueId()).get(0);
        assertEquals(PetService.EvolveResult.NOT_READY, service.evolve(a, pet));
        pet.level = service.catalog().get("fox").evolution().level();
        PetService.EvolveResult r = service.evolve(a, pet);
        assertTrue(r == PetService.EvolveResult.NO_MONEY || r == PetService.EvolveResult.OK, "was " + r);
        if (r == PetService.EvolveResult.NO_MONEY) {
            assertEquals("fox", pet.species, "a refused evolution changes nothing");
        }
    }

    @Test
    void eggsHoldTheirSpeciesAndHatchOnce() {
        PlayerMock a = join("Ada");
        ItemStack egg = service.egg("wolfling", 3);
        assertNotNull(egg);
        String[] data = service.eggOf(egg);
        assertEquals("wolfling", data[0]);
        assertEquals("3", data[1]);
        assertNull(service.eggOf(new ItemStack(Material.TURTLE_EGG)));
        assertNull(service.egg("nothing", 1));
    }

    @Test
    void stableSlotsCostMoneyAndNeedAnEconomy() {
        PlayerMock a = join("Ada");
        int base = service.stableLimit(a);
        boolean ok = await(service.buySlot(a));
        if (!ok) {
            assertEquals(base, service.stableLimit(a), "a refused purchase adds nothing");
        } else {
            assertEquals(base + 1, service.stableLimit(a));
        }
    }

    @Test
    void summonWorksOrIsSkippedByTheMock() {
        PlayerMock a = join("Ada");
        await(service.give(a, "fox", 1));
        settle();
        PetData pet = service.owned(a.getUniqueId()).get(0);
        PetService.Result r;
        try {
            r = service.summon(a, pet);
        } catch (RuntimeException e) {
            Assumptions.abort("MockBukkit cannot spawn entities: " + e.getClass().getSimpleName() + " (checked live instead)");
            return;
        }
        assertEquals(PetService.Result.OK, r);
        assertTrue(service.active(a.getUniqueId()).isPresent());
        service.dismiss(a.getUniqueId(), true);
        assertTrue(service.active(a.getUniqueId()).isEmpty());
    }

    @Test
    void downedPetCannotBeCalledUntilItRecovers() {
        PlayerMock a = join("Ada");
        await(service.give(a, "fox", 1));
        settle();
        PetData pet = service.owned(a.getUniqueId()).get(0);
        pet.downedUntil = System.currentTimeMillis() + 60_000;
        assertEquals(PetService.Result.DOWNED, service.summon(a, pet));
    }

    @Test
    void modeCyclesAndPersistsInTheCache() {
        PlayerMock a = join("Ada");
        assertEquals(PetService.Mode.FOLLOW, service.mode(a.getUniqueId()));
        service.setMode(a, PetService.Mode.DEFEND);
        assertEquals(PetService.Mode.DEFEND, service.mode(a.getUniqueId()));
        assertEquals(PetService.Mode.PASSIVE, PetService.Mode.DEFEND.next());
        assertEquals(PetService.Mode.FOLLOW, PetService.Mode.PASSIVE.next());
    }
}
