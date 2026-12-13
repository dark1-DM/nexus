package dev.nexus.holograms;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.placeholder.TextPlaceholders;
import net.kyori.adventure.text.Component;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The entities that show one hologram. Plain holograms have a single shared set of display entities; a personal
 * hologram has one set per viewer, hidden from everybody else. Entities are not persistent, so nothing is left in the
 * world when the plugin is removed or the server stops uncleanly.
 */
final class HologramView {

    /** Height one text line takes at scale 1, and one item line. */
    static final double TEXT_HEIGHT = 0.27;
    static final double ITEM_HEIGHT = 0.6;

    private static final UUID SHARED = new UUID(0, 0);

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final NamespacedKey tag;
    private final Hologram holo;
    private final Map<UUID, Instance> instances = new HashMap<>();
    /** Viewers a restricted shared hologram is currently shown to. */
    private final Set<UUID> shownTo = new HashSet<>();
    /** Service clock value at the last text refresh. */
    long lastUpdate;

    private static final class Instance {
        final List<Display> entities = new ArrayList<>();
        final List<Component> lastText = new ArrayList<>();
        final List<String> lastRaw = new ArrayList<>();
    }

    HologramView(Plugin plugin, NexusAPI nexus, NamespacedKey tag, Hologram holo) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.tag = tag;
        this.holo = holo;
    }

    Hologram hologram() {
        return holo;
    }

    boolean spawned() {
        return !instances.isEmpty();
    }

    int entityCount() {
        return instances.values().stream().mapToInt(i -> i.entities.size()).sum();
    }

    /** Spawns the shared set, for holograms that are not personal. */
    void spawnShared(World world) {
        if (instances.containsKey(SHARED) || holo.personal()) {
            return;
        }
        Instance inst = build(world, null);
        instances.put(SHARED, inst);
        if (holo.restricted()) {
            for (Display d : inst.entities) {
                d.setVisibleByDefault(false);
            }
        }
        lastUpdate = 0;
    }

    /** Spawns (or keeps) the personal set for one viewer. */
    void spawnFor(World world, Player viewer) {
        if (!holo.personal() || instances.containsKey(viewer.getUniqueId())) {
            return;
        }
        Instance inst = build(world, viewer);
        for (Display d : inst.entities) {
            d.setVisibleByDefault(false);
            viewer.showEntity(plugin, d);
        }
        instances.put(viewer.getUniqueId(), inst);
    }

    void removeFor(UUID viewer) {
        Instance inst = instances.remove(viewer);
        if (inst != null) {
            inst.entities.forEach(e -> {
                if (e.isValid()) {
                    e.remove();
                }
            });
        }
    }

    void despawn() {
        for (Instance inst : instances.values()) {
            inst.entities.forEach(e -> {
                if (e.isValid()) {
                    e.remove();
                }
            });
        }
        instances.clear();
        shownTo.clear();
    }

    Set<UUID> personalViewers() {
        Set<UUID> out = new HashSet<>(instances.keySet());
        out.remove(SHARED);
        return out;
    }

    /** Re-reads the text of every line and updates only the entities whose text changed. */
    void refreshText(Map<UUID, Player> online, long clock) {
        for (Map.Entry<UUID, Instance> e : instances.entrySet()) {
            OfflinePlayer viewer = e.getKey().equals(SHARED) ? null : online.get(e.getKey());
            if (!e.getKey().equals(SHARED) && viewer == null) {
                continue;
            }
            Instance inst = e.getValue();
            for (int i = 0; i < inst.entities.size() && i < holo.lines().size(); i++) {
                Line line = holo.lines().get(i);
                if (line.type() != Line.Type.TEXT || !(inst.entities.get(i) instanceof TextDisplay td) || !td.isValid()) {
                    continue;
                }
                String raw = TextPlaceholders.apply(nexus, viewer, line.content());
                if (raw.equals(inst.lastRaw.get(i))) {
                    continue;
                }
                inst.lastRaw.set(i, raw);
                Component c = TextFormatter.parse(raw);
                inst.lastText.set(i, c);
                td.text(c);
            }
        }
        lastUpdate = clock;
    }

    /**
     * Shows or hides a restricted shared hologram for each player: hidden when the player is on the hidden list, lacks
     * the permission, or is outside the view distance.
     */
    void updateVisibility(Iterable<? extends Player> players, java.util.function.BiPredicate<Player, Hologram> allowed) {
        Instance shared = instances.get(SHARED);
        if (shared == null) {
            return;
        }
        for (Player p : players) {
            boolean want = allowed.test(p, holo);
            boolean has = shownTo.contains(p.getUniqueId());
            if (want && !has) {
                shared.entities.forEach(d -> p.showEntity(plugin, d));
                shownTo.add(p.getUniqueId());
            } else if (!want && has) {
                shared.entities.forEach(d -> p.hideEntity(plugin, d));
                shownTo.remove(p.getUniqueId());
            }
        }
    }

    void forgetViewer(UUID id) {
        shownTo.remove(id);
    }

    private Instance build(World world, Player viewer) {
        Instance inst = new Instance();
        Location base = holo.location().toLocation();
        base.setWorld(world);
        double y = base.getY();
        for (Line line : holo.lines()) {
            double height = (line.type() == Line.Type.TEXT ? TEXT_HEIGHT : ITEM_HEIGHT) * holo.scale();
            Location at = base.clone();
            at.setY(y - (line.type() == Line.Type.TEXT ? 0 : height / 2.0));
            Display entity = line.type() == Line.Type.TEXT ? text(world, at, line, viewer, inst) : item(world, at, line, inst);
            if (entity == null) {
                // an unusable line keeps its slot so the others do not shift
                entity = text(world, at, Line.text(""), viewer, inst);
            }
            inst.entities.add(entity);
            y -= height;
        }
        return inst;
    }

    private Display text(World world, Location at, Line line, Player viewer, Instance inst) {
        String raw = TextPlaceholders.apply(nexus, viewer, line.content());
        Component c = TextFormatter.parse(raw);
        inst.lastRaw.add(raw);
        inst.lastText.add(c);
        return world.spawn(at, TextDisplay.class, td -> {
            prepare(td);
            td.text(c);
            td.setShadowed(holo.shadow());
            td.setDefaultBackground(holo.background() == -1);
            if (holo.background() != -1) {
                td.setBackgroundColor(Color.fromARGB(holo.background()));
            }
            td.setSeeThrough(false);
            td.setAlignment(TextDisplay.TextAlignment.CENTER);
        });
    }

    private Display item(World world, Location at, Line line, Instance inst) {
        ItemStack stack = parseItem(line.content());
        if (stack == null) {
            return null;
        }
        inst.lastRaw.add(line.content());
        inst.lastText.add(Component.empty());
        return world.spawn(at, ItemDisplay.class, id -> {
            prepare(id);
            id.setItemStack(stack);
            id.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.GROUND);
        });
    }

    private void prepare(Display d) {
        d.setPersistent(false);
        d.setBillboard(Display.Billboard.CENTER);
        d.setViewRange((float) (holo.viewDistance() / 64.0));
        d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(holo.scale(), holo.scale(), holo.scale()),
                new Quaternionf()));
        d.getPersistentDataContainer().set(tag, PersistentDataType.STRING, holo.name());
    }

    /** {@code head:<player>} or a material name; null when it names nothing usable. */
    static ItemStack parseItem(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        String c = content.trim();
        if (c.toLowerCase(Locale.ROOT).startsWith("head:")) {
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            if (head.getItemMeta() instanceof SkullMeta meta) {
                meta.setOwningPlayer(org.bukkit.Bukkit.getOfflinePlayer(c.substring(5).trim()));
                head.setItemMeta(meta);
            }
            return head;
        }
        Material m = Material.matchMaterial(c);
        return m == null || !m.isItem() || m.isAir() ? null : new ItemStack(m);
    }

    boolean owns(Entity entity) {
        return instances.values().stream().anyMatch(i -> i.entities.contains(entity));
    }
}
