package dev.nexus.economy;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import dev.nexus.core.economy.Currency;
import dev.nexus.core.economy.EconomyResult;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.Plugin;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Extra currencies from config.yml {@code currencies:} (gems, tokens, ...), Stage 5. Each is registered in NexusCore's
 * {@code economy().currencies()}, so other Nexus plugins can price things in it. Balances live in
 * {@code <prefix>economy_balances}; a player's balances are read when first needed (joining loads them in the
 * background) and every change is written straight away in that player's database lane, so writes keep their order.
 */
public final class ExtraCurrencies {

    /** One configured currency. */
    public final class Extra implements Currency {
        private final String id;
        private final String name;
        private final CurrencyFormat format;
        private final long starting;

        Extra(String id, String name, CurrencyFormat format, long starting) {
            this.id = id;
            this.name = name;
            this.format = format;
            this.starting = starting;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String displayName() {
            return name;
        }

        public CurrencyFormat formatter() {
            return format;
        }

        public long units(UUID player) {
            return ExtraCurrencies.this.units(player, this);
        }

        @Override
        public double balance(OfflinePlayer player) {
            return Money.toDouble(units(player.getUniqueId()));
        }

        @Override
        public EconomyResult withdraw(OfflinePlayer player, double amount) {
            long units = Money.fromDouble(amount, format.decimals());
            if (units < 0) {
                return EconomyResult.fail(amount, balance(player), "invalid amount");
            }
            return result(amount, change(player.getUniqueId(), this, -units, false));
        }

        @Override
        public EconomyResult deposit(OfflinePlayer player, double amount) {
            long units = Money.fromDouble(amount, format.decimals());
            if (units < 0) {
                return EconomyResult.fail(amount, balance(player), "invalid amount");
            }
            return result(amount, change(player.getUniqueId(), this, units, false));
        }

        @Override
        public String format(double amount) {
            return format.format(amount);
        }

        private EconomyResult result(double amount, long after) {
            return after < 0 ? EconomyResult.fail(amount, Money.toDouble(-after - 1), "insufficient funds")
                    : EconomyResult.ok(amount, Money.toDouble(after));
        }
    }

    private final Plugin plugin;
    private final DatabaseService db;
    private final String table;
    private volatile Map<String, Extra> currencies = Map.of();
    /** player -> currency id -> units; an entry exists once the player's balances were read. */
    private final Map<UUID, Map<String, Long>> balances = new ConcurrentHashMap<>();

    public ExtraCurrencies(Plugin plugin, DatabaseService db) throws SQLException {
        this.plugin = plugin;
        this.db = db;
        this.table = db.table("economy_balances");
        db.migrate("economy-currencies", List.of(Migration.of(1, "create extra currency balances", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "account CHAR(36) NOT NULL, "
                        + "currency VARCHAR(32) NOT NULL, "
                        + "balance BIGINT NOT NULL, "
                        + "PRIMARY KEY (account, currency))"))));
    }

    /** Reads {@code currencies:} and registers them with NexusCore (replacing the previous set). */
    public void configure(ConfigFile config, dev.nexus.core.economy.CurrencyRegistry registry) {
        registry.unregisterAll(plugin);
        Map<String, Extra> out = new LinkedHashMap<>();
        ConfigurationSection root = config.getSection("currencies");
        if (root != null) {
            for (String key : root.getKeys(false)) {
                ConfigurationSection c = root.getConfigurationSection(key);
                String id = key.toLowerCase(Locale.ROOT);
                if (c == null || !id.matches("[a-z0-9_-]{1,32}") || id.equals("money")) {
                    plugin.getLogger().warning("currencies." + key + " is skipped: ids are 1-32 of a-z 0-9 _ - "
                            + "and 'money' is the main currency.");
                    continue;
                }
                int decimals = Math.max(0, Math.min(Money.SCALE, c.getInt("decimals", 0)));
                CurrencyFormat format = new CurrencyFormat(c.getString("symbol", ""), c.getBoolean("symbol-after", true),
                        decimals);
                long starting = Math.max(0, Money.fromDouble(c.getDouble("starting-balance", 0), decimals));
                Extra extra = new Extra(id, c.getString("name", key), format, starting);
                out.put(id, extra);
                registry.register(plugin, extra);
            }
        }
        currencies = Map.copyOf(out);
    }

    public List<Extra> all() {
        return new ArrayList<>(currencies.values());
    }

    public Optional<Extra> get(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(currencies.get(id.toLowerCase(Locale.ROOT)));
    }

    /** Reads a player's balances in the background (on join), so later reads don't touch the database. */
    public void preload(UUID player) {
        if (currencies.isEmpty() || balances.containsKey(player)) {
            return;
        }
        db.forPlayer(player).queryAsync(c -> read(c, player)).thenAccept(map -> balances.putIfAbsent(player, map))
                .exceptionally(e -> {
                    plugin.getLogger().log(Level.WARNING, "Could not read the currency balances of " + player, e);
                    return null;
                });
    }

    /** Drops a player's cached balances once their queued writes are done (on quit). */
    public void forget(UUID player) {
        db.forPlayer(player).queryAsync(c -> null).whenComplete((v, e) -> balances.remove(player));
    }

    private Map<String, Long> read(java.sql.Connection c, UUID player) throws SQLException {
        Map<String, Long> map = new ConcurrentHashMap<>();
        try (var ps = c.prepareStatement("SELECT currency, balance FROM " + table + " WHERE account = ?")) {
            DatabaseService.bind(ps, player.toString());
            try (var rs = ps.executeQuery()) {
                while (rs.next()) {
                    map.put(rs.getString("currency"), rs.getLong("balance"));
                }
            }
        }
        return map;
    }

    private Map<String, Long> loaded(UUID player) {
        Map<String, Long> map = balances.get(player);
        if (map != null) {
            return map;
        }
        try {
            // Not preloaded (offline player, or asked right after joining): one primary-key read.
            Map<String, Long> read = db.query(c -> read(c, player));
            Map<String, Long> prev = balances.putIfAbsent(player, read);
            return prev == null ? read : prev;
        } catch (SQLException e) {
            throw new IllegalStateException("Could not read the currency balances of " + player, e);
        }
    }

    long units(UUID player, Extra currency) {
        return loaded(player).getOrDefault(currency.id(), currency.starting);
    }

    /**
     * Adds {@code delta} units (negative to take). Returns the new balance, or {@code -(balance + 1)} when taking more
     * than the player has. {@code allowNegative} is for staff "set".
     */
    public long change(UUID player, Extra currency, long delta, boolean allowNegative) {
        Map<String, Long> map = loaded(player);
        long[] after = new long[1];
        boolean[] ok = new boolean[]{true};
        map.compute(currency.id(), (k, old) -> {
            long current = old == null ? currency.starting : old;
            long next = current + delta;
            if ((next < 0 && !allowNegative) || next > Money.MAX_UNITS || (delta > 0 && next < current)) {
                ok[0] = false;
                after[0] = current;
                return old;
            }
            after[0] = next;
            return next;
        });
        if (!ok[0]) {
            return -after[0] - 1;
        }
        save(player, currency.id(), after[0]);
        return after[0];
    }

    /** Sets a balance (staff). */
    public void set(UUID player, Extra currency, long units) {
        loaded(player).put(currency.id(), Math.max(0, units));
        save(player, currency.id(), Math.max(0, units));
    }

    private void save(UUID player, String currency, long units) {
        db.forPlayer(player).updateAsync(db.type().upsert(table, List.of("account", "currency"),
                List.of("account", "currency", "balance")), player.toString(), currency, units)
                .exceptionally(e -> {
                    plugin.getLogger().log(Level.SEVERE, "Could not save " + player + "'s " + currency + " balance ("
                            + units + " units).", e);
                    return null;
                });
    }
}
