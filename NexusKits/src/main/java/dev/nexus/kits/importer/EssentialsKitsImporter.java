package dev.nexus.kits.importer;

import dev.nexus.core.importer.EssentialsData;
import dev.nexus.core.message.Placeholders;
import dev.nexus.kits.KitCatalog;
import dev.nexus.kits.NexusKits;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.io.File;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Copies kits from EssentialsX ({@code plugins/Essentials/kits.yml}, or the {@code kits:} section of Essentials'
 * config.yml on old versions) into NexusKits' kits.yml.
 * <ul>
 *     <li>{@code delay} becomes the cooldown; {@code -1} (once) becomes a one-time kit.</li>
 *     <li>Each kit keeps the permission {@code essentials.kits.<name>}, so players keep their access.</li>
 *     <li>Items: serialized {@code @base64} items, and item strings {@code <material> [amount] [meta...]} with
 *     {@code name:}, {@code lore:} (lines split by {@code |}), {@code unbreakable:true} and enchantments
 *     ({@code sharpness:3}, also common Essentials short names). Numeric ids and Essentials item aliases that
 *     aren't Minecraft names can't be read and are reported.</li>
 *     <li>{@code /command} lines become console commands, {@code $100} becomes money.</li>
 * </ul>
 * Kits whose id already exists in NexusKits are skipped unless {@code overwrite} is given.
 */
@SuppressWarnings({"deprecation", "removal"}) // upstream API (Bukkit/Vault/JDA) that has no replacement on all supported versions
public final class EssentialsKitsImporter {

    private static final Map<String, String> ENCHANT_ALIASES = Map.ofEntries(
            Map.entry("sharp", "sharpness"), Map.entry("damageall", "sharpness"), Map.entry("damage_all", "sharpness"),
            Map.entry("eff", "efficiency"), Map.entry("digspeed", "efficiency"), Map.entry("dig_speed", "efficiency"),
            Map.entry("prot", "protection"), Map.entry("protect", "protection"),
            Map.entry("unb", "unbreaking"), Map.entry("dura", "unbreaking"), Map.entry("durability", "unbreaking"),
            Map.entry("silktouch", "silk_touch"), Map.entry("loot", "looting"), Map.entry("lootbonusmobs", "looting"),
            Map.entry("fortune", "fortune"), Map.entry("lootbonusblocks", "fortune"),
            Map.entry("fire", "fire_aspect"), Map.entry("fireaspect", "fire_aspect"),
            Map.entry("feather", "feather_falling"), Map.entry("featherfalling", "feather_falling"),
            Map.entry("aqua", "aqua_affinity"), Map.entry("depth", "depth_strider"), Map.entry("frost", "frost_walker"),
            Map.entry("arrowdamage", "power"), Map.entry("arrowinfinite", "infinity"), Map.entry("arrowfire", "flame"),
            Map.entry("arrowknockback", "punch"), Map.entry("luck", "luck_of_the_sea"));

    /**
     * Counts of one import. {@code problems} lists unreadable lines as "kit: line"; {@code ignored} lists item
     * details that were dropped (e.g. "firework: power") while the item itself was imported.
     */
    public record Result(int imported, int existing, int items, List<String> problems, List<String> ignored) {
    }

    private final NexusKits plugin;

    public EssentialsKitsImporter(NexusKits plugin) {
        this.plugin = plugin;
    }

    public void start(CommandSender sender, boolean overwrite) {
        File folder = EssentialsData.folder(plugin);
        if (!new File(folder, "kits.yml").isFile() && !new File(folder, "config.yml").isFile()) {
            plugin.messages().send(sender, "import.no-data", Placeholders.of("path", new File(folder, "kits.yml").getPath()));
            return;
        }
        plugin.messages().send(sender, "import.started");
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            YamlConfiguration kits = EssentialsData.file(folder, "kits.yml");
            ConfigurationSection section = kits.getConfigurationSection("kits");
            if (section == null) {
                section = EssentialsData.file(folder, "config.yml").getConfigurationSection("kits");
            }
            ConfigurationSection found = section;
            Map<String, String> aliases = aliases(folder);
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (found == null || found.getKeys(false).isEmpty()) {
                    plugin.messages().send(sender, "import.no-data", Placeholders.of("path", new File(folder, "kits.yml").getPath()));
                    return;
                }
                Result r = apply(found, overwrite, aliases);
                plugin.messages().send(sender, "import.done", Placeholders.create().add("imported", r.imported())
                        .add("existing", r.existing()).add("items", r.items()).add("problems", r.problems().size()));
                if (!r.ignored().isEmpty()) {
                    plugin.messages().send(sender, "import.ignored", Placeholders.of("details", String.join(", ", r.ignored())));
                }
                for (String problem : r.problems().subList(0, Math.min(10, r.problems().size()))) {
                    plugin.messages().send(sender, "import.problem", Placeholders.of("line", problem));
                }
                r.problems().forEach(p -> plugin.getLogger().warning("Essentials kit import: could not read " + p));
                plugin.nexus().audit().record(sender, plugin, "kits.import", "EssentialsX",
                        r.imported() + " imported, " + r.existing() + " existing, " + r.problems().size() + " unreadable lines"
                                + (overwrite ? " (overwrite)" : ""));
            });
        });
    }

    /**
     * Essentials item aliases (items.json, plus custom_items.yml {@code aliases}) to Minecraft material names,
     * so kits written as "dpickaxe" or "stonesword" import. Off the main thread.
     */
    public static Map<String, String> aliases(File essentials) {
        Map<String, String> out = new java.util.HashMap<>();
        File json = new File(essentials, "items.json");
        if (json.isFile()) {
            try {
                StringBuilder sb = new StringBuilder();
                for (String line : java.nio.file.Files.readAllLines(json.toPath())) {
                    if (!line.stripLeading().startsWith("#")) {
                        sb.append(line).append('\n');
                    }
                }
                com.google.gson.JsonObject root = com.google.gson.JsonParser.parseString(sb.toString()).getAsJsonObject();
                Map<String, String> materials = new java.util.HashMap<>();
                for (var e : root.entrySet()) {
                    if (e.getValue().isJsonObject() && e.getValue().getAsJsonObject().has("material")) {
                        materials.put(e.getKey(), e.getValue().getAsJsonObject().get("material").getAsString());
                    }
                }
                for (var e : root.entrySet()) {
                    String key = e.getKey().toLowerCase(Locale.ROOT);
                    if (e.getValue().isJsonPrimitive()) {
                        String target = materials.get(e.getValue().getAsString());
                        if (target != null) {
                            out.put(key, target);
                        }
                    } else if (materials.containsKey(e.getKey())) {
                        out.put(key, materials.get(e.getKey()));
                    }
                }
            } catch (java.io.IOException | RuntimeException e) {
                // unreadable alias file: only Minecraft names will work
            }
        }
        ConfigurationSection custom = EssentialsData.file(essentials, "custom_items.yml").getConfigurationSection("aliases");
        if (custom != null) {
            for (String key : custom.getKeys(false)) {
                String target = custom.getString(key, "");
                out.put(key.toLowerCase(Locale.ROOT), out.getOrDefault(target.toLowerCase(Locale.ROOT), target));
            }
        }
        return out;
    }

    /** Converts and saves the kits (main thread), with Minecraft names only. */
    public Result apply(ConfigurationSection kits, boolean overwrite) {
        return apply(kits, overwrite, Map.of());
    }

    /** Converts and saves the kits (main thread). */
    public Result apply(ConfigurationSection kits, boolean overwrite, Map<String, String> aliases) {
        java.util.Set<String> ignored = new java.util.LinkedHashSet<>();
        int imported = 0;
        int existing = 0;
        int itemCount = 0;
        List<String> problems = new ArrayList<>();
        for (String key : kits.getKeys(false)) {
            ConfigurationSection kit = kits.getConfigurationSection(key);
            String id = key.toLowerCase(Locale.ROOT);
            if (kit == null || !KitCatalog.ID.matcher(id).matches()) {
                problems.add(key + ": kit id can't be used (a-z, 0-9, _ and -)");
                continue;
            }
            if (plugin.catalog().get(id) != null && !overwrite) {
                existing++;
                continue;
            }
            List<ItemStack> items = new ArrayList<>();
            List<String> commands = new ArrayList<>();
            double money = 0;
            for (String line : kit.getStringList("items")) {
                String l = line.strip();
                if (l.isEmpty()) {
                    continue;
                }
                if (l.startsWith("/")) {
                    commands.add(l.substring(1).replace("{USERNAME}", "{player}").replace("{PLAYER}", "{player}"));
                } else if (l.startsWith("$")) {
                    try {
                        money += Double.parseDouble(l.substring(1).replace(",", ""));
                    } catch (NumberFormatException e) {
                        problems.add(id + ": " + l);
                    }
                } else {
                    List<String> dropped = new ArrayList<>();
                    ItemStack item = parseItem(l, aliases, dropped);
                    dropped.forEach(d -> ignored.add(id + ": " + d));
                    if (item == null) {
                        problems.add(id + ": " + l);
                    } else {
                        items.add(item);
                    }
                }
            }
            long delay = kit.getLong("delay", 0);
            Material icon = items.isEmpty() ? Material.CHEST : items.getFirst().getType();
            plugin.catalog().importKit(id, icon, delay < 0 ? 0 : delay, delay < 0, "essentials.kits." + id,
                    items, money, commands);
            itemCount += items.size();
            imported++;
        }
        return new Result(imported, existing, itemCount, problems, List.copyOf(ignored));
    }

    /** One Essentials item line with Minecraft names only, or null when it can't be read. */
    public static ItemStack parseItem(String line) {
        return parseItem(line, Map.of(), new ArrayList<>());
    }

    /**
     * One Essentials item line, or null when it can't be read. Item details this importer doesn't support
     * (firework effects, book pages, player heads...) are added to {@code dropped}.
     */
    public static ItemStack parseItem(String line, Map<String, String> aliases, List<String> dropped) {
        if (line.startsWith("@")) {
            try {
                return ItemStack.deserializeBytes(Base64.getDecoder().decode(line.substring(1)));
            } catch (RuntimeException e) {
                return null;
            }
        }
        String[] parts = line.strip().split("\\s+");
        int first = 0;
        if (parts[0].toLowerCase(Locale.ROOT).startsWith("slot:")) {
            first = 1; // "slot:0 iron_sword 1" written by /createkit in EssentialsX 2.21+
            if (parts.length < 2) {
                return null;
            }
        }
        String materialName = parts[first];
        int damage = 0;
        int colon = materialName.indexOf(':');
        if (colon > 0 && !materialName.startsWith("minecraft:")) {
            String data = materialName.substring(colon + 1);
            if (data.matches("\\d+")) {
                damage = Integer.parseInt(data); // old "daxe:780" durability values
            }
            materialName = materialName.substring(0, colon);
        }
        Material material = Material.matchMaterial(materialName);
        if (material == null) {
            String alias = aliases.get(materialName.toLowerCase(Locale.ROOT));
            material = alias == null ? null : Material.matchMaterial(alias);
        }
        if (material == null || !material.isItem() || material.isAir()) {
            return null;
        }
        int amount = 1;
        int start = first + 1;
        if (parts.length > start && parts[start].matches("\\d+")) {
            amount = Math.max(1, Math.min(Integer.parseInt(parts[start]), material.getMaxStackSize()));
            start++;
        }
        ItemStack item = ItemStack.of(material, amount);
        ItemMeta meta = item.getItemMeta();
        if (damage > 0 && meta instanceof org.bukkit.inventory.meta.Damageable d && material.getMaxDurability() > 0) {
            d.setDamage(Math.min(damage, material.getMaxDurability() - 1));
        }
        for (int i = start; i < parts.length; i++) {
            String token = parts[i];
            int sep = token.indexOf(':');
            if (sep <= 0 || meta == null) {
                continue;
            }
            String key = token.substring(0, sep).toLowerCase(Locale.ROOT);
            String value = token.substring(sep + 1);
            switch (key) {
                case "name" -> meta.displayName(legacy(value.replace('_', ' ')));
                case "lore" -> {
                    List<Component> lore = new ArrayList<>();
                    for (String l : value.split("\\|")) {
                        lore.add(legacy(l.replace('_', ' ')));
                    }
                    meta.lore(lore);
                }
                case "unbreakable" -> meta.setUnbreakable(Boolean.parseBoolean(value));
                case "color" -> {
                    if (meta instanceof org.bukkit.inventory.meta.LeatherArmorMeta leather && value.matches("\\d+,\\d+,\\d+")) {
                        String[] rgb = value.split(",");
                        leather.setColor(org.bukkit.Color.fromRGB(Math.min(255, Integer.parseInt(rgb[0])),
                                Math.min(255, Integer.parseInt(rgb[1])), Math.min(255, Integer.parseInt(rgb[2]))));
                    } else {
                        dropped.add(key);
                    }
                }
                default -> {
                    Enchantment ench = enchantment(key);
                    if (ench != null && value.matches("\\d+")) {
                        meta.addEnchant(ench, Integer.parseInt(value), true);
                    } else if (!dropped.contains(key)) {
                        dropped.add(key);
                    }
                }
            }
        }
        if (meta != null) {
            item.setItemMeta(meta);
        }
        return item;
    }

    private static Component legacy(String text) {
        return LegacyComponentSerializer.legacyAmpersand().deserialize(text)
                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    private static Enchantment enchantment(String name) {
        String key = ENCHANT_ALIASES.getOrDefault(name.replace("-", "").toLowerCase(Locale.ROOT), name.toLowerCase(Locale.ROOT));
        try {
            return Registry.ENCHANTMENT.get(NamespacedKey.minecraft(key));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
