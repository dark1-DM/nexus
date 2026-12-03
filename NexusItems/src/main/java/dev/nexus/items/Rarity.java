package dev.nexus.items;

/** A rarity from config.yml: its display name, the colour put before item names and the line added to the lore. */
public record Rarity(String id, String name, String color, String loreLine, int order) {
}
