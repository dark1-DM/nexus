package dev.nexus.permissions.model;

import java.util.Locale;
import java.util.Objects;

/**
 * One node on a group or a user: a permission ({@code nexushomes.limit.5}, {@code worldedit.*}), a parent group
 * ({@code group.vip}), a prefix or suffix ({@code prefix.100.<gold>[VIP] }) or a meta value ({@code meta.homes.5}).
 * The key format is the one LuckPerms uses, so exports from it read naturally.
 * <p>
 * {@code value} false negates a permission. {@code server} and {@code world} limit where the node applies
 * ({@link #GLOBAL} = everywhere). {@code expiry} is an epoch-millis time after which the node no longer applies
 * (0 = permanent).
 */
public record PermNode(String key, boolean value, String server, String world, long expiry) {

    public static final String GLOBAL = "global";

    public PermNode {
        Objects.requireNonNull(key, "key");
        key = normalizeKey(key);
        server = context(server);
        world = context(world);
        expiry = Math.max(0, expiry);
    }

    public static PermNode of(String key, boolean value) {
        return new PermNode(key, value, GLOBAL, GLOBAL, 0);
    }

    /**
     * Permission keys are case-insensitive and trimmed; the text of a prefix, suffix or meta value keeps its case and
     * trailing spaces (a prefix like "[VIP] " needs its space).
     */
    static String normalizeKey(String key) {
        String k = key.stripLeading();
        String lower = k.toLowerCase(Locale.ROOT);
        for (String type : new String[]{"prefix.", "suffix.", "meta.", "displayname."}) {
            if (lower.startsWith(type)) {
                return type + k.substring(type.length());
            }
        }
        return lower.strip();
    }

    static String context(String value) {
        if (value == null || value.isBlank() || value.equalsIgnoreCase(GLOBAL)) {
            return GLOBAL;
        }
        return value.trim().toLowerCase(Locale.ROOT);
    }

    public boolean isTemporary() {
        return expiry > 0;
    }

    public boolean expired(long now) {
        return expiry > 0 && expiry <= now;
    }

    /** True when this node is active on {@code server} in {@code world} at {@code now}. */
    public boolean appliesIn(String server, String world, long now) {
        if (expired(now)) {
            return false;
        }
        return (this.server.equals(GLOBAL) || this.server.equals(context(server)))
                && (this.world.equals(GLOBAL) || this.world.equals(context(world)));
    }

    /** How specific the context is: 2 for server and world, 1 for one of them, 0 for global. */
    public int specificity() {
        return (server.equals(GLOBAL) ? 0 : 1) + (world.equals(GLOBAL) ? 0 : 1);
    }

    /** Same key and context (value and expiry may differ). Setting a node replaces the one with the same identity. */
    public boolean sameSlot(PermNode other) {
        return key.equals(other.key) && server.equals(other.server) && world.equals(other.world);
    }

    public boolean isGroup() {
        return key.startsWith("group.");
    }

    /** Parent group name of a {@code group.<name>} node. */
    public String groupName() {
        return isGroup() ? key.substring(6) : null;
    }

    public boolean isPrefix() {
        return key.startsWith("prefix.");
    }

    public boolean isSuffix() {
        return key.startsWith("suffix.");
    }

    public boolean isMeta() {
        return key.startsWith("meta.");
    }

    public boolean isDisplayName() {
        return key.startsWith("displayname.");
    }

    /** Plain permission (not a parent, prefix, suffix, meta or display name node). */
    public boolean isPermission() {
        return !isGroup() && !isPrefix() && !isSuffix() && !isMeta() && !isDisplayName() && !key.startsWith("weight.");
    }

    /** Priority of a prefix or suffix node ({@code prefix.<priority>.<text>}), or -1. */
    public int chatPriority() {
        String rest = isPrefix() ? key.substring(7) : isSuffix() ? key.substring(7) : null;
        if (rest == null) {
            return -1;
        }
        int dot = rest.indexOf('.');
        try {
            return Integer.parseInt(dot < 0 ? rest : rest.substring(0, dot));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Text of a prefix or suffix node. */
    public String chatText() {
        String rest = key.substring(7);
        int dot = rest.indexOf('.');
        return dot < 0 ? "" : rest.substring(dot + 1);
    }

    /** Key of a {@code meta.<key>.<value>} node (the key itself must not contain dots). */
    public String metaKey() {
        String rest = key.substring(5);
        int dot = rest.indexOf('.');
        return (dot < 0 ? rest : rest.substring(0, dot)).toLowerCase(Locale.ROOT);
    }

    public String metaValue() {
        String rest = key.substring(5);
        int dot = rest.indexOf('.');
        return dot < 0 ? "" : rest.substring(dot + 1);
    }

    public static PermNode prefix(int priority, String text) {
        return of("prefix." + priority + "." + text, true);
    }

    public static PermNode suffix(int priority, String text) {
        return of("suffix." + priority + "." + text, true);
    }

    public static PermNode meta(String key, String value) {
        return of("meta." + key.toLowerCase(Locale.ROOT) + "." + value, true);
    }

    public static PermNode parent(String group) {
        return of("group." + group.toLowerCase(Locale.ROOT), true);
    }

    public PermNode withContext(String server, String world) {
        return new PermNode(key, value, server, world, expiry);
    }

    public PermNode withExpiry(long expiry) {
        return new PermNode(key, value, server, world, expiry);
    }

    public PermNode withValue(boolean value) {
        return new PermNode(key, value, server, world, expiry);
    }

    /** Context as shown to people: empty when global, else e.g. "server=lobby world=world_nether". */
    public String contextText() {
        StringBuilder sb = new StringBuilder();
        if (!server.equals(GLOBAL)) {
            sb.append("server=").append(server);
        }
        if (!world.equals(GLOBAL)) {
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append("world=").append(world);
        }
        return sb.toString();
    }
}
