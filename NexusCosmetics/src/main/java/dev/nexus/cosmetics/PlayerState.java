package dev.nexus.cosmetics;

import org.bukkit.Location;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** What an online player unlocked (stored unlocks only), wears and chose, plus movement for trails. Main thread only. */
final class PlayerState {

    final Set<String> unlocked = java.util.concurrent.ConcurrentHashMap.newKeySet();
    final Map<CosmeticType, String> equipped = new java.util.concurrent.ConcurrentHashMap<>(); // read by PlaceholderAPI threads
    boolean hideOthers;
    /** Worlds (lower case) where this player turned their own cosmetics off. */
    final Set<String> offWorlds = java.util.concurrent.ConcurrentHashMap.newKeySet();
    Location lastLocation;
    long lastMoveMillis = System.currentTimeMillis();
    long lastVictoryMillis;
}
