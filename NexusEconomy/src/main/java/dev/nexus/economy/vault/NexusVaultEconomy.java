package dev.nexus.economy.vault;

import dev.nexus.economy.Ledger;
import dev.nexus.economy.LedgerResult;
import dev.nexus.economy.Money;
import dev.nexus.economy.NexusEconomy;
import dev.nexus.economy.TxType;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * NexusEconomy as a Vault (and VaultUnlocked, which keeps this API) economy. Only loaded when Vault is installed.
 * World-specific variants use the same balance; banks are not supported.
 */
@SuppressWarnings({"deprecation", "removal"}) // upstream API (Bukkit/Vault/JDA) that has no replacement on all supported versions
public final class NexusVaultEconomy implements Economy {

    private final NexusEconomy plugin;

    public NexusVaultEconomy(NexusEconomy plugin) {
        this.plugin = plugin;
    }

    private Ledger ledger() {
        return plugin.ledger();
    }

    @Override
    public boolean isEnabled() {
        return plugin.isEnabled();
    }

    @Override
    public String getName() {
        return "NexusEconomy";
    }

    @Override
    public boolean hasBankSupport() {
        return false;
    }

    @Override
    public int fractionalDigits() {
        return ledger().decimals();
    }

    @Override
    public String format(double amount) {
        return plugin.settings().format().format(amount);
    }

    @Override
    public String currencyNamePlural() {
        return plugin.settings().namePlural();
    }

    @Override
    public String currencyNameSingular() {
        return plugin.settings().nameSingular();
    }

    // ---- accounts ----

    @Override
    public boolean hasAccount(OfflinePlayer player) {
        return player != null && ledger().hasAccount(player.getUniqueId());
    }

    @Override
    public boolean hasAccount(String name) {
        return name != null && uuid(name).isPresent();
    }

    @Override
    public boolean hasAccount(String name, String world) {
        return hasAccount(name);
    }

    @Override
    public boolean hasAccount(OfflinePlayer player, String world) {
        return hasAccount(player);
    }

    @Override
    public boolean createPlayerAccount(OfflinePlayer player) {
        if (player == null) {
            return false;
        }
        boolean existed = ledger().hasAccount(player.getUniqueId());
        ledger().ensure(player.getUniqueId(), player.getName());
        return !existed;
    }

    @Override
    public boolean createPlayerAccount(String name) {
        OfflinePlayer p = name == null ? null : Bukkit.getOfflinePlayerIfCached(name);
        return p != null && createPlayerAccount(p);
    }

    @Override
    public boolean createPlayerAccount(String name, String world) {
        return createPlayerAccount(name);
    }

    @Override
    public boolean createPlayerAccount(OfflinePlayer player, String world) {
        return createPlayerAccount(player);
    }

    // ---- balance ----

    @Override
    public double getBalance(OfflinePlayer player) {
        return player == null ? 0 : Money.toDouble(ledger().balance(player.getUniqueId()));
    }

    @Override
    public double getBalance(String name) {
        return uuid(name).map(u -> Money.toDouble(ledger().balance(u))).orElse(0.0);
    }

    @Override
    public double getBalance(String name, String world) {
        return getBalance(name);
    }

    @Override
    public double getBalance(OfflinePlayer player, String world) {
        return getBalance(player);
    }

    @Override
    public boolean has(OfflinePlayer player, double amount) {
        long units = Money.fromDouble(amount, ledger().decimals());
        return player != null && units >= 0 && ledger().balance(player.getUniqueId()) >= units;
    }

    @Override
    public boolean has(String name, double amount) {
        long units = Money.fromDouble(amount, ledger().decimals());
        return units >= 0 && uuid(name).map(u -> ledger().balance(u) >= units).orElse(false);
    }

    @Override
    public boolean has(String name, String world, double amount) {
        return has(name, amount);
    }

    @Override
    public boolean has(OfflinePlayer player, String world, double amount) {
        return has(player, amount);
    }

    // ---- changes ----

    @Override
    public EconomyResponse withdrawPlayer(OfflinePlayer player, double amount) {
        if (player == null) {
            return fail(amount, 0, "No player");
        }
        long units = Money.fromDouble(amount, ledger().decimals());
        if (units < 0) {
            return fail(amount, getBalance(player), "Cannot withdraw a negative or invalid amount");
        }
        return response(ledger().withdraw(player.getUniqueId(), units, TxType.WITHDRAW,
                Ledger.Cause.source(Ledger.callerPlugin(plugin))));
    }

    @Override
    public EconomyResponse withdrawPlayer(String name, double amount) {
        Optional<UUID> u = uuid(name);
        return u.isEmpty() ? fail(amount, 0, "No account") : withdrawPlayer(Bukkit.getOfflinePlayer(u.get()), amount);
    }

    @Override
    public EconomyResponse withdrawPlayer(String name, String world, double amount) {
        return withdrawPlayer(name, amount);
    }

    @Override
    public EconomyResponse withdrawPlayer(OfflinePlayer player, String world, double amount) {
        return withdrawPlayer(player, amount);
    }

    @Override
    public EconomyResponse depositPlayer(OfflinePlayer player, double amount) {
        if (player == null) {
            return fail(amount, 0, "No player");
        }
        long units = Money.fromDouble(amount, ledger().decimals());
        if (units < 0) {
            return fail(amount, getBalance(player), "Cannot deposit a negative or invalid amount");
        }
        return response(ledger().deposit(player.getUniqueId(), player.getName(), units, TxType.DEPOSIT,
                Ledger.Cause.source(Ledger.callerPlugin(plugin))));
    }

    @Override
    public EconomyResponse depositPlayer(String name, double amount) {
        Optional<UUID> u = uuid(name);
        return u.isEmpty() ? fail(amount, 0, "No account") : depositPlayer(Bukkit.getOfflinePlayer(u.get()), amount);
    }

    @Override
    public EconomyResponse depositPlayer(String name, String world, double amount) {
        return depositPlayer(name, amount);
    }

    @Override
    public EconomyResponse depositPlayer(OfflinePlayer player, String world, double amount) {
        return depositPlayer(player, amount);
    }

    // ---- banks: not supported ----

    @Override
    public EconomyResponse createBank(String name, String player) {
        return noBanks();
    }

    @Override
    public EconomyResponse createBank(String name, OfflinePlayer player) {
        return noBanks();
    }

    @Override
    public EconomyResponse deleteBank(String name) {
        return noBanks();
    }

    @Override
    public EconomyResponse bankBalance(String name) {
        return noBanks();
    }

    @Override
    public EconomyResponse bankHas(String name, double amount) {
        return noBanks();
    }

    @Override
    public EconomyResponse bankWithdraw(String name, double amount) {
        return noBanks();
    }

    @Override
    public EconomyResponse bankDeposit(String name, double amount) {
        return noBanks();
    }

    @Override
    public EconomyResponse isBankOwner(String name, String playerName) {
        return noBanks();
    }

    @Override
    public EconomyResponse isBankOwner(String name, OfflinePlayer player) {
        return noBanks();
    }

    @Override
    public EconomyResponse isBankMember(String name, String playerName) {
        return noBanks();
    }

    @Override
    public EconomyResponse isBankMember(String name, OfflinePlayer player) {
        return noBanks();
    }

    @Override
    public List<String> getBanks() {
        return List.of();
    }

    // ---- helpers ----

    private Optional<UUID> uuid(String name) {
        if (name == null) {
            return Optional.empty();
        }
        Optional<UUID> known = ledger().findByName(name);
        if (known.isPresent()) {
            return known;
        }
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(name);
        return cached != null && ledger().hasAccount(cached.getUniqueId()) ? Optional.of(cached.getUniqueId()) : Optional.empty();
    }

    private static EconomyResponse response(LedgerResult r) {
        double amount = Money.toDouble(r.amount());
        double balance = Money.toDouble(r.balance());
        return r.success()
                ? new EconomyResponse(amount, balance, EconomyResponse.ResponseType.SUCCESS, null)
                : new EconomyResponse(amount, balance, EconomyResponse.ResponseType.FAILURE, switch (r.reason()) {
                    case INSUFFICIENT_FUNDS -> "Insufficient funds";
                    case MAX_BALANCE -> "Balance limit reached";
                    case NO_ACCOUNT -> "No account";
                    default -> "Invalid amount";
                });
    }

    private static EconomyResponse fail(double amount, double balance, String reason) {
        return new EconomyResponse(amount, balance, EconomyResponse.ResponseType.FAILURE, reason);
    }

    private static EconomyResponse noBanks() {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, "NexusEconomy does not support banks");
    }
}
