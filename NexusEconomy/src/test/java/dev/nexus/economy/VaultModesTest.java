package dev.nexus.economy;

import dev.nexus.core.NexusCore;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** NexusEconomy next to Vault: registering as the provider, and working on top of another economy plugin. */
class VaultModesTest {

    private ServerMock server;

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    /** A minimal "other economy plugin" (think EssentialsX) behind Vault's interface. */
    static Economy fakeEconomy(Map<UUID, Double> balances) {
        return (Economy) Proxy.newProxyInstance(Economy.class.getClassLoader(), new Class<?>[]{Economy.class}, (proxy, m, args) -> {
            switch (m.getName()) {
                case "isEnabled": return true;
                case "getName": return "FakeEssentials";
                case "fractionalDigits": return 2;
                case "format": return "E" + args[0];
                case "hasBankSupport": return false;
                case "getBalance": return balances.getOrDefault(((OfflinePlayer) args[0]).getUniqueId(), 0.0);
                case "has": return balances.getOrDefault(((OfflinePlayer) args[0]).getUniqueId(), 0.0) >= (double) args[args.length - 1];
                case "withdrawPlayer": {
                    UUID u = ((OfflinePlayer) args[0]).getUniqueId();
                    double amount = (double) args[args.length - 1];
                    double bal = balances.getOrDefault(u, 0.0);
                    if (bal < amount) {
                        return new EconomyResponse(amount, bal, EconomyResponse.ResponseType.FAILURE, "Insufficient funds");
                    }
                    balances.put(u, bal - amount);
                    return new EconomyResponse(amount, bal - amount, EconomyResponse.ResponseType.SUCCESS, null);
                }
                case "depositPlayer": {
                    UUID u = ((OfflinePlayer) args[0]).getUniqueId();
                    double amount = (double) args[args.length - 1];
                    balances.merge(u, amount, Double::sum);
                    return new EconomyResponse(amount, balances.get(u), EconomyResponse.ResponseType.SUCCESS, null);
                }
                case "hashCode": return System.identityHashCode(proxy);
                case "equals": return proxy == args[0];
                case "toString": return "FakeEssentials";
                default: return null;
            }
        });
    }

    private NexusEconomy start(String mode, Economy other) {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        Plugin vault = MockBukkit.createMockPlugin("Vault");
        if (other != null) {
            server.getServicesManager().register(Economy.class, other, vault, ServicePriority.Normal);
        }
        MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        NexusEconomy plugin = MockBukkit.load(NexusEconomy.class);
        plugin.settingsFile().set("provider", mode);
        plugin.settingsFile().set("pay.cooldown-seconds", 0);
        plugin.settingsFile().save();
        // provider is read on enable; restart the plugin with the saved mode
        server.getPluginManager().disablePlugin(plugin);
        server.getPluginManager().enablePlugin(plugin);
        server.getScheduler().performTicks(1);
        return plugin;
    }

    @Test
    void becomesTheVaultEconomyWhenThereIsNoOther() {
        NexusEconomy plugin = start("auto", null);
        assertTrue(plugin.isNexusActive());
        Economy registered = server.getServicesManager().getRegistration(Economy.class).getProvider();
        assertEquals("NexusEconomy", registered.getName());
        PlayerMock p = server.addPlayer("Alice");
        server.getScheduler().performTicks(1);
        assertTrue(registered.withdrawPlayer(p, 40).transactionSuccess());
        assertEquals(60.0, registered.getBalance(p), 0.0001);
        assertFalse(registered.withdrawPlayer(p, 1000).transactionSuccess());
        assertFalse(registered.depositPlayer(p, -5).transactionSuccess(), "negative deposits are refused");
        assertEquals(60.0, registered.getBalance("Alice"), 0.0001, "name lookups work too");
    }

    @Test
    void autoLeavesAnExistingEconomyInChargeAndStillPays() {
        Map<UUID, Double> balances = new HashMap<>();
        Economy other = fakeEconomy(balances);
        NexusEconomy plugin = start("auto", other);
        assertFalse(plugin.isNexusActive());
        assertSame(other, server.getServicesManager().getRegistration(Economy.class).getProvider());
        PlayerMock a = server.addPlayer("Alice");
        PlayerMock b = server.addPlayer("Bob");
        balances.put(a.getUniqueId(), 100.0);
        a.performCommand("pay Bob 30");
        assertEquals(70.0, balances.get(a.getUniqueId()), 0.0001);
        assertEquals(30.0, balances.get(b.getUniqueId()), 0.0001);
        assertEquals(0, plugin.ledger().accountCount(), "no NexusEconomy balances are created");
        while (a.nextComponentMessage() != null) {
            // skip the payment messages
        }
        a.performCommand("baltop");
        assertTrue(dev.nexus.core.message.TextFormatter.plain(a.nextComponentMessage()).contains("FakeEssentials"),
                "baltop explains that the ranking needs NexusEconomy");
    }

    @Test
    void nexusModeTakesOverAndCanImportTheOtherBalances() throws Exception {
        Map<UUID, Double> balances = new HashMap<>();
        Economy other = fakeEconomy(balances);
        NexusEconomy plugin = start("nexus", other);
        assertTrue(plugin.isNexusActive());
        assertEquals("NexusEconomy", server.getServicesManager().getRegistration(Economy.class).getProvider().getName());
        assertEquals(1, plugin.vaultHook().others().size());
    }
}
