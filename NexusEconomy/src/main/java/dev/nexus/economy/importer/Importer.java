package dev.nexus.economy.importer;

import dev.nexus.core.message.Placeholders;
import dev.nexus.core.player.PlayerRecord;
import dev.nexus.economy.Account;
import dev.nexus.economy.Ledger;
import dev.nexus.economy.Money;
import dev.nexus.economy.NexusEconomy;
import dev.nexus.economy.TxType;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Copies balances into NexusEconomy:
 * <ul>
 *     <li>{@code essentials}: reads {@code plugins/Essentials/userdata/<uuid>.yml} ({@code money:}) off the main thread.</li>
 *     <li>{@code vault}: reads every known player's balance from the other Vault economy (EssentialsX, CMI...),
 *     50 players per tick on the main thread because most economy plugins are not thread-safe.</li>
 * </ul>
 * Accounts that already hold a NexusEconomy balance different from the starting balance are skipped unless
 * {@code overwrite} is given, so running an import twice never loses money earned in between.
 */
public final class Importer {

    public enum Source { ESSENTIALS, VAULT }

    /** One balance read from the source. */
    public record Entry(UUID uuid, String name, long units) {
    }

    private static final int VAULT_BATCH = 50;

    private final NexusEconomy plugin;
    private final AtomicBoolean running = new AtomicBoolean();

    public Importer(NexusEconomy plugin) {
        this.plugin = plugin;
    }

    public void start(CommandSender sender, Source source, boolean overwrite) {
        if (!running.compareAndSet(false, true)) {
            plugin.messages().send(sender, "import.busy");
            return;
        }
        String label = source == Source.ESSENTIALS ? "EssentialsX" : "Vault";
        plugin.messages().send(sender, "import.started", Placeholders.of("source", label));
        CompletableFuture<List<Entry>> read;
        if (source == Source.ESSENTIALS) {
            File dir = essentialsUserdata();
            if (!dir.isDirectory()) {
                running.set(false);
                plugin.messages().send(sender, "import.no-data", Placeholders.of("source", label, "path", dir.getPath()));
                return;
            }
            read = CompletableFuture.supplyAsync(() -> readEssentials(dir, plugin.ledger().decimals()),
                    r -> plugin.getServer().getScheduler().runTaskAsynchronously(plugin, r));
        } else {
            Optional<Function<UUID, Double>> other = otherVaultBalance();
            if (other.isEmpty()) {
                running.set(false);
                plugin.messages().send(sender, "import.no-provider");
                return;
            }
            read = readVault(other.get());
        }
        read.whenComplete((entries, error) -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            try {
                if (error != null) {
                    plugin.getLogger().log(java.util.logging.Level.SEVERE, "Balance import failed", error);
                    plugin.messages().send(sender, "admin.failed", Placeholders.of("reason", String.valueOf(error.getMessage())));
                    return;
                }
                int[] counts = apply(entries, label, overwrite);
                plugin.ledger().rebuildTop();
                plugin.messages().send(sender, "import.done", Placeholders.of("source", label, "imported", counts[0],
                        "skipped", counts[1]));
                plugin.nexus().audit().record(sender, plugin, "economy.import", label,
                        counts[0] + " imported, " + counts[1] + " skipped" + (overwrite ? " (overwrite)" : ""));
            } finally {
                running.set(false);
            }
        }));
    }

    /** Writes entries to the ledger. Returns {imported, skipped}. Main thread. */
    public int[] apply(List<Entry> entries, String label, boolean overwrite) {
        int imported = 0;
        int skipped = 0;
        long starting = plugin.ledger().startingBalance();
        for (Entry e : entries) {
            Optional<Account> existing = plugin.ledger().account(e.uuid());
            if (!overwrite && existing.isPresent() && existing.get().balance() != starting) {
                skipped++;
                continue;
            }
            if (plugin.ledger().set(e.uuid(), e.name(), e.units(), TxType.IMPORT, Ledger.Cause.source(label)).success()) {
                imported++;
            } else {
                skipped++;
            }
        }
        return new int[]{imported, skipped};
    }

    private File essentialsUserdata() {
        File plugins = plugin.getDataFolder().getParentFile();
        return new File(new File(plugins, "Essentials"), "userdata");
    }

    /** Parses EssentialsX user files. Public for tests. */
    public static List<Entry> readEssentials(File userdata, int decimals) {
        List<Entry> out = new ArrayList<>();
        File[] files = userdata.listFiles((d, n) -> n.endsWith(".yml"));
        if (files == null) {
            return out;
        }
        for (File f : files) {
            UUID uuid;
            try {
                uuid = UUID.fromString(f.getName().substring(0, f.getName().length() - 4));
            } catch (IllegalArgumentException e) {
                continue;
            }
            YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
            if (y.getBoolean("npc", false)) {
                continue;
            }
            String money = y.getString("money");
            if (money == null) {
                continue;
            }
            long units;
            try {
                BigDecimal value = new BigDecimal(money.strip());
                if (value.signum() < 0) {
                    continue;
                }
                units = Money.fromDouble(value.doubleValue(), decimals);
            } catch (NumberFormatException e) {
                continue;
            }
            if (units < 0) {
                continue;
            }
            String name = y.getString("last-account-name", y.getString("lastAccountName", uuid.toString().substring(0, 8)));
            out.add(new Entry(uuid, name, units));
        }
        return out;
    }

    private Optional<Function<UUID, Double>> otherVaultBalance() {
        if (plugin.vaultHook() == null || plugin.getServer().getPluginManager().getPlugin("Vault") == null) {
            return Optional.empty();
        }
        var others = plugin.vaultHook().others();
        if (others.isEmpty()) {
            return Optional.empty();
        }
        var economy = others.getFirst();
        return Optional.of(uuid -> economy.getBalance(plugin.getServer().getOfflinePlayer(uuid)));
    }

    private CompletableFuture<List<Entry>> readVault(Function<UUID, Double> balance) {
        CompletableFuture<List<Entry>> result = new CompletableFuture<>();
        plugin.nexus().players().allRecords().whenComplete((records, error) -> {
            if (error != null) {
                result.completeExceptionally(error);
                return;
            }
            Iterator<PlayerRecord> it = records.iterator();
            List<Entry> out = new ArrayList<>(records.size());
            int decimals = plugin.ledger().decimals();
            plugin.getServer().getScheduler().runTaskTimer(plugin, task -> {
                try {
                    for (int i = 0; i < VAULT_BATCH && it.hasNext(); i++) {
                        PlayerRecord r = it.next();
                        long units = Money.fromDouble(balance.apply(r.uuid()), decimals);
                        if (units >= 0) {
                            out.add(new Entry(r.uuid(), r.name(), units));
                        }
                    }
                } catch (RuntimeException e) {
                    task.cancel();
                    result.completeExceptionally(e);
                    return;
                }
                if (!it.hasNext()) {
                    task.cancel();
                    result.complete(out);
                }
            }, 1L, 1L);
        });
        return result;
    }
}
