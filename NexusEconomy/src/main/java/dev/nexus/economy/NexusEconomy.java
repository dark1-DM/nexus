package dev.nexus.economy;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.economy.command.EconomyCommands;
import dev.nexus.economy.importer.Importer;
import dev.nexus.economy.vault.VaultHook;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.logging.Level;

/**
 * NexusEconomy: player balances, payments, transaction history, baltop and an economy menu. Becomes the server's
 * Vault economy when configured to (or when nothing else provides one); otherwise its commands and menus work on top
 * of the existing economy plugin.
 */
public class NexusEconomy extends JavaPlugin implements Listener {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private volatile EconomySettings settings;
    private AccountRepository repository;
    private Ledger ledger;
    private AtomicLedger atomicLedger;
    private ExtraCurrencies extra;
    private Bank bank;
    private Payments payments;
    private Importer importer;
    /** A {@link VaultHook}, typed as Object so Vault classes are never touched when Vault isn't installed. */
    private Object vaultHook;
    private boolean coreProviderSet;
    private BukkitTask topTask;
    private BukkitTask sharedTask;
    private BukkitTask purgeTask;

    @Override
    public void onEnable() {
        // Checked before any NexusCore class is touched: if NexusCore (or NexusMenus) failed to start, their classes
        // are gone and using them would only end in NoClassDefFoundError.
        for (String dependency : getPluginMeta().getPluginDependencies()) {
            if (!getServer().getPluginManager().isPluginEnabled(dependency)) {
                dependenciesMissing = true;
                getLogger().severe(dependency + " is not running (see its errors above), so " + getName() + " stays off.");
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }
        nexus = Nexus.api();
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        settings = EconomySettings.from(config, getLogger());
        List<Account> stored;
        boolean lazy;
        try {
            repository = new AccountRepository(nexus.database());
            lazy = lazyAccounts(repository.count());
            // Lazy mode reads accounts when they are needed; only the players already online are loaded now.
            stored = lazy ? onlineAccounts() : repository.loadAll();
            extra = new ExtraCurrencies(this, nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not load balances from the database; disabling NexusEconomy so no "
                    + "balance is overwritten.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        ledger = new Ledger(this, repository);
        ledger.configure(settings);
        ledger.lazy(lazy);
        String sharedSetting = config.getString("storage.shared-balances", "auto").toLowerCase(Locale.ROOT);
        boolean sharedMode = sharedSetting.equals("true") || (sharedSetting.equals("auto")
                && nexus.database().type() == dev.nexus.core.database.DatabaseType.MYSQL && getServer().getPluginManager().getPlugin("NexusNetwork") != null);
        ledger.shared(sharedMode);
        if (sharedMode) {
            getLogger().info("Shared balances: changes are written as additions and re-read from the database, so several servers can share this economy.");
        }
        ledger.load(stored);
        if (lazy) {
            ledger.rebuildTop();
        }
        extra.configure(config, nexus.economy().currencies());
        ledger.alerts(this::alert);
        bank = new Bank(this);
        payments = new Payments(this);
        importer = new Importer(this);
        setUpProvider();
        getServer().getPluginManager().registerEvents(this, this);
        for (Player online : getServer().getOnlinePlayers()) {
            onlineAccount(online);
        }
        EconomyCommands.registerAll(this);
        registerPlaceholders();
        startTasks();
        nexus.modules().register(this, "economy", this::reload);
        getLogger().info((lazy ? "Lazy account loading on (" + ledger.accountCount() + " stored accounts). "
                : "Loaded " + stored.size() + " accounts. ") + "Economy mode: "
                + settings.mode().name().toLowerCase(Locale.ROOT) + ".");
        // Other economy plugins may register with Vault after us; report the final state once everything has loaded.
        getServer().getScheduler().runTask(this, this::reportProvider);
    }

    /** config.yml {@code storage.lazy-accounts}: true, false, or auto (lazy above {@code storage.lazy-threshold}). */
    private boolean lazyAccounts(long stored) {
        String mode = config.getString("storage.lazy-accounts", "auto").toLowerCase(Locale.ROOT);
        return switch (mode) {
            case "true", "on", "yes" -> true;
            case "false", "off", "no" -> false;
            default -> stored > Math.max(0, config.getInt("storage.lazy-threshold", 5000));
        };
    }

    private List<Account> onlineAccounts() throws SQLException {
        List<Account> out = new java.util.ArrayList<>();
        for (Player p : getServer().getOnlinePlayers()) {
            Account a = repository.loadOne(p.getUniqueId());
            if (a != null) {
                out.add(a);
            }
        }
        return out;
    }

    public ExtraCurrencies currencies() {
        return extra;
    }

    private void setUpProvider() {
        EconomySettings.Mode mode = settings.mode();
        if (mode == EconomySettings.Mode.EXTERNAL) {
            return;
        }
        if (getServer().getPluginManager().getPlugin("Vault") != null) {
            try {
                VaultHook hook = new VaultHook(this);
                hook.register(mode == EconomySettings.Mode.NEXUS);
                vaultHook = hook;
                nexus.economy().refresh(getServer());
            } catch (LinkageError e) {
                getLogger().log(Level.WARNING, "Vault is installed but its API could not be loaded.", e);
            }
            return;
        }
        // No Vault: hand NexusCore our balances directly so every Nexus plugin has money.
        nexus.economy().setProvider(new LedgerProvider(this));
        coreProviderSet = true;
    }

    private void reportProvider() {
        boolean ledgerIsTruth = coreProviderSet || (vaultHook instanceof VaultHook h && h.isActive());
        if (ledgerIsTruth && nexus.ledger() instanceof dev.nexus.core.ledger.Ledgers l) {
            atomicLedger = new AtomicLedger(this);
            l.setProvider(atomicLedger);
            nexus.capabilities().provide("ledger.atomic", getName());
        }
        if (vaultHook != null) {
            VaultHook hook = (VaultHook) vaultHook;
            if (hook.isActive()) {
                getLogger().info("NexusEconomy is the server economy (through Vault).");
                if (!hook.others().isEmpty()) {
                    getLogger().warning("Another economy plugin is also installed (" + hook.others().getFirst().getName()
                            + "). Nexus uses NexusEconomy because provider is 'nexus'. Import balances once with "
                            + "/eco import vault or /eco import essentials, and turn off the other plugin's economy.");
                }
            } else {
                getLogger().info("Using " + hook.activeName() + " for money; NexusEconomy adds commands, menus and "
                        + "history on top of it (set provider: nexus to use NexusEconomy balances instead).");
            }
        } else if (coreProviderSet) {
            getLogger().info("Vault is not installed; NexusEconomy provides money to the Nexus plugins directly.");
        } else {
            getLogger().info("provider is 'external': using " + nexus.economy().providerName() + " for money.");
        }
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (sharedTask != null) {
            sharedTask.cancel();
        }
        if (topTask != null) {
            topTask.cancel();
        }
        if (purgeTask != null) {
            purgeTask.cancel();
        }
        if (vaultHook != null) {
            ((VaultHook) vaultHook).unregister();
        }
        if (nexus != null) {
            nexus.capabilities().withdrawAll(getName());
            if (atomicLedger != null && nexus.ledger() instanceof dev.nexus.core.ledger.Ledgers l) {
                l.clearProvider(atomicLedger);
            }
        }
        if (coreProviderSet && nexus != null) {
            nexus.economy().setProvider(null);
            nexus.economy().refresh(getServer());
        }
        if (ledger != null) {
            ledger.flush();
            if (ledger.hasPendingWrites()) {
                getLogger().severe("Some balance changes could not be saved; see the errors above.");
            }
        }
        if (nexus != null) {
            nexus.placeholders().unregister("economy");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    /** Reloads settings, menus and messages. The provider mode needs a restart. */
    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        EconomySettings fresh = EconomySettings.from(config, getLogger());
        if (fresh.mode() != settings.mode()) {
            getLogger().warning("provider changed to '" + fresh.mode().name().toLowerCase(Locale.ROOT)
                    + "'; restart the server to switch economies. Keeping '"
                    + settings.mode().name().toLowerCase(Locale.ROOT) + "' until then.");
            fresh = new EconomySettings(settings.mode(), fresh.format(), fresh.nameSingular(), fresh.namePlural(),
                    fresh.allowSuffixes(), fresh.startingBalance(), fresh.maxBalance(), fresh.payMin(), fresh.payMax(),
                    fresh.payCooldownMillis(), fresh.payConfirmAbove(), fresh.payOffline(), fresh.payTaxPercent(),
                    fresh.largeTransactionAlert(), fresh.incomePerMinuteAlert(), fresh.retentionDays(), fresh.baltopSize(),
                    fresh.baltopRefreshSeconds(), fresh.baltopExclude(), fresh.saveDelayTicks());
        }
        settings = fresh;
        ledger.configure(settings);
        extra.configure(config, nexus.economy().currencies());
        nexus.commands().unregisterAll(this);
        EconomyCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
        startTasks();
    }

    private void startTasks() {
        if (topTask != null) {
            topTask.cancel();
        }
        long period = settings.baltopRefreshSeconds() * 20L;
        topTask = getServer().getScheduler().runTaskTimerAsynchronously(this, ledger::rebuildTop, period, period);
        if (sharedTask != null) {
            sharedTask.cancel();
        }
        sharedTask = ledger.isShared() ? getServer().getScheduler().runTaskTimerAsynchronously(this, ledger::refreshShared, 20L, 20L) : null;
        if (purgeTask == null) {
            purgeTask = getServer().getScheduler().runTaskTimerAsynchronously(this, this::purgeHistory, 20L * 60, 20L * 60 * 60 * 24);
        }
    }

    private void purgeHistory() {
        int days = settings.retentionDays();
        if (days <= 0) {
            return;
        }
        long cutoff = System.currentTimeMillis() - days * 86_400_000L;
        repository.purgeOlderThan(cutoff).thenAccept(n -> {
            if (n > 0) {
                getLogger().info("Deleted " + n + " transactions older than " + days + " days.");
            }
        });
    }

    // ---- events ----

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        onlineAccount(event.getPlayer());
    }

    private void onlineAccount(Player p) {
        if (isNexusActive()) {
            ledger.ensure(p.getUniqueId(), p.getName());
        }
        extra.preload(p.getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        ledger.forgetIncome(event.getPlayer().getUniqueId());
        payments.forget(event.getPlayer().getUniqueId());
        UUID left = event.getPlayer().getUniqueId();
        extra.forget(left);
        if (ledger.isLazy()) {
            // After the next save, unless they came back.
            getServer().getScheduler().runTaskLater(this, () -> {
                if (getServer().getPlayer(left) == null) {
                    ledger.unload(left);
                }
            }, Math.max(100L, settings.saveDelayTicks() * 3));
        }
    }

    // ---- alerts ----

    private void alert(String text) {
        Runnable send = () -> {
            getLogger().warning("[alert] " + text);
            nexus.audit().record(getServer().getConsoleSender(), this, "economy.alert", "", text);
            Placeholders ph = Placeholders.of("text", text);
            for (Player p : getServer().getOnlinePlayers()) {
                if (p.hasPermission("nexuseconomy.admin.alerts")) {
                    messages.send(p, "admin.alert", ph);
                }
            }
        };
        if (getServer().isPrimaryThread()) {
            send.run();
        } else if (isEnabled()) {
            getServer().getScheduler().runTask(this, send);
        }
    }

    // ---- placeholders ----

    private void registerPlaceholders() {
        nexus.placeholders().register("economy", (player, params) -> {
            String p = params.toLowerCase(Locale.ROOT);
            if (p.equals("provider")) {
                return bank.providerName();
            }
            if (p.equals("symbol")) {
                return settings.format().symbol();
            }
            if (p.equals("total")) {
                return settings.format().format(ledger.totalMoney());
            }
            if (p.startsWith("currency_")) {
                // currency_<id> (formatted) and currency_<id>_raw
                String rest = p.substring("currency_".length());
                boolean raw = rest.endsWith("_raw");
                var currency = extra.get(raw ? rest.substring(0, rest.length() - 4) : rest);
                if (currency.isEmpty() || player == null) {
                    return null;
                }
                long units = currency.get().units(player.getUniqueId());
                return raw ? currency.get().formatter().plain(units) : currency.get().formatter().format(units);
            }
            if (p.startsWith("top_")) {
                // top_<n>_name, top_<n>_balance, top_<n>_balance_formatted
                String[] parts = p.split("_", 3);
                if (parts.length < 3) {
                    return null;
                }
                int n;
                try {
                    n = Integer.parseInt(parts[1]);
                } catch (NumberFormatException e) {
                    return null;
                }
                List<Account> top = ledger.top();
                if (n < 1 || n > top.size()) {
                    return "";
                }
                Account a = top.get(n - 1);
                return switch (parts[2]) {
                    case "name" -> a.name();
                    case "balance" -> settings.format().plain(a.balance());
                    case "balance_formatted" -> settings.format().format(a.balance());
                    default -> null;
                };
            }
            if (player == null) {
                return null;
            }
            long balance = bank.balance(player.getUniqueId());
            return switch (p) {
                case "balance" -> settings.format().plain(balance);
                case "balance_formatted" -> settings.format().format(balance);
                case "balance_int" -> String.valueOf(Money.toDecimal(balance).longValue());
                case "rank" -> {
                    int r = ledger.rank(player.getUniqueId());
                    yield r == 0 ? "-" : String.valueOf(r);
                }
                default -> null;
            };
        });
    }

    // ---- accessors ----

    /** True when NexusEconomy's own balances are the server's money. */
    public boolean isNexusActive() {
        if (settings.mode() == EconomySettings.Mode.EXTERNAL) {
            return false;
        }
        if (vaultHook != null) {
            return ((VaultHook) vaultHook).isActive();
        }
        return coreProviderSet;
    }

    /** Vault hook, or null when Vault is not installed or the mode is external. */
    public VaultHook vaultHook() {
        return vaultHook == null ? null : (VaultHook) vaultHook;
    }

    /** A chat-prompt text from messages.yml with {@code <prefix>} and {@code <player>} filled in. */
    public String promptText(String key, String player) {
        return messages.text(key, "", null)
                .replace("<player>", dev.nexus.core.message.TextFormatter.escape(player));
    }

    public String reason(LedgerResult.Reason reason) {
        return messages.file().getString("reasons." + reason.name(), reason.name().toLowerCase(Locale.ROOT));
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public ConfigFile settingsFile() {
        return config;
    }

    public ConfigFile menus() {
        return menus;
    }

    public MessageBundle messages() {
        return messages;
    }

    public EconomySettings settings() {
        return settings;
    }

    public Ledger ledger() {
        return ledger;
    }

    public Bank bank() {
        return bank;
    }

    public Payments payments() {
        return payments;
    }

    public Importer importer() {
        return importer;
    }

    public AccountRepository repository() {
        return repository;
    }
}
