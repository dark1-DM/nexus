package dev.nexus.world;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.world.command.RegionCommands;
import dev.nexus.world.listener.MovementListener;
import dev.nexus.world.listener.ProtectionListener;
import dev.nexus.world.listener.WandListener;
import dev.nexus.world.region.Region;
import dev.nexus.world.region.RegionFlag;
import dev.nexus.world.region.RegionManager;
import dev.nexus.world.region.RegionStore;
import dev.nexus.world.select.Selection;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * NexusWorld: admin regions with flags (players protect their own land with NexusClaims). Other Nexus plugins see
 * the regions through {@code Nexus.api().regions()}.
 */
public class NexusWorld extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private RegionManager regions;
    private NamespacedKey wandKey;
    private MovementListener movement;
    private final Map<UUID, Selection> selections = new ConcurrentHashMap<>();
    private final Map<String, Long> denyCooldowns = new ConcurrentHashMap<>();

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
        if (!nexus.versions().require(this, 8)) {
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        wandKey = new NamespacedKey(this, "wand");
        regions = new RegionManager(new RegionStore(new File(getDataFolder(), "regions"), getLogger()),
                getLogger(), p -> nexus.permissions().has(p, "nexusworld.bypass"),
                (p, flag) -> nexus.permissions().has(p, "nexusworld.bypass." + flag.key()));
        regions.load();
        nexus.regions().setProvider(regions);
        getServer().getPluginManager().registerEvents(new ProtectionListener(this), this);
        movement = new MovementListener(this);
        getServer().getPluginManager().registerEvents(movement, this);
        getServer().getPluginManager().registerEvents(new WandListener(this), this);
        RegionCommands.registerAll(this);
        nexus.placeholders().register("world", (player, params) -> {
            Player p = player == null ? null : player.getPlayer();
            if (p == null) {
                return params.equals("count") ? String.valueOf(regions.count()) : null;
            }
            List<Region> here = regions.at(p.getLocation()).stream().filter(r -> !r.isGlobal()).toList();
            return switch (params) {
                case "region" -> here.isEmpty() ? "" : here.get(0).id();
                case "regions" -> here.stream().map(Region::id).collect(Collectors.joining(", "));
                case "count" -> String.valueOf(regions.count());
                case "pvp" -> String.valueOf(regions.allows(p.getLocation(), RegionFlag.PVP, null));
                default -> null;
            };
        });
        nexus.modules().register(this, "world", this::reload);
        nexus.modules().statistics(this, out -> out.put("regions", String.valueOf(regions.count())));
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (nexus != null) {
            if (regions != null) {
                nexus.regions().clearProvider(regions);
                regions.shutdown();
            }
            if (movement != null) {
                movement.restoreFlight();
            }
            nexus.placeholders().unregister("world");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        regions.load();
        nexus.commands().unregisterAll(this);
        RegionCommands.registerAll(this);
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

    public RegionManager regions() {
        return regions;
    }

    public Selection selection(Player player) {
        return selections.computeIfAbsent(player.getUniqueId(), u -> new Selection());
    }

    public void forget(UUID player) {
        selections.remove(player);
        denyCooldowns.keySet().removeIf(k -> k.startsWith(player + ":"));
    }

    /** Sends a "you can't do that here" message, at most once per cooldown per player and flag. */
    public void deny(Player player, RegionFlag flag) {
        String key = player.getUniqueId() + ":" + flag.key();
        long now = System.currentTimeMillis();
        long cooldown = config.getLong("deny-message-cooldown-ms", 1500);
        Long last = denyCooldowns.get(key);
        if (last != null && now - last < cooldown) {
            return;
        }
        denyCooldowns.put(key, now);
        messages.send(player, "deny." + flag.key(), Placeholders.of("flag", flag.key()));
    }

    // ------------------------------------------------------------------ wand

    public Material wandMaterial() {
        Material m = Material.matchMaterial(config.getString("wand.material", "BLAZE_ROD"));
        return m == null || !m.isItem() ? Material.BLAZE_ROD : m;
    }

    public ItemStack createWand(Player viewer) {
        ItemStack item = new ItemStack(wandMaterial());
        item.editMeta(meta -> {
            meta.displayName(messages.get("wand.name", null, viewer));
            meta.lore(messages.lines("wand.lore", null, viewer));
            meta.getPersistentDataContainer().set(wandKey, PersistentDataType.BYTE, (byte) 1);
        });
        return item;
    }

    public boolean isWand(ItemStack item) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(wandKey, PersistentDataType.BYTE);
    }
}
