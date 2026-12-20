package dev.nexus.farming;

/** A harvest quality tier: reached from {@code min} quality points, multiplies the yield. */
public record Tier(String id, String name, int min, double yield) {
}
