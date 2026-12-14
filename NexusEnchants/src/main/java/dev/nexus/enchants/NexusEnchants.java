package dev.nexus.enchants;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.item.CustomItemProvider;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.enchants.command.EnchantCommands;
import dev.nexus.items.event.ItemRefreshedEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** NexusEnchants: custom enchantments with levels, conflicts, caps, books, anvil and table rules. */
public class NexusEnchants extends JavaPlugin implements Listener {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile defs;
    private ConfigFile menus;
    private MessageBundle messages;
    private EnchantService service;
    private EnchantListener listener;
    private BukkitTask timer;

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
        defs = nexus.configs().loadContent(this, "enchants.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        service = new EnchantService(this, EnchantCatalog.load(defs, getLogger()), config);
        listener = new EnchantListener(this, service);
        getServer().getPluginManager().registerEvents(listener, this);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getServicesManager().register(EnchantService.class, service, this, ServicePriority.Normal);
        nexus.customItems().register(new BookProvider());
        EnchantCommands.registerAll(this);
        startTimer();
        registerPlaceholders();
        nexus.capabilities().provide("rpg.enchants", getName());
        nexus.modules().register(this, "enchants", this::reload);
        getLogger().info("Loaded " + service.catalog().size() + " enchantments.");
    }

    private void startTimer() {
        if (timer != null) {
            timer.cancel();
        }
        long t = Math.max(20, config.getLong("worn.interval-ticks", 40));
        timer = getServer().getScheduler().runTaskTimer(this, listener::tickWorn, t, t);
    }

    private void registerPlaceholders() {
        nexus.placeholders().register("enchants", (player, params) -> {
            Player online = player == null ? null : player.getPlayer();
            if (online == null) {
                return null;
            }
            if (params.startsWith("held_")) {
                return String.valueOf(service.levelOf(online.getInventory().getItemInMainHand(), params.substring(5)));
            }
            if (params.equals("held_count")) {
                return String.valueOf(service.enchantsOf(online.getInventory().getItemInMainHand()).size());
            }
            return null;
        });
    }

    /** A stack NexusItems rebuilt keeps its enchantment data; only the lore needs drawing again. */
    @EventHandler
    public void onItemRefreshed(ItemRefreshedEvent event) {
        service.redraw(event.getResult());
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (timer != null) {
            timer.cancel();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.customItems().unregister("enchants");
            nexus.placeholders().unregister("enchants");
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
        service.update(EnchantCatalog.load(defs, getLogger()), config);
        startTimer();
        nexus.commands().unregisterAll(this);
        EnchantCommands.registerAll(this);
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

    public EnchantService service() {
        return service;
    }

    /** Lets rewards, crates, shops and kits hand out enchanted books as {@code enchants:<id>:<level>}. */
    private final class BookProvider implements CustomItemProvider {
        @Override
        public String namespace() {
            return "enchants";
        }

        @Override
        public boolean available() {
            return isEnabled();
        }

        @Override
        public ItemStack create(String id, int amount) {
            String[] parts = id.split(":");
            EnchantDef def = service.catalog().get(parts[0]);
            if (def == null) {
                return null;
            }
            int level = 1;
            if (parts.length > 1) {
                try {
                    level = Integer.parseInt(parts[1]);
                } catch (NumberFormatException e) {
                    return null;
                }
            }
            if (level < 1 || level > def.maxLevel()) {
                return null;
            }
            ItemStack book = service.book(def, level);
            book.setAmount(1); // books carry one enchantment each and do not stack
            return book;
        }

        @Override
        public String identify(ItemStack item) {
            return service.bookInfo(item).map(b -> b.def().id() + ":" + b.level()).orElse(null);
        }

        @Override
        public Collection<String> ids() {
            List<String> out = new ArrayList<>();
            for (EnchantDef def : service.catalog().all()) {
                for (int l = 1; l <= def.maxLevel(); l++) {
                    out.add(def.id() + ":" + l);
                }
            }
            return out;
        }
    }
}
