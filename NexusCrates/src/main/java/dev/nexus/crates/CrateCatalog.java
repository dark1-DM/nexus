package dev.nexus.crates;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.item.ItemParser;
import dev.nexus.core.reward.RewardBundle;
import dev.nexus.core.reward.RewardItems;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** Crates from crates.yml, plus the edits made with admin commands (blocks, rewards, new crates). */
public final class CrateCatalog {

    public static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,32}");

    private final ConfigFile file;
    private final Logger log;
    /** Immutable snapshot, replaced on every load: PlaceholderAPI reads it off the main thread (Stage 5). */
    private volatile Map<String, Crate> crates = Map.of();

    public CrateCatalog(ConfigFile file, Logger log) {
        this.file = file;
        this.log = log;
        load();
    }

    public void load() {
        ConfigurationSection root = file.getSection("crates");
        if (root == null) {
            crates = Map.of();
            return;
        }
        List<Crate> list = new ArrayList<>();
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null) {
                continue;
            }
            String key = id.toLowerCase(Locale.ROOT);
            if (!ID.matcher(key).matches()) {
                log.warning("Crate id '" + id + "' is invalid (use a-z, 0-9, _ and -); skipped.");
                continue;
            }
            list.add(parse(key, s));
        }
        list.sort(Comparator.comparingInt(Crate::order).thenComparing(Crate::id));
        Map<String, Crate> next = new LinkedHashMap<>();
        list.forEach(c -> next.put(c.id(), c));
        crates = java.util.Collections.unmodifiableMap(next);
    }

    private Crate parse(String id, ConfigurationSection s) {
        List<CrateReward> rewards = new ArrayList<>();
        ConfigurationSection rs = s.getConfigurationSection("rewards");
        if (rs != null) {
            for (String rid : rs.getKeys(false)) {
                ConfigurationSection r = rs.getConfigurationSection(rid);
                if (r == null) {
                    continue;
                }
                double weight = r.getDouble("weight", 1);
                if (weight <= 0) {
                    log.warning("Reward " + id + "." + rid + " has weight " + weight + "; it can never be won.");
                }
                RewardBundle bundle = RewardBundle.parse(r, log);
                String name = r.getString("name", rid);
                ItemStack icon;
                ConfigurationSection iconSection = r.getConfigurationSection("icon");
                ItemStack saved = iconSection != null && iconSection.contains("serialized")
                        ? RewardItems.parse(iconSection, log, "crates." + id + ".rewards." + rid + ".icon") : null;
                if (saved != null) {
                    icon = saved;
                } else if (iconSection != null && !iconSection.contains("serialized")) {
                    icon = ItemParser.parse(iconSection, null);
                } else if (!bundle.items().isEmpty()) {
                    icon = bundle.items().getFirst().clone();
                } else {
                    icon = ItemBuilder.of(Material.PAPER).name(name).build();
                }
                rewards.add(new CrateReward(rid, name, Math.max(0, weight), r.getString("rarity", "common"), icon,
                        r.getBoolean("broadcast", false), bundle));
            }
        }
        ConfigurationSection key = s.getConfigurationSection("key");
        if (key == null) {
            key = new MemoryConfiguration();
            key.set("material", "TRIPWIRE_HOOK");
            key.set("name", "<white>" + id + " key");
        }
        List<Location> blocks = new ArrayList<>();
        for (String raw : s.getStringList("blocks")) {
            Location loc = parseLocation(raw);
            if (loc != null) {
                blocks.add(loc);
            } else {
                log.warning("Crate " + id + ": block '" + raw + "' is not 'world,x,y,z' or its world isn't loaded.");
            }
        }
        Material iconMat = ItemParser.parseMaterial(s.getString("icon", "CHEST"));
        ItemStack icon = ItemBuilder.of(iconMat == null ? Material.CHEST : iconMat).name(s.getString("name", id)).build();
        return new Crate(id, s.getString("name", id), icon, s.getString("permission", ""),
                KeyMode.parse(s.getString("key-mode", "any")), Animation.parse(s.getString("animation", "roll")),
                s.getBoolean("preview", true), key, s.getStringList("hologram"), List.copyOf(blocks),
                List.copyOf(rewards), s.getInt("order", 100), parsePity(id, s), parseMilestones(id, s),
                Math.max(0, s.getInt("limits.per-day", 0)), s.getBoolean("limits.once", false),
                Math.max(0, s.getInt("limits.cooldown-minutes", 0)));
    }

    private Crate.Pity parsePity(String id, ConfigurationSection s) {
        ConfigurationSection p = s.getConfigurationSection("pity");
        if (p == null) {
            return new Crate.Pity(0, java.util.Set.of());
        }
        java.util.Set<String> rarities = new java.util.HashSet<>();
        for (String r : p.getStringList("rarities")) {
            rarities.add(r.toLowerCase(java.util.Locale.ROOT));
        }
        if (p.isString("rarity")) {
            rarities.add(p.getString("rarity").toLowerCase(java.util.Locale.ROOT));
        }
        return new Crate.Pity(Math.max(0, p.getInt("after", 0)), java.util.Set.copyOf(rarities));
    }

    private List<Crate.Milestone> parseMilestones(String id, ConfigurationSection s) {
        ConfigurationSection root = s.getConfigurationSection("milestones");
        List<Crate.Milestone> out = new ArrayList<>();
        if (root == null) {
            return out;
        }
        for (String key : root.getKeys(false)) {
            ConfigurationSection m = root.getConfigurationSection(key);
            if (m == null || m.getInt("opens", 0) <= 0) {
                log.warning("Crate " + id + ": milestone " + key + " needs opens: <number>.");
                continue;
            }
            out.add(new Crate.Milestone(key, m.getString("name", key), m.getInt("opens"), m.getBoolean("repeat", false),
                    RewardBundle.parse(m, log)));
        }
        return List.copyOf(out);
    }

    static Location parseLocation(String raw) {
        String[] p = raw.split(",");
        if (p.length != 4) {
            return null;
        }
        World world = Bukkit.getWorld(p[0].trim());
        if (world == null) {
            return null;
        }
        try {
            return new Location(world, Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim()), Integer.parseInt(p[3].trim()));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static String formatLocation(Location loc) {
        return loc.getWorld().getName() + "," + loc.getBlockX() + "," + loc.getBlockY() + "," + loc.getBlockZ();
    }

    public Collection<Crate> all() {
        return crates.values();
    }

    public Crate get(String id) {
        return id == null ? null : crates.get(id.toLowerCase(Locale.ROOT));
    }

    public Crate at(Location loc) {
        for (Crate c : crates.values()) {
            if (c.isAt(loc)) {
                return c;
            }
        }
        return null;
    }

    // ------------------------------------------------------------ editing

    /** Creates a crate with default settings. Returns false if the id is taken or invalid. */
    public boolean create(String id) {
        String key = id.toLowerCase(Locale.ROOT);
        if (!ID.matcher(key).matches() || crates.containsKey(key)) {
            return false;
        }
        String base = "crates." + key;
        file.set(base + ".name", "<#4F8CFF><bold>" + key.substring(0, 1).toUpperCase(Locale.ROOT) + key.substring(1) + " Crate");
        file.set(base + ".icon", "CHEST");
        file.set(base + ".key-mode", "any");
        file.set(base + ".animation", "roll");
        file.set(base + ".permission", "");
        file.set(base + ".preview", true);
        file.set(base + ".key.material", "TRIPWIRE_HOOK");
        file.set(base + ".key.name", "<#4F8CFF>" + key + " key");
        file.set(base + ".key.lore", List.of("<gray>Right-click a " + key + " crate to open it."));
        file.set(base + ".key.glow", true);
        file.set(base + ".hologram", List.of("<#4F8CFF><bold>" + key + " crate", "<gray>Right-click with a key"));
        file.set(base + ".blocks", List.of());
        save();
        return true;
    }

    public boolean addBlock(String crateId, Location loc) {
        Crate c = get(crateId);
        if (c == null || at(loc) != null) {
            return false;
        }
        List<String> list = new ArrayList<>(file.getStringList("crates." + c.id() + ".blocks"));
        list.add(formatLocation(loc));
        file.set("crates." + c.id() + ".blocks", list);
        save();
        return true;
    }

    /** Removes a crate block; returns the crate it belonged to, or null. */
    public Crate removeBlock(Location loc) {
        Crate c = at(loc);
        if (c == null) {
            return null;
        }
        List<String> list = new ArrayList<>(file.getStringList("crates." + c.id() + ".blocks"));
        list.removeIf(raw -> {
            Location l = parseLocation(raw);
            return l != null && l.getWorld().equals(loc.getWorld()) && l.getBlockX() == loc.getBlockX()
                    && l.getBlockY() == loc.getBlockY() && l.getBlockZ() == loc.getBlockZ();
        });
        file.set("crates." + c.id() + ".blocks", list);
        save();
        return c;
    }

    /** Adds (or replaces) an item reward made from {@code item}. */
    public boolean addItemReward(String crateId, String rewardId, ItemStack item, double weight) {
        Crate c = get(crateId);
        String rid = rewardId.toLowerCase(Locale.ROOT);
        if (c == null || !ID.matcher(rid).matches()) {
            return false;
        }
        String base = "crates." + c.id() + ".rewards." + rid;
        file.set(base, null);
        file.set(base + ".name", "<white>" + item.getAmount() + "x " + pretty(item.getType()));
        file.set(base + ".weight", weight);
        file.set(base + ".rarity", "common");
        file.set(base + ".broadcast", false);
        RewardItems.writeList(file.raw(), base + ".items", List.of(item.clone()));
        save();
        return true;
    }

    public boolean removeReward(String crateId, String rewardId) {
        Crate c = get(crateId);
        if (c == null || c.reward(rewardId) == null) {
            return false;
        }
        file.set("crates." + c.id() + ".rewards." + c.reward(rewardId).id(), null);
        save();
        return true;
    }

    public boolean setWeight(String crateId, String rewardId, double weight) {
        Crate c = get(crateId);
        if (c == null || c.reward(rewardId) == null || weight < 0) {
            return false;
        }
        file.set("crates." + c.id() + ".rewards." + c.reward(rewardId).id() + ".weight", weight);
        save();
        return true;
    }

    /** Sets a crate setting (path below {@code crates.<id>}); null removes it. */
    public boolean setCrateValue(String crateId, String path, Object value) {
        Crate c = get(crateId);
        if (c == null) {
            return false;
        }
        file.set("crates." + c.id() + "." + path, value);
        save();
        return true;
    }

    /** Sets a prize setting (path below {@code crates.<id>.rewards.<reward>}); null removes it. */
    public boolean setRewardValue(String crateId, String rewardId, String path, Object value) {
        Crate c = get(crateId);
        if (c == null || c.reward(rewardId) == null) {
            return false;
        }
        file.set("crates." + c.id() + ".rewards." + c.reward(rewardId).id() + "." + path, value);
        save();
        return true;
    }

    /** Uses an exact copy of {@code item} as the prize's icon in the preview and animation. */
    public boolean setRewardIcon(String crateId, String rewardId, ItemStack item) {
        Crate c = get(crateId);
        if (c == null || c.reward(rewardId) == null || item == null || item.getType().isAir()) {
            return false;
        }
        String base = "crates." + c.id() + ".rewards." + c.reward(rewardId).id() + ".icon";
        file.set(base, null);
        file.set(base + ".serialized", dev.nexus.core.util.ItemSerializer.toBase64(item.asOne()));
        save();
        return true;
    }

    /** Deletes a crate with its prizes and blocks. Players' virtual keys stay in the database. */
    public boolean deleteCrate(String crateId) {
        Crate c = get(crateId);
        if (c == null) {
            return false;
        }
        file.set("crates." + c.id(), null);
        save();
        return true;
    }

    /** A free prize id based on the item's material, such as {@code diamond}, {@code diamond-2}. */
    public String nextRewardId(String crateId, ItemStack item) {
        Crate c = get(crateId);
        String base = item.getType().name().toLowerCase(Locale.ROOT).replace('_', '-');
        if (base.length() > 28) {
            base = base.substring(0, 28);
        }
        String id = base;
        for (int i = 2; c != null && c.reward(id) != null; i++) {
            id = base + "-" + i;
        }
        return id;
    }

    private void save() {
        file.save();
        load();
    }

    static String pretty(Material m) {
        String s = m.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
