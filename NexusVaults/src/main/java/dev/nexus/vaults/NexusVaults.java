package dev.nexus.vaults;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.item.MaterialPatterns;
import dev.nexus.core.ledger.LedgerService.Leg;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/** Player and guild vaults. */
public class NexusVaults extends JavaPlugin {

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private VaultService service;
    private GuildSupport guilds;
    private Set<Material> blocked = Set.of();
    private final Set<UUID> buying = new HashSet<>();
    private BukkitTask ticker;
    private boolean dependenciesMissing;

    @Override
    public void onEnable() {
        for (String dependency : getPluginMeta().getPluginDependencies()) {
            if (!getServer().getPluginManager().isPluginEnabled(dependency)) {
                dependenciesMissing = true;
                getLogger().severe(dependency + " is not running (see its errors above), so " + getName() + " stays off.");
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }
        nexus = Nexus.api();
        if (!nexus.versions().require(this, 10)) {
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        try {
            service = new VaultService(this, new VaultStore(nexus.database()));
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the vault tables; disabling NexusVaults.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        loadBlocked();
        getServer().getPluginManager().registerEvents(new VaultListener(this), this);
        if (getServer().getPluginManager().isPluginEnabled("NexusGuilds")) {
            guilds = new GuildSupport(this);
        }
        VaultCommands.registerAll(this);
        nexus.modules().register(this, "vaults", this::reload);
        ticker = getServer().getScheduler().runTaskTimer(this, service::tick, 200L, 200L);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (ticker != null) {
            ticker.cancel();
        }
        if (service != null) {
            service.shutdown();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        loadBlocked();
        nexus.commands().unregisterAll(this);
        VaultCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    private void loadBlocked() {
        blocked = MaterialPatterns.expand(config.getStringList("blocked-items"), getLogger(), "blocked-items");
    }

    boolean blocked(Material material) {
        return blocked.contains(material);
    }

    // ---- own pages ----

    /** How many pages a player may put things into. */
    int allowedPages(Player player, int bought) {
        int max = Math.max(1, config.getInt("max-pages", 10));
        int granted = Math.max(1, config.getInt("default-pages", 1));
        for (int n = max; n > granted; n--) {
            if (player.hasPermission("nexusvaults.pages." + n)) {
                granted = n;
                break;
            }
        }
        return Math.min(max, granted + Math.max(0, bought));
    }

    private void withBought(Player player, java.util.function.IntConsumer then) {
        service.store().bought(player.getUniqueId()).whenComplete((bought, error) -> getServer().getScheduler().runTask(this, () -> {
            if (!player.isOnline()) {
                return;
            }
            if (error != null) {
                getLogger().log(Level.WARNING, "Could not read bought vault pages", error);
                messages.send(player, "error.failed");
                return;
            }
            then.accept(bought);
        }));
    }

    void openMenu(Player player) {
        withBought(player, bought -> {
            int allowed = allowedPages(player, bought);
            if (allowed == 1 && !canBuy()) {
                open(player, 1, allowed);
            } else {
                new PagesMenu(this, allowed).open(player);
            }
        });
    }

    void openOwn(Player player, int page) {
        withBought(player, bought -> open(player, page, allowedPages(player, bought)));
    }

    private void open(Player player, int page, int allowed) {
        if (page < 1 || page > Math.max(allowed, config.getInt("max-pages", 10))) {
            messages.send(player, "error.no-page");
            return;
        }
        // a page the player no longer has (a rank ran out) still lets them take their things out
        service.open(player, player.getUniqueId().toString(), page, messages.get("title.own", Placeholders.of("page", String.valueOf(page)), player),
                () -> page <= allowed, () -> true);
    }

    void openRecovery(Player player) {
        String owner = "r:" + player.getUniqueId();
        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            try {
                List<Integer> pages = service.store().pagesWithItems(owner);
                getServer().getScheduler().runTask(this, () -> {
                    if (pages.isEmpty()) {
                        messages.send(player, "error.nothing");
                        return;
                    }
                    int page = pages.getFirst();
                    service.open(player, owner, page, messages.get("title.recovery", Placeholders.of("page", String.valueOf(page)), player),
                            () -> false, () -> true);
                });
            } catch (SQLException e) {
                getLogger().log(Level.WARNING, "Could not look for recovered vault items", e);
            }
        });
    }

    // ---- buying ----

    private boolean canBuy() {
        return config.getDouble("buy.price", 5000) > 0 && config.getInt("buy.max-bought", 3) > 0 && nexus.economy().isAvailable();
    }

    String price() {
        return nexus.economy().format(config.getDouble("buy.price", 5000));
    }

    void buy(Player player) {
        if (!canBuy()) {
            messages.send(player, "error.buy-off");
            return;
        }
        UUID id = player.getUniqueId();
        if (!buying.add(id)) {
            return;
        }
        double price = config.getDouble("buy.price", 5000);
        service.store().bought(id).whenComplete((bought, error) -> getServer().getScheduler().runTask(this, () -> {
            if (error != null || bought >= config.getInt("buy.max-bought", 3) || allowedPages(player, bought) >= config.getInt("max-pages", 10)) {
                buying.remove(id);
                messages.send(player, error != null ? "error.failed" : "error.buy-max");
                return;
            }
            // one key per page number: the money for a page is taken once, also if the server stops in between
            var paid = nexus.ledger().apply("vaults:page:" + id + ":" + (bought + 1), "vault page", List.of(new Leg(id, -price)));
            if (!paid.ok()) {
                buying.remove(id);
                messages.send(player, "error.buy-money", Placeholders.of("price", price()));
                return;
            }
            service.store().setBought(id, bought + 1).whenComplete((v, failed) -> getServer().getScheduler().runTask(this, () -> {
                buying.remove(id);
                if (failed != null) {
                    getLogger().log(Level.SEVERE, "Vault page " + (bought + 1) + " of " + id + " is paid but not saved; /pv buy again gives it at no cost", failed);
                    messages.send(player, "error.failed");
                    return;
                }
                messages.send(player, "info.bought", Placeholders.of("pages", String.valueOf(allowedPages(player, bought + 1))));
                var top = player.getOpenInventory().getTopInventory();
                if (top != null && top.getHolder(false) instanceof PagesMenu) {
                    openMenu(player);
                }
            }));
        }));
    }

    // ---- guild ----

    boolean memberOf(Player player, String owner) {
        return guilds != null && guilds.member(player, owner);
    }

    String guildOwnerByName(String name) {
        return guilds == null ? null : guilds.ownerByName(name);
    }

    void showLog(Player player) {
        String owner = guilds == null ? null : guilds.ownerOf(player);
        if (owner == null) {
            messages.send(player, "error.no-guild");
            return;
        }
        String name = guilds.nameOf(player);
        service.store().moves(VaultService.lane(owner), owner, 15).thenAccept(moves -> getServer().getScheduler().runTask(this, () -> {
            messages.send(player, moves.isEmpty() ? "info.log-empty" : "info.log-header", Placeholders.of("guild", name));
            for (var m : moves) {
                messages.send(player, "info.log-entry", Placeholders.of("time", nexus.time().formatDateTime(m.at()), "player", m.player(),
                        "action", m.action().toLowerCase(java.util.Locale.ROOT)).add("amount", String.valueOf(m.amount())).add("item", m.item()));
            }
        }));
    }

    NexusAPI nexus() {
        return nexus;
    }

    VaultService service() {
        return service;
    }

    ConfigFile settings() {
        return config;
    }

    ConfigFile menus() {
        return menus;
    }

    MessageBundle messages() {
        return messages;
    }
}
