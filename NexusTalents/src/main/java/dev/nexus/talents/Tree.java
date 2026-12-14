package dev.nexus.talents;

import org.bukkit.Material;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** A talent tree: nodes that cost points of one pool, with prerequisites and effects. */
public record Tree(String id, String name, Material icon, String pool, List<Node> nodes, Plugin owner) {

    /** A node needs another node of the same tree at least at this rank. */
    public record Req(String node, int rank) {
    }

    /** One effect of a node: a type ("attribute", "potion", "command" or a type another plugin registered) and its settings. */
    public record Effect(String type, Map<String, Object> data) {

        public String string(String key, String def) {
            Object o = data.get(key);
            return o == null ? def : String.valueOf(o);
        }

        public double number(String key, double def) {
            Object o = data.get(key);
            if (o instanceof Number n) {
                return n.doubleValue();
            }
            try {
                return o == null ? def : Double.parseDouble(String.valueOf(o));
            } catch (NumberFormatException e) {
                return def;
            }
        }

        public boolean bool(String key, boolean def) {
            Object o = data.get(key);
            return o == null ? def : Boolean.parseBoolean(String.valueOf(o));
        }

        @SuppressWarnings("unchecked")
        public List<String> strings(String key) {
            Object o = data.get(key);
            if (o instanceof List<?> l) {
                return l.stream().map(String::valueOf).toList();
            }
            return o == null ? List.of() : List.of(String.valueOf(o));
        }
    }

    /** A place in the tree. {@code row} 1 to 4 and {@code col} 1 to 9 decide where the menu shows it. */
    public record Node(String id, String name, Material icon, String description, int row, int col, int cost, int maxRank, List<Req> requires, List<Effect> effects) {

        public int slot() {
            return row * 9 + (col - 1);
        }
    }

    public Optional<Node> node(String nodeId) {
        for (Node n : nodes) {
            if (n.id().equals(nodeId)) {
                return Optional.of(n);
            }
        }
        return Optional.empty();
    }
}
