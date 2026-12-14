package dev.nexus.magic;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.flag.FlagDefinition;
import dev.nexus.core.item.CustomItemProvider;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.magic.command.MagicCommands;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.logging.Level;

/** NexusMagic: spells with mana, mastery, spellbooks, scrolls, summons and a crafting station. */
public class NexusMagic extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile defs;
    private ConfigFile menus;
    private MessageBundle messages;
    private MagicService service;
    private MagicListener listener;
    private BukkitTask saver;
    private BukkitTask bar;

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
        defs = nexus.configs().loadContent(this, "spells.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        MagicStore store;
        try {
            store = new MagicStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the magic tables; disabling NexusMagic.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        MagicSettings settings = MagicSettings.from(config);
        service = new MagicService(this, nexus, store, MagicCatalog.load(defs, settings.summonTypes(), getLogger()), settings);
        listener = new MagicListener(this, service);
        getServer().getPluginManager().registerEvents(listener, this);
        getServer().getServicesManager().register(MagicService.class, service, this, ServicePriority.Normal);
        nexus.customItems().register(new MagicItems());
        nexus.flags().register(new FlagDefinition("magic-cast", getName(), "Spells can be cast here", true));
        MagicCommands.registerAll(this);
        registerPlaceholders();
        for (Player p : getServer().getOnlinePlayers()) {
            service.load(p);
        }
        long save = Math.max(60, config.getLong("save-interval-seconds", 120)) * 20L;
        saver = getServer().getScheduler().runTaskTimer(this, service::saveAll, save, save);
        bar = getServer().getScheduler().runTaskTimer(this, listener::tickBar, 10L, 10L);
        nexus.capabilities().provide("rpg.magic", getName());
        nexus.modules().register(this, "magic", this::reload);
        getLogger().info("Loaded " + service.catalog().size() + " spells.");
    }

    private void registerPlaceholders() {
        nexus.placeholders().register("magic", (player, params) -> {
            Player online = player == null ? null : player.getPlayer();
            if (online == null) {
                return null;
            }
            return switch (params) {
                case "mana" -> String.valueOf((int) service.mana(online.getUniqueId()));
                case "max" -> String.valueOf((int) service.maxMana(online.getUniqueId()));
                case "known" -> String.valueOf(service.known(online.getUniqueId()).size());
                default -> null;
            };
        });
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (saver != null) {
            saver.cancel();
        }
        if (bar != null) {
            bar.cancel();
        }
        if (service != null) {
            service.saveAll();
            service.clearAll();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.customItems().unregister("magic");
            nexus.flags().unregisterAll(getName());
            nexus.placeholders().unregister("magic");
            nexus.capabilities().withdrawAll(getName());
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        defs.reload();
        menus.reload();
        messages.reload();
        MagicSettings settings = MagicSettings.from(config);
        service.update(MagicCatalog.load(defs, settings.summonTypes(), getLogger()), settings);
        nexus.commands().unregisterAll(this);
        MagicCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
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

    public MagicService service() {
        return service;
    }

    public MagicListener listener() {
        return listener;
    }

    /** Spellbooks and scrolls as {@code magic:book:<spell>} and {@code magic:scroll:<spell>}, for crates, shops and kits. */
    private final class MagicItems implements CustomItemProvider {
        @Override
        public String namespace() {
            return "magic";
        }

        @Override
        public boolean available() {
            return isEnabled();
        }

        @Override
        public ItemStack create(String id, int amount) {
            String[] parts = id.split(":");
            if (parts.length != 2) {
                return null;
            }
            SpellDef spell = service.catalog().get(parts[1]);
            if (spell == null) {
                return null;
            }
            ItemStack stack = parts[0].equals("book") ? service.book(spell) : parts[0].equals("scroll") ? service.scroll(spell) : null;
            if (stack != null && parts[0].equals("scroll")) {
                stack.setAmount(Math.max(1, Math.min(16, amount)));
            }
            return stack;
        }

        @Override
        public String identify(ItemStack item) {
            String book = service.bookSpell(item);
            if (book != null) {
                return "book:" + book;
            }
            String scroll = service.scrollSpell(item);
            return scroll == null ? null : "scroll:" + scroll;
        }

        @Override
        public Collection<String> ids() {
            List<String> out = new ArrayList<>();
            for (SpellDef s : service.catalog().all()) {
                out.add("book:" + s.id());
                out.add("scroll:" + s.id());
            }
            return out;
        }
    }
}
