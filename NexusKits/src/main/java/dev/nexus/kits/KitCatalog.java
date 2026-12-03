package dev.nexus.kits;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.item.ItemParser;
import dev.nexus.core.reward.RewardBundle;
import dev.nexus.core.reward.RewardItems;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** The kits defined in kits.yml, plus saving kits made in-game. */
public final class KitCatalog {

    public static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,32}");
    /** Format of available-from / available-until in kits.yml. */
    public static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private ZoneId zone = ZoneId.systemDefault();

    private final ConfigFile file;
    private final Logger log;
    private final Map<String, Kit> kits = new LinkedHashMap<>();

    public KitCatalog(ConfigFile file, Logger log, ZoneId zone) {
        this.file = file;
        this.log = log;
        this.zone = zone;
        load();
    }

    public void load() {
        kits.clear();
        ConfigurationSection root = file.getSection("kits");
        if (root == null) {
            log.warning("kits.yml has no 'kits' section.");
            return;
        }
        List<Kit> list = new ArrayList<>();
        int index = 0;
        for (String key : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(key);
            String id = key.toLowerCase(Locale.ROOT);
            if (s == null || !ID.matcher(id).matches()) {
                log.warning("Skipping kit '" + key + "': ids use a-z, 0-9, _ and - (max 32).");
                continue;
            }
            RewardBundle rewards = RewardBundle.parse(s.getConfigurationSection("rewards"), log);
            if (rewards.isEmpty()) {
                log.warning("Kit '" + id + "' gives nothing; check its rewards section.");
            }
            Material icon = ItemParser.parseMaterial(s.getString("icon", "CHEST"));
            list.add(new Kit(id,
                    s.getString("name", id),
                    icon == null ? Material.CHEST : icon,
                    s.getStringList("description"),
                    s.getString("permission", "nexuskits.kit." + id),
                    Math.max(0, s.getLong("cooldown-seconds", 0)),
                    s.getBoolean("one-time", false),
                    Math.max(0, s.getDouble("cost", 0)),
                    s.getBoolean("first-join", false),
                    s.getInt("order", index++),
                    rewards,
                    time(s.getString("available-from", ""), false, id),
                    time(s.getString("available-until", ""), true, id)));
        }
        list.sort(Comparator.comparingInt(Kit::order));
        list.forEach(k -> kits.put(k.id(), k));
    }

    /** Time zone used for available-from / available-until (kits.time-zone in config.yml). */
    public void zone(ZoneId zone) {
        this.zone = zone;
    }

    public ZoneId zone() {
        return zone;
    }

    private long time(String text, boolean endOfDay, String kit) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        long parsed = parseTime(text, endOfDay);
        if (parsed < 0) {
            log.warning("Kit '" + kit + "': '" + text + "' isn't a date. Use yyyy-MM-dd or yyyy-MM-dd HH:mm.");
            return 0;
        }
        return parsed;
    }

    /**
     * Parses "yyyy-MM-dd HH:mm" or "yyyy-MM-dd" in the configured zone. A plain date means the start of that day,
     * or for an end date ({@code endOfDay}) the start of the next day, so "until 2026-12-26" includes the 26th.
     * Returns -1 when the text isn't a date.
     */
    public long parseTime(String text, boolean endOfDay) {
        String t = text.strip();
        try {
            return LocalDateTime.parse(t, DATE_TIME).atZone(zone).toInstant().toEpochMilli();
        } catch (DateTimeParseException ignored) {
            // try a plain date
        }
        try {
            LocalDate date = LocalDate.parse(t);
            return (endOfDay ? date.plusDays(1) : date).atStartOfDay(zone).toInstant().toEpochMilli();
        } catch (DateTimeParseException e) {
            return -1;
        }
    }

    public String formatTime(long millis) {
        return DATE_TIME.format(java.time.Instant.ofEpochMilli(millis).atZone(zone));
    }

    public List<Kit> all() {
        return List.copyOf(kits.values());
    }

    public Kit get(String id) {
        return id == null ? null : kits.get(id.toLowerCase(Locale.ROOT));
    }

    /** Creates or replaces the items of a kit with the given stacks and saves kits.yml. */
    public void saveItems(String id, List<ItemStack> items, Material iconIfNew) {
        String path = "kits." + id.toLowerCase(Locale.ROOT);
        if (file.getSection(path) == null) {
            file.set(path + ".name", "<#4F8CFF><bold>" + id);
            file.set(path + ".icon", iconIfNew.name());
            file.set(path + ".description", List.of("<gray>Created in game."));
            file.set(path + ".cooldown-seconds", 86400);
        }
        ConfigurationSection rewards = file.getSection(path + ".rewards");
        if (rewards == null) {
            file.set(path + ".rewards.items", List.of());
            rewards = file.getSection(path + ".rewards");
        }
        RewardItems.writeList(rewards, "items", items);
        file.save();
        load();
    }

    public void setCooldown(String id, long seconds) {
        set(id, "cooldown-seconds", seconds);
    }

    /** Sets one value of a kit (null removes it), saves kits.yml and reloads the kits. */
    public void set(String id, String key, Object value) {
        file.set("kits." + id.toLowerCase(Locale.ROOT) + "." + key, value);
        file.save();
        load();
    }

    /** Creates an empty kit (no rewards yet) that can be filled in the editor. False when the id is taken. */
    public boolean create(String id, Material icon) {
        String key = id.toLowerCase(Locale.ROOT);
        if (get(key) != null) {
            return false;
        }
        String path = "kits." + key;
        file.set(path + ".name", "<#4F8CFF><bold>" + key);
        file.set(path + ".icon", icon.name());
        file.set(path + ".description", List.of("<gray>Created in game."));
        file.set(path + ".cooldown-seconds", 86400);
        file.set(path + ".order", kits.values().stream().mapToInt(Kit::order).max().orElse(0) + 1);
        file.set(path + ".rewards.items", List.of());
        file.save();
        load();
        return true;
    }

    /** Writes a kit from an import, replacing any kit with the same id, and saves kits.yml. */
    public void importKit(String id, Material icon, long cooldownSeconds, boolean oneTime, String permission,
                          List<ItemStack> items, double money, List<String> commands) {
        String path = "kits." + id.toLowerCase(Locale.ROOT);
        file.set(path, null);
        file.set(path + ".name", "<#4F8CFF><bold>" + id);
        file.set(path + ".icon", icon.name());
        file.set(path + ".description", List.of("<gray>Imported from EssentialsX."));
        file.set(path + ".permission", permission);
        file.set(path + ".cooldown-seconds", cooldownSeconds);
        file.set(path + ".one-time", oneTime);
        file.set(path + ".order", kits.values().stream().mapToInt(Kit::order).max().orElse(0) + 1);
        file.set(path + ".rewards.items", List.of());
        ConfigurationSection rewards = file.getSection(path + ".rewards");
        RewardItems.writeList(rewards, "items", items);
        if (money > 0) {
            file.set(path + ".rewards.money", money);
        }
        if (!commands.isEmpty()) {
            file.set(path + ".rewards.commands", commands);
        }
        file.save();
        load();
    }

    public boolean delete(String id) {
        if (get(id) == null) {
            return false;
        }
        file.set("kits." + id.toLowerCase(Locale.ROOT), null);
        file.save();
        load();
        return true;
    }
}
