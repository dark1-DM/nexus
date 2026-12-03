package dev.nexus.core.economy;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.plugin.RegisteredServiceProvider;

/**
 * Adapts a Vault {@link Economy}. Only loaded when Vault is installed.
 */
final class VaultEconomyProvider implements EconomyProvider {

    private final Economy economy;

    private VaultEconomyProvider(Economy economy) {
        this.economy = economy;
    }

    static EconomyProvider lookup(Server server) {
        RegisteredServiceProvider<Economy> rsp = server.getServicesManager().getRegistration(Economy.class);
        return rsp == null ? null : new VaultEconomyProvider(rsp.getProvider());
    }

    Economy economy() {
        return economy;
    }

    @Override
    public String name() {
        return economy.getName();
    }

    @Override
    public boolean isEnabled() {
        return economy.isEnabled();
    }

    @Override
    public double getBalance(OfflinePlayer player) {
        return economy.getBalance(player);
    }

    @Override
    public boolean has(OfflinePlayer player, double amount) {
        return economy.has(player, amount);
    }

    @Override
    public EconomyResult withdraw(OfflinePlayer player, double amount) {
        return toResult(economy.withdrawPlayer(player, amount), amount);
    }

    @Override
    public EconomyResult deposit(OfflinePlayer player, double amount) {
        return toResult(economy.depositPlayer(player, amount), amount);
    }

    @Override
    public String format(double amount) {
        return economy.format(amount);
    }

    @Override
    public int fractionalDigits() {
        try {
            int digits = economy.fractionalDigits();
            // Vault uses -1 for "no limit"; keep the old 2-decimal behaviour then.
            return digits < 0 ? 2 : digits;
        } catch (RuntimeException e) {
            return 2;
        }
    }

    private static EconomyResult toResult(EconomyResponse response, double amount) {
        if (response == null) {
            return EconomyResult.fail(amount, 0, "Economy returned no response");
        }
        return response.transactionSuccess()
                ? EconomyResult.ok(amount, response.balance)
                : EconomyResult.fail(amount, response.balance, response.errorMessage);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof VaultEconomyProvider other && other.economy == economy;
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(economy);
    }
}
