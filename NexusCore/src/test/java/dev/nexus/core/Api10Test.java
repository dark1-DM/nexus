package dev.nexus.core;

import dev.nexus.core.admin.AdminSection;
import dev.nexus.core.admin.AdminSectionRegistry;
import dev.nexus.core.capability.CapabilityService;
import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.DatabaseSettings;
import dev.nexus.core.database.DatabaseType;
import dev.nexus.core.flag.FlagDefinition;
import dev.nexus.core.flag.FlagRegistry;
import dev.nexus.core.ledger.LedgerService;
import dev.nexus.core.ledger.Ledgers;
import dev.nexus.core.once.OnceGuard;
import dev.nexus.core.util.NexusLogger;
import dev.nexus.core.version.VersionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/** The Core API 10 building blocks. */
class Api10Test {

    @TempDir
    File dir;
    DatabaseService db;

    @BeforeEach
    void open() {
        db = new DatabaseService(new DatabaseSettings(DatabaseType.SQLITE, "t_", "a.db", "", 0, "", "", "",
                "", 1, 5000, 60000), dir, new NexusLogger(Logger.getLogger("test"), true));
    }

    @AfterEach
    void close() {
        db.close();
    }

    @Test
    void apiVersionIncludesApi10() {
        assertTrue(VersionService.API_VERSION >= 10);
    }

    @Test
    void onceGuardClaimsOnlyOnce() throws Exception {
        OnceGuard g = new OnceGuard(db);
        assertFalse(g.isClaimed("season", "payout-1"));
        assertTrue(g.claim("season", "payout-1", "a"));
        assertFalse(g.claim("season", "payout-1", "b"));
        assertTrue(g.isClaimed("season", "payout-1"));
        assertTrue(g.claim("season", "payout-2", "a"));
        assertTrue(g.claim("other", "payout-1", "a"), "scopes are separate");
        assertTrue(g.release("season", "payout-1"));
        assertFalse(g.release("season", "payout-1"));
        assertTrue(g.claim("season", "payout-1", "c"));
        assertEquals(2, g.clearScope("season"));
        assertFalse(g.isClaimed("season", "payout-2"));
    }

    @Test
    void onceGuardRejectsBadInput() throws Exception {
        OnceGuard g = new OnceGuard(db);
        assertThrows(IllegalArgumentException.class, () -> g.claim("", "k", "x"));
        assertThrows(IllegalArgumentException.class, () -> g.claim("s", "k".repeat(191), "x"));
    }

    @Test
    void onceGuardGivesOneWinnerUnderContention() throws Exception {
        OnceGuard g = new OnceGuard(db);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        AtomicInteger wins = new AtomicInteger();
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            fs.add(pool.submit(() -> {
                try {
                    if (g.claim("race", "one", "t")) {
                        wins.incrementAndGet();
                    }
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }));
        }
        for (Future<?> f : fs) {
            f.get();
        }
        pool.shutdown();
        assertEquals(1, wins.get());
    }

    @Test
    void capabilitiesTrackProviders() {
        CapabilityService c = new CapabilityService();
        assertFalse(c.has("ledger.atomic"));
        c.provide("Ledger.Atomic", "NexusEconomy");
        c.provide("ledger.atomic", "Other");
        assertTrue(c.has("ledger.atomic"));
        assertEquals(2, c.providersOf("LEDGER.ATOMIC").size());
        c.withdrawAll("NexusEconomy");
        assertEquals(1, c.providersOf("ledger.atomic").size());
        c.withdrawAll("Other");
        assertFalse(c.has("ledger.atomic"));
        assertTrue(c.all().isEmpty());
    }

    @Test
    void flagsBelongToTheFirstRegistrant() {
        FlagRegistry r = new FlagRegistry();
        assertTrue(r.register(new FlagDefinition("nexus-pvp", "NexusA", "pvp", true)));
        assertTrue(r.register(new FlagDefinition("nexus-pvp", "NexusA", "pvp again", true)));
        assertFalse(r.register(new FlagDefinition("nexus-pvp", "NexusB", "steal", false)));
        assertEquals("NexusA", r.get("nexus-pvp").orElseThrow().owner());
        r.unregisterAll("NexusA");
        assertTrue(r.all().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new FlagDefinition("Bad Id", "x", "", true));
    }

    @Test
    void adminSectionsAreOwnedAndSorted() {
        AdminSectionRegistry r = new AdminSectionRegistry();
        assertTrue(r.register(new AdminSection("zeta", "A", "Zeta", "", org.bukkit.Material.STONE, null, p -> { })));
        assertTrue(r.register(new AdminSection("alpha", "B", "Alpha", "", org.bukkit.Material.STONE, null, p -> { })));
        assertFalse(r.register(new AdminSection("alpha", "C", "Hijack", "", org.bukkit.Material.STONE, null, p -> { })));
        assertEquals(List.of("alpha", "zeta"), r.all().stream().map(AdminSection::id).toList());
        r.unregisterAll("A");
        assertEquals(1, r.all().size());
    }

    OnceGuard once() {
        try {
            return new OnceGuard(db);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void ledgerKeyIsReleasedWhenTheMoveFailsAndHeldWhenItSucceeds() {
        Ledgers l = new Ledgers(new dev.nexus.core.economy.EconomyService(new NexusLogger(Logger.getLogger("t"), true)), once());
        List<LedgerService.Leg> legs = List.of(new LedgerService.Leg(UUID.randomUUID(), 1));
        assertFalse(l.apply("k1", "t", legs).ok(), "no economy: fails");
        assertFalse(l.apply("k1", "t", legs).replayed(), "failed key was released, so this is a fresh attempt");
        AtomicInteger calls = new AtomicInteger();
        l.setProvider(new LedgerService() {
            public Result apply(String key, String reason, List<Leg> ls) {
                calls.incrementAndGet();
                return Result.success();
            }

            public boolean atomic() {
                return true;
            }

            public String name() {
                return "t";
            }
        });
        assertTrue(l.apply("k2", "t", legs).ok());
        LedgerService.Result again = l.apply("k2", "t", legs);
        assertTrue(again.ok() && again.replayed());
        assertEquals(1, calls.get(), "the second call with the same key did not move money");
    }

    @Test
    void ledgerWithoutProviderFailsWhenNoEconomyAndReportsNotAtomic() {
        Ledgers l = new Ledgers(new dev.nexus.core.economy.EconomyService(new NexusLogger(Logger.getLogger("t"), true)), once());
        assertFalse(l.atomic());
        assertEquals("compensating-fallback", l.name());
        LedgerService.Result r = l.apply("k", "test", List.of(new LedgerService.Leg(UUID.randomUUID(), 5)));
        assertFalse(r.ok());
        assertThrows(IllegalArgumentException.class, () -> new LedgerService.Leg(UUID.randomUUID(), 0));
    }

    @Test
    void ledgerDelegatesToProviderAndRepeatsKeys() {
        Ledgers l = new Ledgers(new dev.nexus.core.economy.EconomyService(new NexusLogger(Logger.getLogger("t"), true)), once());
        AtomicInteger calls = new AtomicInteger();
        LedgerService p = new LedgerService() {
            @Override
            public Result apply(String key, String reason, List<Leg> legs) {
                calls.incrementAndGet();
                return Result.success();
            }

            @Override
            public boolean atomic() {
                return true;
            }

            @Override
            public String name() {
                return "test";
            }
        };
        l.setProvider(p);
        assertTrue(l.atomic());
        assertTrue(l.apply(null, "r", List.of(new LedgerService.Leg(UUID.randomUUID(), 1))).ok());
        assertEquals(1, calls.get());
        l.clearProvider(p);
        assertFalse(l.atomic());
    }
}
