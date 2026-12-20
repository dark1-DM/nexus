package dev.nexus.fishing;

/** A NexusWorld region where fishing is better: extra luck and a boost to every fish of RARE or above. */
public record Hotspot(String region, double luck, double rareBoost) {
}
