package dev.nexus.permissions.model;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Works out what a player effectively has in one server and world. Pure: no Bukkit, so it is unit tested directly.
 * <p>
 * Order, first match wins:
 * <ol>
 *   <li>The player's own nodes, then every inherited group by weight (highest first; equal weight: the nearer group,
 *       then the name).</li>
 *   <li>Within one holder, a node for this world and server beats a node for only one of them, which beats a global
 *       node.</li>
 *   <li>An explicit node always beats a wildcard. Among wildcards, the longest ({@code a.b.*} before {@code a.*} before
 *       {@code *}) wins. Wildcards are expanded against {@code knownPermissions} (every permission declared by
 *       installed plugins and every node stored in NexusPermissions).</li>
 * </ol>
 * Prefix and suffix: the highest priority among all applicable ones. Meta: first by the order above. A player with no
 * applicable parent group is in the default group.
 */
public final class Calculator {

    /** The outcome for one player in one context. */
    public record Result(Map<String, Boolean> permissions, List<String> groups, String primaryGroup,
                         String prefix, String suffix, Map<String, String> meta, long nextExpiry) {

        /** Value of {@code node}, or null when it isn't set (not even by a wildcard). */
        public Boolean value(String node) {
            return permissions.get(node.toLowerCase(java.util.Locale.ROOT));
        }
    }

    private record Holder(List<PermNode> nodes, int weight, int depth, String name) {
    }

    private Calculator() {
    }

    public static Result calculate(User user, Function<String, Group> groups, String defaultGroup, String server,
                                   String world, long now, Collection<String> knownPermissions) {
        long nextExpiry = Long.MAX_VALUE;
        for (PermNode n : user.nodes()) {
            if (n.isTemporary() && !n.expired(now)) {
                nextExpiry = Math.min(nextExpiry, n.expiry());
            }
        }

        // 1. Inherited groups, breadth first, with the depth each was first reached at.
        Map<String, Integer> depth = new LinkedHashMap<>();
        Deque<String> queue = new ArrayDeque<>();
        List<String> direct = parents(user.nodes(), server, world, now);
        if (direct.isEmpty() && defaultGroup != null && groups.apply(defaultGroup) != null) {
            direct = List.of(defaultGroup);
        }
        for (String g : direct) {
            if (groups.apply(g) != null && depth.putIfAbsent(g, 1) == null) {
                queue.add(g);
            }
        }
        while (!queue.isEmpty()) {
            String g = queue.poll();
            Group group = groups.apply(g);
            for (PermNode n : group.nodes()) {
                if (n.isTemporary() && !n.expired(now)) {
                    nextExpiry = Math.min(nextExpiry, n.expiry());
                }
            }
            for (String parent : parents(group.nodes(), server, world, now)) {
                if (groups.apply(parent) != null && depth.putIfAbsent(parent, depth.get(g) + 1) == null) {
                    queue.add(parent);
                }
            }
        }

        List<Holder> holders = new ArrayList<>();
        holders.add(new Holder(user.nodes(), Integer.MAX_VALUE, 0, ""));
        List<Holder> groupHolders = new ArrayList<>();
        for (Map.Entry<String, Integer> e : depth.entrySet()) {
            Group g = groups.apply(e.getKey());
            groupHolders.add(new Holder(g.nodes(), g.weight(), e.getValue(), g.name()));
        }
        groupHolders.sort(Comparator.comparingInt(Holder::weight).reversed()
                .thenComparingInt(Holder::depth).thenComparing(Holder::name));
        holders.addAll(groupHolders);

        // 2. Walk holders in order; first occurrence of a key wins.
        Map<String, Boolean> explicit = new LinkedHashMap<>();
        Map<String, Boolean> wildcards = new HashMap<>();
        Map<String, String> meta = new LinkedHashMap<>();
        PermNode bestPrefix = null;
        PermNode bestSuffix = null;
        for (Holder h : holders) {
            List<PermNode> active = new ArrayList<>();
            for (PermNode n : h.nodes()) {
                if (n.appliesIn(server, world, now)) {
                    active.add(n);
                }
            }
            active.sort(Comparator.comparingInt(PermNode::specificity).reversed());
            for (PermNode n : active) {
                if (n.isPrefix()) {
                    if (n.value() && (bestPrefix == null || n.chatPriority() > bestPrefix.chatPriority())) {
                        bestPrefix = n;
                    }
                } else if (n.isSuffix()) {
                    if (n.value() && (bestSuffix == null || n.chatPriority() > bestSuffix.chatPriority())) {
                        bestSuffix = n;
                    }
                } else if (n.isMeta()) {
                    if (n.value()) {
                        meta.putIfAbsent(n.metaKey(), n.metaValue());
                    }
                } else if (n.isPermission()) {
                    if (isWildcard(n.key())) {
                        wildcards.putIfAbsent(n.key(), n.value());
                    } else {
                        explicit.putIfAbsent(n.key(), n.value());
                    }
                }
            }
        }

        // 3. Wildcards: every known permission not set explicitly takes the most specific matching wildcard.
        Map<String, Boolean> permissions = new LinkedHashMap<>(explicit);
        if (!wildcards.isEmpty()) {
            for (String perm : knownPermissions) {
                String p = perm.toLowerCase(java.util.Locale.ROOT);
                if (permissions.containsKey(p) || isWildcard(p)) {
                    continue;
                }
                Boolean v = matchWildcard(p, wildcards);
                if (v != null) {
                    permissions.put(p, v);
                }
            }
        }
        // Group membership as permissions, like other permission plugins: group.<name>.
        List<String> groupNames = new ArrayList<>(groupHolders.stream().map(Holder::name).toList());
        for (String g : groupNames) {
            permissions.putIfAbsent("group." + g, true);
        }

        String primary = primaryGroup(user, groups, direct);
        return new Result(Map.copyOf(permissions), List.copyOf(groupNames), primary,
                bestPrefix == null ? null : bestPrefix.chatText(), bestSuffix == null ? null : bestSuffix.chatText(),
                Map.copyOf(meta), nextExpiry == Long.MAX_VALUE ? 0 : nextExpiry);
    }

    /** The stored primary group if the player is directly in it, else their heaviest direct group. */
    static String primaryGroup(User user, Function<String, Group> groups, List<String> direct) {
        if (user.primaryGroup() != null && direct.contains(user.primaryGroup())) {
            return user.primaryGroup();
        }
        String best = null;
        int bestWeight = Integer.MIN_VALUE;
        for (String g : direct) {
            Group group = groups.apply(g);
            if (group != null && group.weight() > bestWeight) {
                best = g;
                bestWeight = group.weight();
            }
        }
        return best;
    }

    private static List<String> parents(List<PermNode> nodes, String server, String world, long now) {
        Set<String> out = new LinkedHashSet<>();
        Set<String> denied = new LinkedHashSet<>();
        List<PermNode> sorted = new ArrayList<>(nodes);
        sorted.sort(Comparator.comparingInt(PermNode::specificity).reversed());
        for (PermNode n : sorted) {
            if (n.isGroup() && n.appliesIn(server, world, now)) {
                if (!n.value()) {
                    denied.add(n.groupName());
                } else if (!denied.contains(n.groupName())) {
                    out.add(n.groupName());
                }
            }
        }
        return new ArrayList<>(out);
    }

    public static boolean isWildcard(String key) {
        return key.equals("*") || key.endsWith(".*");
    }

    private static Boolean matchWildcard(String perm, Map<String, Boolean> wildcards) {
        String p = perm;
        while (true) {
            int dot = p.lastIndexOf('.');
            if (dot < 0) {
                return wildcards.get("*");
            }
            p = p.substring(0, dot);
            Boolean v = wildcards.get(p + ".*");
            if (v != null) {
                return v;
            }
        }
    }
}
