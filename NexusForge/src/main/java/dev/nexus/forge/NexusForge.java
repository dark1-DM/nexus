package dev.nexus.forge;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.item.CustomItemProvider;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.forge.command.ForgeCommands;
import dev.nexus.items.event.ItemRefreshedEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.logging.Level;

/** NexusForge: upgrades, quality, reforging, sockets and gems, set bonuses, salvage and repair for weapons and armour. */
public class NexusForge extends JavaPlugin implements Listener {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile defs;
    private ConfigFile menus;
    private MessageBundle messages;
    private ForgeService service;
    private SetBonuses sets;
    private dev.nexus.items.NexusItems items;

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
        items = (dev.nexus.items.NexusItems) getServer().getPluginManager().getPlugin("NexusItems");
        config = nexus.configs().load(this, "config.yml");
        defs = nexus.configs().loadContent(this, "forge.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        ForgeStore store;
        try {
            store = new ForgeStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the forge tables; disabling NexusForge.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        ForgeSettings settings = ForgeSettings.load(config, defs, getLogger());
        service = new ForgeService(this, nexus, store, settings, config, stack -> items.factory().idOf(stack));
        sets = new SetBonuses(this, () -> service.settings(), stack -> items.factory().idOf(stack));
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(sets, this);
        getServer().getServicesManager().register(ForgeService.class, service, this, ServicePriority.Normal);
        nexus.customItems().register(new ForgeProvider());
        ForgeCommands.registerAll(this);
        sets.refreshAll();
        for (var p : getServer().getOnlinePlayers()) {
            getServer().getScheduler().runTaskAsynchronously(this, () -> service.loadPity(p.getUniqueId()));
        }
        nexus.capabilities().provide("rpg.forge", getName());
        nexus.modules().register(this, "forge", this::reload);
        getLogger().info("Forge ready: " + settings.gems().size() + " gems, " + settings.sets().size() + " sets, " + settings.mods().size() + " modifiers.");
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        var id = event.getPlayer().getUniqueId();
        getServer().getScheduler().runTaskAsynchronously(this, () -> service.loadPity(id));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        service.forget(event.getPlayer().getUniqueId());
    }

    /** NexusItems rebuilt a stack: the data was copied over, the lore and the modifiers are drawn again. */
    @EventHandler
    public void onItemRefreshed(ItemRefreshedEvent event) {
        service.codec().redraw(event.getResult());
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (sets != null) {
            sets.clearAll();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.customItems().unregister("forge");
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
        service.update(ForgeSettings.load(config, defs, getLogger()), config);
        nexus.commands().unregisterAll(this);
        ForgeCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
        sets.refreshAll();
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

    public ForgeService service() {
        return service;
    }

    public SetBonuses sets() {
        return sets;
    }

    /** Lets crates, rewards and shops hand out gems and protection charms as {@code forge:gem:<id>} and {@code forge:charm}. */
    private final class ForgeProvider implements CustomItemProvider {
        @Override
        public String namespace() {
            return "forge";
        }

        @Override
        public boolean available() {
            return isEnabled();
        }

        @Override
        public ItemStack create(String id, int amount) {
            ItemStack stack;
            if (id.equals("charm")) {
                stack = service.charmItem();
            } else if (id.startsWith("gem:") && service.settings().gems().containsKey(id.substring(4))) {
                stack = service.gemItem(service.settings().gems().get(id.substring(4)));
            } else {
                return null;
            }
            stack.setAmount(Math.max(1, Math.min(stack.getMaxStackSize(), amount)));
            return stack;
        }

        @Override
        public String identify(ItemStack item) {
            if (service.isCharm(item)) {
                return "charm";
            }
            return service.gemOf(item).map(g -> "gem:" + g.id()).orElse(null);
        }

        @Override
        public Collection<String> ids() {
            List<String> out = new ArrayList<>(List.of("charm"));
            service.settings().gems().keySet().forEach(g -> out.add("gem:" + g));
            return out;
        }
    }
}
