package dev.nexus.store;

import org.bukkit.Material;

import java.util.List;
import java.util.Optional;

/** A group of products. {@code slot} is its place in the main menu, or -1 for the next free one. */
public record StoreCategory(String id, String name, Material icon, int slot, String permission, List<String> description,
                            List<Product> products) {

    public StoreCategory {
        description = List.copyOf(description);
        products = List.copyOf(products);
    }

    public Optional<Product> product(String productId) {
        if (productId == null) {
            return Optional.empty();
        }
        return products.stream().filter(p -> p.id().equalsIgnoreCase(productId)).findFirst();
    }
}
