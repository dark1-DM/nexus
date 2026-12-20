package dev.nexus.pets;

import dev.nexus.core.admin.AdminSection;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.item.CustomItemProvider;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.pets.command.PetCommands;
import dev.nexus.pets.event.PetListener;
import dev.nexus.pets.menu.PetsMenu;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.logging.Level;

/** NexusPets: pets that follow, defend and level up. Entities are temporary; the database holds the pets. */
public class NexusPets extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile pets;
    private ConfigFile menus;
    private MessageBundle messages;
    private PetService service;
    private BukkitTask tickTask;
    private BukkitTask saveTask;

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
        pets = nexus.configs().loadContent(this, "pets.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        PetStore store;
        try {
            store = new PetStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the pet tables; disabling NexusPets.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new PetService(this, nexus, store, catalog(), PetSettings.from(config), messages);
        service.hooks(PetHooks.create(getServer().getPluginManager()));
        getServer().getPluginManager().registerEvents(new PetListener(this, service), this);
        getServer().getServicesManager().register(PetService.class, service, this, ServicePriority.Normal);
        nexus.customItems().register(new PetItems());
        PetCommands.registerAll(this);
        registerPlaceholders();
        // pets of a crashed run can still sit in loaded chunks (spawn area): clear them before anyone logs in
        int purged = 0;
        for (var w : getServer().getWorlds()) {
            purged += service.purgeStray(new ArrayList<Entity>(w.getEntities()));
        }
        if (purged > 0) {
            getLogger().info("Removed " + purged + " leftover pet entities.");
        }
        for (Player p : getServer().getOnlinePlayers()) {
            service.load(p);
        }
        tickTask = getServer().getScheduler().runTaskTimer(this, service::tick, 10L, 10L);
        saveTask = getServer().getScheduler().runTaskTimer(this, service::saveDirty, 1200L, 1200L);
        nexus.capabilities().provide("rpg.pets", getName());
        nexus.adminSections().register(new AdminSection("pets", getName(), "Pets", "Your stable", Material.BONE, "nexuspets.use", p -> new PetsMenu(this).open(p)));
        nexus.modules().register(this, "pets", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("pets_out", String.valueOf(service.outCount()));
            out.put("pets_summoned", String.valueOf(service.summoned()));
            out.put("pets_downed", String.valueOf(service.downs()));
        });
        getLogger().info("Loaded " + service.catalog().size() + " pet species.");
    }

    private PetCatalog catalog() {
        return PetCatalog.load(pets.getSection("pets"), getLogger());
    }

    private void registerPlaceholders() {
        nexus.placeholders().register("pets", (player, params) -> {
            Player online = player == null ? null : player.getPlayer();
            if (online == null) {
                return null;
            }
            var out = service.active(online.getUniqueId());
            return switch (params) {
                case "count" -> String.valueOf(service.owned(online.getUniqueId()).size());
                case "limit" -> String.valueOf(service.stableLimit(online));
                case "name" -> out.map(p -> p.name).orElse("");
                case "level" -> out.map(p -> String.valueOf(p.level)).orElse("");
                case "mode" -> service.mode(online.getUniqueId()).key();
                default -> null;
            };
        });
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        for (BukkitTask t : new BukkitTask[]{tickTask, saveTask}) {
            if (t != null) {
                t.cancel();
            }
        }
        if (service != null) {
            service.shutdown();
            for (Player p : getServer().getOnlinePlayers()) {
                service.clearPassives(p);
            }
        }
        HandlerList.unregisterAll(this);
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.customItems().unregister("pets");
            nexus.capabilities().withdrawAll(getName());
            nexus.adminSections().unregisterAll(getName());
            nexus.placeholders().unregister("pets");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        pets.reload();
        menus.reload();
        messages.reload();
        service.update(catalog(), PetSettings.from(config));
        nexus.commands().unregisterAll(this);
        PetCommands.registerAll(this);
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

    public PetService service() {
        return service;
    }

    /** {@code pets:<species>} gives an egg (level 1) that hatches into that pet; crates, shops and loot can use it. */
    private final class PetItems implements CustomItemProvider {
        @Override
        public String namespace() {
            return "pets";
        }

        @Override
        public boolean available() {
            return isEnabled();
        }

        @Override
        public ItemStack create(String id, int amount) {
            ItemStack egg = service.egg(id, 1);
            if (egg != null) {
                egg.setAmount(Math.max(1, amount));
            }
            return egg;
        }

        @Override
        public String identify(ItemStack item) {
            String[] e = service.eggOf(item);
            return e == null || e.length < 2 || !"1".equals(e[1]) ? null : e[0];
        }

        @Override
        public Collection<String> ids() {
            List<String> out = new ArrayList<>();
            for (PetSpecies s : service.catalog().all()) {
                out.add(s.id());
            }
            return out;
        }
    }
}
