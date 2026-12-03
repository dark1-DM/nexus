package dev.nexus.auction;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.item.ItemParser;
import dev.nexus.core.item.MaterialPatterns;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Category filters for the auction house, from config.yml {@code categories}. An item belongs to the first category
 * whose {@code match} list contains its material; "All" (no filter) is always available.
 */
public final class AuctionCategories {

    /** One category. {@code materials} empty means it matches nothing (shown but always empty). */
    public record Category(String id, String name, Material icon, Set<Material> materials) {
    }

    private final List<Category> categories;

    private AuctionCategories(List<Category> categories) {
        this.categories = List.copyOf(categories);
    }

    public static AuctionCategories from(ConfigFile c, Logger log) {
        List<Category> out = new ArrayList<>();
        ConfigurationSection section = c.getSection("categories");
        if (section != null) {
            for (String id : section.getKeys(false)) {
                ConfigurationSection s = section.getConfigurationSection(id);
                if (s == null || !s.getBoolean("enabled", true)) {
                    continue;
                }
                Material icon = ItemParser.parseMaterial(s.getString("icon", "CHEST"));
                Set<Material> materials = MaterialPatterns.expand(s.getStringList("match"), log,
                        "auction category '" + id + "'");
                out.add(new Category(id, s.getString("name", id), icon == null ? Material.CHEST : icon, materials));
            }
        }
        return new AuctionCategories(out);
    }

    public List<Category> all() {
        return categories;
    }

    public Optional<Category> get(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return categories.stream().filter(cat -> cat.id().equalsIgnoreCase(id)).findFirst();
    }

    /** The category of an item, or empty if none matches. */
    public Optional<Category> of(ItemStack item) {
        for (Category cat : categories) {
            if (cat.materials().contains(item.getType())) {
                return Optional.of(cat);
            }
        }
        return Optional.empty();
    }

    /** True if {@code item} is in {@code category} (null = all). */
    public boolean in(ItemStack item, Category category) {
        return category == null || of(item).map(c -> c.id().equals(category.id())).orElse(false);
    }

    /** The next category after {@code current} (null = all), wrapping back to all. */
    public Category next(Category current) {
        if (categories.isEmpty()) {
            return null;
        }
        if (current == null) {
            return categories.getFirst();
        }
        int i = categories.indexOf(current);
        return i < 0 || i + 1 >= categories.size() ? null : categories.get(i + 1);
    }
}
