package dev.nexus.shop;

import org.bukkit.Material;

import java.util.List;

/** A shop category from shop.yml. {@code slot} is -1 when the category takes the next free content slot. */
public record ShopCategory(String id, String name, List<String> description, Material icon, int slot,
                           String permission, List<ShopItem> items) {
}
