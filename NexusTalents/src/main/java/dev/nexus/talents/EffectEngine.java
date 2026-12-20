package dev.nexus.talents;

import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The effect types that come with the plugin: attribute modifiers, potion effects and commands. Effects are only touched when something
 * changes (a point is spent, a player joins or respawns, the config reloads), never on a timer, except that lost potion effects are put back.
 */
final class EffectEngine {

    private final Plugin plugin;
    private final Map<UUID, Map<PotionEffectType, Integer>> potions = new ConcurrentHashMap<>();

    EffectEngine(Plugin plugin) {
        this.plugin = plugin;
    }

    static boolean builtin(String type) {
        return type.equals("attribute") || type.equals("potion") || type.equals("command");
    }

    private NamespacedKey key(Tree tree, Tree.Node node, int index) {
        return new NamespacedKey(plugin, ("t-" + tree.id() + "-" + node.id() + "-" + index).toLowerCase(Locale.ROOT));
    }

    void apply(Player p, Tree tree, Tree.Node node, Tree.Effect effect, int index, int rank, boolean fresh) {
        switch (effect.type()) {
            case "attribute" -> attribute(p, tree, node, effect, index, rank);
            case "potion" -> potion(p, effect, rank);
            case "command" -> {
                if (fresh) {
                    run(p, effect.strings("commands"), rank);
                }
            }
            default -> {
            }
        }
    }

    void remove(Player p, Tree tree, Tree.Node node, Tree.Effect effect, int index) {
        switch (effect.type()) {
            case "attribute" -> {
                Attribute a = attribute(effect.string("attribute", ""));
                AttributeInstance inst = a == null ? null : p.getAttribute(a);
                if (inst != null) {
                    inst.removeModifier(key(tree, node, index));
                }
            }
            case "potion" -> {
                PotionEffectType type = type(effect.string("effect", ""));
                if (type != null) {
                    dropPotion(p, type);
                }
            }
            case "command" -> run(p, effect.strings("remove-commands"), 0);
            default -> {
            }
        }
    }

    private void attribute(Player p, Tree tree, Tree.Node node, Tree.Effect effect, int index, int rank) {
        Attribute a = attribute(effect.string("attribute", ""));
        AttributeInstance inst = a == null ? null : p.getAttribute(a);
        if (inst == null) {
            return;
        }
        NamespacedKey key = key(tree, node, index);
        inst.removeModifier(key);
        double amount = effect.number("amount", 0) * (effect.bool("per-rank", true) ? rank : 1);
        inst.addModifier(new AttributeModifier(key, amount, operation(effect.string("operation", "add"))));
    }

    private void potion(Player p, Tree.Effect effect, int rank) {
        PotionEffectType type = type(effect.string("effect", ""));
        if (type == null) {
            return;
        }
        int amplifier = (int) effect.number("amplifier", 0) + (effect.bool("per-rank", true) ? rank - 1 : 0);
        potions.computeIfAbsent(p.getUniqueId(), k -> new ConcurrentHashMap<>()).put(type, amplifier);
        p.addPotionEffect(new PotionEffect(type, PotionEffect.INFINITE_DURATION, Math.max(0, amplifier), true, false, effect.bool("icon", false)));
    }

    private void dropPotion(Player p, PotionEffectType type) {
        Map<PotionEffectType, Integer> mine = potions.get(p.getUniqueId());
        if (mine == null || mine.remove(type) == null) {
            return;
        }
        PotionEffect have = p.getPotionEffect(type);
        if (have != null && have.isInfinite()) {
            p.removePotionEffect(type);
        }
        if (mine.isEmpty()) {
            potions.remove(p.getUniqueId());
        }
    }

    /** Puts back potion effects of a player that were lost (milk, death, another plugin). */
    int restorePotions(Player p) {
        Map<PotionEffectType, Integer> mine = potions.get(p.getUniqueId());
        int n = 0;
        if (mine != null) {
            for (var e : mine.entrySet()) {
                PotionEffect have = p.getPotionEffect(e.getKey());
                if (have == null || !have.isInfinite() || have.getAmplifier() != e.getValue()) {
                    p.addPotionEffect(new PotionEffect(e.getKey(), PotionEffect.INFINITE_DURATION, Math.max(0, e.getValue()), true, false, false));
                    n++;
                }
            }
        }
        return n;
    }

    /** Removes everything this plugin put on the player: all modifiers under its namespace and its potion effects. */
    void purge(Player p) {
        for (Attribute a : Registry.ATTRIBUTE) {
            AttributeInstance inst = p.getAttribute(a);
            if (inst == null) {
                continue;
            }
            for (AttributeModifier m : new HashSet<>(inst.getModifiers())) {
                if (m.getKey().getNamespace().equals(plugin.getName().toLowerCase(Locale.ROOT))) {
                    inst.removeModifier(m);
                }
            }
        }
        Map<PotionEffectType, Integer> mine = potions.remove(p.getUniqueId());
        if (mine != null) {
            for (PotionEffectType t : new HashSet<>(mine.keySet())) {
                PotionEffect have = p.getPotionEffect(t);
                if (have != null && have.isInfinite()) {
                    p.removePotionEffect(t);
                }
            }
        }
    }

    Set<PotionEffectType> potionsOf(UUID id) {
        Map<PotionEffectType, Integer> m = potions.get(id);
        return m == null ? Set.of() : new HashSet<>(m.keySet());
    }

    void forget(UUID id) {
        potions.remove(id);
    }

    private void run(Player p, java.util.List<String> commands, int rank) {
        for (String c : commands) {
            String line = (c.startsWith("/") ? c.substring(1) : c).replace("{player}", p.getName()).replace("{rank}", String.valueOf(rank)).replace("{uuid}", p.getUniqueId().toString());
            plugin.getServer().dispatchCommand(plugin.getServer().getConsoleSender(), line);
        }
    }

    static Attribute attribute(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String n = name.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        if (n.startsWith("generic_")) {
            n = n.substring("generic_".length());
        }
        return Registry.ATTRIBUTE.get(NamespacedKey.minecraft(n));
    }

    static PotionEffectType type(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        return Registry.EFFECT.get(NamespacedKey.minecraft(name.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_')));
    }

    static AttributeModifier.Operation operation(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "multiply-base", "multiply_scalar_1", "add_scalar" -> AttributeModifier.Operation.ADD_SCALAR;
            case "multiply-total", "multiply_scalar_2", "multiply_scalar_1_total" -> AttributeModifier.Operation.MULTIPLY_SCALAR_1;
            default -> AttributeModifier.Operation.ADD_NUMBER;
        };
    }

    /** True when the effect refers to something that exists. Used when trees are loaded, so typos show up in the log and not as a silent no-op. */
    static String problem(Tree.Effect e) {
        return switch (e.type()) {
            case "attribute" -> attribute(e.string("attribute", "")) == null ? "unknown attribute '" + e.string("attribute", "") + "'" : null;
            case "potion" -> type(e.string("effect", "")) == null ? "unknown potion effect '" + e.string("effect", "") + "'" : null;
            default -> null;
        };
    }
}
