package dev.nexus.core.economy;

import dev.nexus.core.NexusCore;
import dev.nexus.core.ledger.LedgerService;
import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CurrencyPrecisionTest {

    private ServerMock server;
    private NexusCore core;
    private int digits = 2;
    private final Map<UUID, Double> balances = new HashMap<>();

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        core = MockBukkit.load(NexusCore.class);
        core.economy().setProvider(new EconomyProvider() {
            @Override
            public String name() {
                return "test";
            }

            @Override
            public boolean isEnabled() {
                return true;
            }

            @Override
            public double getBalance(OfflinePlayer player) {
                return balances.getOrDefault(player.getUniqueId(), 0.0);
            }

            @Override
            public boolean has(OfflinePlayer player, double amount) {
                return getBalance(player) >= amount;
            }

            @Override
            public EconomyResult withdraw(OfflinePlayer player, double amount) {
                balances.merge(player.getUniqueId(), -amount, Double::sum);
                return EconomyResult.ok(amount, getBalance(player));
            }

            @Override
            public EconomyResult deposit(OfflinePlayer player, double amount) {
                balances.merge(player.getUniqueId(), amount, Double::sum);
                return EconomyResult.ok(amount, getBalance(player));
            }

            @Override
            public String format(double amount) {
                return String.valueOf(amount);
            }

            @Override
            public int fractionalDigits() {
                return digits;
            }
        });
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void computedAmountsAreRoundedDownToWhatTheWalletHolds() {
        assertEquals(149, core.economy().floorCents(149));
        assertEquals(1.49, core.economy().floor(1.499));
        digits = 1;
        assertEquals(140, core.economy().floorCents(149));
        digits = 0;
        assertEquals(100, core.economy().floorCents(149));
        assertEquals(0, core.economy().floorCents(99));
        assertEquals(1.0, core.economy().floor(1.99));
        assertFalse(core.economy().holdsCents(149));
        assertTrue(core.economy().holdsCents(200));
    }

    @Test
    void aMoveTheWalletWouldRoundIsRefusedWhole() {
        digits = 0;
        UUID from = server.addPlayer("Ada").getUniqueId();
        UUID to = server.addPlayer("Bo").getUniqueId();
        balances.put(from, 10.0);
        LedgerService.Result refused = core.ledger().apply("precision:1", "test",
                List.of(new LedgerService.Leg(from, -1.49), new LedgerService.Leg(to, 1.49)));
        assertFalse(refused.ok());
        assertEquals(10.0, balances.get(from));
        assertNull(balances.get(to));
        // The key was not used up: the corrected move goes through.
        assertTrue(core.ledger().apply("precision:1", "test",
                List.of(new LedgerService.Leg(from, -1), new LedgerService.Leg(to, 1))).ok());
        assertEquals(9.0, balances.get(from));
        assertEquals(1.0, balances.get(to));
    }

    @Test
    void twoDecimalServersAreNotAffected() {
        UUID from = server.addPlayer("Ada").getUniqueId();
        UUID to = server.addPlayer("Bo").getUniqueId();
        balances.put(from, 10.0);
        assertTrue(core.ledger().apply(null, "test",
                List.of(new LedgerService.Leg(from, -1.49), new LedgerService.Leg(to, 1.49))).ok());
        assertEquals(1.49, balances.get(to));
    }
}
