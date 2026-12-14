package dev.nexus.magic;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** What the server remembers about one player's magic while they are online. Touched on the main thread; mana is also guarded by its own lock. */
public final class PlayerMagic {

    public final Map<String, Long> casts = new HashMap<>();
    public final String[] loadout = new String[6];
    public final Map<String, Double> maxModifiers = new HashMap<>();
    /** Spells being learned right now (the item is already taken, the database answer is still out). */
    public final Set<String> learning = new HashSet<>();
    public int selected;
    public boolean loaded;

    private double mana;
    private long lastRegen = System.currentTimeMillis();

    public synchronized double mana(double max, double regenPerSecond, long now) {
        regen(max, regenPerSecond, now);
        return mana;
    }

    private void regen(double max, double regenPerSecond, long now) {
        if (now > lastRegen) {
            mana = Math.min(max, mana + regenPerSecond * (now - lastRegen) / 1000.0);
        }
        lastRegen = Math.max(lastRegen, now);
        mana = Math.min(mana, max);
    }

    /** Takes the mana only if all of it is there; never goes below zero, from any thread. */
    public synchronized boolean spend(double amount, double max, double regenPerSecond, long now) {
        regen(max, regenPerSecond, now);
        if (mana + 1e-9 < amount) {
            return false;
        }
        mana = Math.max(0, mana - amount);
        return true;
    }

    public synchronized void give(double amount, double max, double regenPerSecond, long now) {
        regen(max, regenPerSecond, now);
        mana = Math.min(max, mana + Math.max(0, amount));
    }

    public synchronized void set(double value, double max, long now) {
        mana = Math.max(0, Math.min(max, value));
        lastRegen = now;
    }

    public boolean knows(String spell) {
        return casts.containsKey(spell);
    }
}
