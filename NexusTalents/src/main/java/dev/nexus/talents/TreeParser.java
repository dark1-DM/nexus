package dev.nexus.talents;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/** Reads trees from YAML and checks them: free slots, known prerequisites, no loops. A tree that fails is skipped with the reason in the log. */
public final class TreeParser {

    private TreeParser() {
    }

    public static Map<String, Tree> parse(ConfigurationSection root, Plugin owner, Logger log) {
        Map<String, Tree> out = new LinkedHashMap<>();
        if (root == null) {
            return out;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null) {
                continue;
            }
            try {
                Tree t = tree(id.toLowerCase(Locale.ROOT), s, owner);
                String problem = check(t);
                if (problem != null) {
                    log.warning("Talent tree " + id + " skipped: " + problem);
                    continue;
                }
                out.put(t.id(), t);
            } catch (IllegalArgumentException e) {
                log.warning("Talent tree " + id + " skipped: " + e.getMessage());
            }
        }
        return out;
    }

    private static Tree tree(String id, ConfigurationSection s, Plugin owner) {
        Material icon = Material.matchMaterial(s.getString("icon", "OAK_SAPLING"));
        ConfigurationSection nodes = s.getConfigurationSection("nodes");
        if (nodes == null || nodes.getKeys(false).isEmpty()) {
            throw new IllegalArgumentException("it has no nodes");
        }
        List<Tree.Node> list = new ArrayList<>();
        for (String nid : nodes.getKeys(false)) {
            ConfigurationSection n = nodes.getConfigurationSection(nid);
            if (n == null) {
                continue;
            }
            Material nicon = Material.matchMaterial(n.getString("icon", "PAPER"));
            List<Tree.Req> reqs = new ArrayList<>();
            ConfigurationSection r = n.getConfigurationSection("requires");
            if (r != null) {
                for (String k : r.getKeys(false)) {
                    reqs.add(new Tree.Req(k.toLowerCase(Locale.ROOT), Math.max(1, r.getInt(k, 1))));
                }
            }
            List<Tree.Effect> effects = new ArrayList<>();
            for (Map<?, ?> m : n.getMapList("effects")) {
                Map<String, Object> data = new HashMap<>();
                m.forEach((k, v) -> data.put(String.valueOf(k), v));
                Object type = data.remove("type");
                if (type == null) {
                    throw new IllegalArgumentException("node " + nid + " has an effect without a type");
                }
                effects.add(new Tree.Effect(String.valueOf(type).toLowerCase(Locale.ROOT), data));
            }
            list.add(new Tree.Node(nid.toLowerCase(Locale.ROOT), n.getString("name", nid), nicon == null ? Material.PAPER : nicon, n.getString("description", ""),
                    n.getInt("row", 0), n.getInt("col", 0), Math.max(0, n.getInt("cost", 1)), Math.max(1, n.getInt("max-rank", 1)), List.copyOf(reqs), List.copyOf(effects)));
        }
        return new Tree(id, s.getString("name", id), icon == null ? Material.OAK_SAPLING : icon, s.getString("pool", "talent").toLowerCase(Locale.ROOT), List.copyOf(list), owner);
    }

    /** Returns what is wrong with the tree, or null. Also used for trees other plugins register. */
    public static String check(Tree t) {
        if (t.nodes().isEmpty()) {
            return "it has no nodes";
        }
        Set<Integer> slots = new HashSet<>();
        Set<String> ids = new HashSet<>();
        for (Tree.Node n : t.nodes()) {
            if (!ids.add(n.id())) {
                return "node " + n.id() + " appears twice";
            }
            if (n.row() < 1 || n.row() > 4 || n.col() < 1 || n.col() > 9) {
                return "node " + n.id() + " needs row 1-4 and col 1-9";
            }
            if (!slots.add(n.slot())) {
                return "two nodes share row " + n.row() + " col " + n.col();
            }
        }
        for (Tree.Node n : t.nodes()) {
            for (Tree.Req r : n.requires()) {
                Tree.Node other = t.node(r.node()).orElse(null);
                if (other == null) {
                    return "node " + n.id() + " needs " + r.node() + ", which does not exist";
                }
                if (r.rank() > other.maxRank()) {
                    return "node " + n.id() + " needs rank " + r.rank() + " of " + r.node() + ", whose maximum is " + other.maxRank();
                }
            }
        }
        for (Tree.Node n : t.nodes()) {
            if (loops(t, n.id(), new HashSet<>())) {
                return "node " + n.id() + " depends on itself";
            }
        }
        return null;
    }

    private static boolean loops(Tree t, String id, Set<String> path) {
        if (!path.add(id)) {
            return true;
        }
        Tree.Node n = t.node(id).orElse(null);
        if (n != null) {
            for (Tree.Req r : n.requires()) {
                if (loops(t, r.node(), new HashSet<>(path))) {
                    return true;
                }
            }
        }
        return false;
    }
}
