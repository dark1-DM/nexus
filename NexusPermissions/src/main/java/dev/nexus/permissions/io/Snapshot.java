package dev.nexus.permissions.io;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.model.PermNode;
import dev.nexus.permissions.model.Track;
import dev.nexus.permissions.model.User;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * All permission data in one object, read from or written to JSON. Two formats are read:
 * <ul>
 *   <li>NexusPermissions' own export ({@code "format": "nexus-permissions"}), written by {@link #toJson()}.</li>
 *   <li>A LuckPerms export file made with {@code /lp export <name>} (groups, users and tracks maps whose nodes have
 *       type, key, value, optional expiry in epoch seconds and optional context). Node keys are compatible;
 *       LuckPerms' {@code weight.N} and {@code displayname.X} group nodes become the group's weight and display name.
 *       Nodes with contexts other than server and world can't be represented and are counted in {@link #skipped}.</li>
 * </ul>
 * Parsing has no side effects; nothing is written until the caller imports the snapshot.
 */
public final class Snapshot {

    public static final String FORMAT = "nexus-permissions";
    public static final int VERSION = 1;

    public final Map<String, Group> groups = new LinkedHashMap<>();
    public final Map<UUID, User> users = new LinkedHashMap<>();
    public final Map<String, Track> tracks = new LinkedHashMap<>();
    /** Human-readable notes about nodes or holders that were left out, with the reason. */
    public final List<String> skipped = new ArrayList<>();
    public String source = FORMAT;

    public int nodeCount() {
        int n = 0;
        for (Group g : groups.values()) {
            n += g.nodes().size();
        }
        for (User u : users.values()) {
            n += u.nodes().size();
        }
        return n;
    }

    // ------------------------------------------------------------------ write

    public String toJson() {
        JsonObject root = new JsonObject();
        root.addProperty("format", FORMAT);
        root.addProperty("version", VERSION);
        root.addProperty("exported", System.currentTimeMillis());
        JsonArray g = new JsonArray();
        for (Group group : groups.values()) {
            JsonObject o = new JsonObject();
            o.addProperty("name", group.name());
            o.addProperty("weight", group.weight());
            if (group.displayName() != null) {
                o.addProperty("displayName", group.displayName());
            }
            o.add("nodes", nodes(group.nodes()));
            g.add(o);
        }
        root.add("groups", g);
        JsonArray u = new JsonArray();
        for (User user : users.values()) {
            JsonObject o = new JsonObject();
            o.addProperty("uuid", user.uuid().toString());
            if (user.name() != null) {
                o.addProperty("name", user.name());
            }
            if (user.primaryGroup() != null) {
                o.addProperty("primaryGroup", user.primaryGroup());
            }
            o.add("nodes", nodes(user.nodes()));
            u.add(o);
        }
        root.add("users", u);
        JsonArray t = new JsonArray();
        for (Track track : tracks.values()) {
            JsonObject o = new JsonObject();
            o.addProperty("name", track.name());
            JsonArray list = new JsonArray();
            track.groups().forEach(list::add);
            o.add("groups", list);
            t.add(o);
        }
        root.add("tracks", t);
        Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
        return gson.toJson(root);
    }

    private static JsonArray nodes(List<PermNode> list) {
        JsonArray out = new JsonArray();
        for (PermNode n : list) {
            JsonObject o = new JsonObject();
            o.addProperty("key", n.key());
            o.addProperty("value", n.value());
            if (!n.server().equals(PermNode.GLOBAL)) {
                o.addProperty("server", n.server());
            }
            if (!n.world().equals(PermNode.GLOBAL)) {
                o.addProperty("world", n.world());
            }
            if (n.expiry() > 0) {
                o.addProperty("expiry", n.expiry());
            }
            out.add(o);
        }
        return out;
    }

    // ------------------------------------------------------------------ read

    /** Reads either format; throws IllegalArgumentException with a readable reason when the text is neither. */
    public static Snapshot parse(String json) {
        JsonElement el;
        try {
            el = JsonParser.parseString(json);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("not valid JSON (" + e.getMessage() + ")");
        }
        if (!el.isJsonObject()) {
            throw new IllegalArgumentException("the file is not a JSON object");
        }
        JsonObject root = el.getAsJsonObject();
        if (root.has("format") && FORMAT.equals(str(root, "format"))) {
            return parseNexus(root);
        }
        if (root.has("groups") && root.get("groups").isJsonObject()) {
            return parseLuckPerms(root);
        }
        throw new IllegalArgumentException("not a NexusPermissions or LuckPerms export");
    }

    private static Snapshot parseNexus(JsonObject root) {
        Snapshot s = new Snapshot();
        s.source = FORMAT;
        for (JsonElement e : array(root, "groups")) {
            JsonObject o = e.getAsJsonObject();
            String name = lower(str(o, "name"));
            if (name == null || !Group.validName(name)) {
                s.skipped.add("group '" + str(o, "name") + "': invalid name");
                continue;
            }
            s.groups.put(name, new Group(name, o.has("weight") ? o.get("weight").getAsInt() : 0, str(o, "displayName"),
                    readNexusNodes(array(o, "nodes"), "group " + name, s)));
        }
        for (JsonElement e : array(root, "users")) {
            JsonObject o = e.getAsJsonObject();
            UUID uuid = uuid(str(o, "uuid"));
            if (uuid == null) {
                s.skipped.add("user '" + str(o, "uuid") + "': invalid UUID");
                continue;
            }
            s.users.put(uuid, new User(uuid, str(o, "name"), lower(str(o, "primaryGroup")),
                    readNexusNodes(array(o, "nodes"), "user " + uuid, s)));
        }
        for (JsonElement e : array(root, "tracks")) {
            JsonObject o = e.getAsJsonObject();
            addTrack(s, str(o, "name"), array(o, "groups"));
        }
        return s;
    }

    private static List<PermNode> readNexusNodes(JsonArray arr, String holder, Snapshot s) {
        List<PermNode> out = new ArrayList<>();
        for (JsonElement e : arr) {
            JsonObject o = e.getAsJsonObject();
            String key = str(o, "key");
            if (key == null || key.isBlank()) {
                s.skipped.add(holder + ": node without a key");
                continue;
            }
            out.add(new PermNode(key, !o.has("value") || o.get("value").getAsBoolean(), str(o, "server"), str(o, "world"),
                    o.has("expiry") ? o.get("expiry").getAsLong() : 0));
        }
        return out;
    }

    private static Snapshot parseLuckPerms(JsonObject root) {
        Snapshot s = new Snapshot();
        s.source = "LuckPerms";
        long now = System.currentTimeMillis();
        for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("groups").entrySet()) {
            String name = lower(e.getKey());
            if (!Group.validName(name)) {
                s.skipped.add("group '" + e.getKey() + "': invalid name");
                continue;
            }
            JsonObject o = e.getValue().getAsJsonObject();
            int weight = 0;
            String display = null;
            List<PermNode> nodes = new ArrayList<>();
            for (PermNode n : readLuckPermsNodes(array(o, "nodes"), "group " + name, s, now)) {
                String lower = n.key().toLowerCase(Locale.ROOT);
                if (lower.startsWith("weight.") && n.value() && n.server().equals(PermNode.GLOBAL) && n.world().equals(PermNode.GLOBAL)) {
                    try {
                        weight = Integer.parseInt(lower.substring(7));
                        continue;
                    } catch (NumberFormatException ignored) {
                        // keep it as a plain node
                    }
                }
                if (lower.startsWith("displayname.") && n.server().equals(PermNode.GLOBAL) && n.world().equals(PermNode.GLOBAL)) {
                    display = n.key().substring(12);
                    continue;
                }
                nodes.add(n);
            }
            s.groups.put(name, new Group(name, weight, display, nodes));
        }
        if (root.has("users") && root.get("users").isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("users").entrySet()) {
                UUID uuid = uuid(e.getKey());
                if (uuid == null) {
                    s.skipped.add("user '" + e.getKey() + "': invalid UUID");
                    continue;
                }
                JsonObject o = e.getValue().getAsJsonObject();
                String name = str(o, "username");
                if (name == null) {
                    name = str(o, "name");
                }
                s.users.put(uuid, new User(uuid, name, lower(str(o, "primaryGroup")),
                        readLuckPermsNodes(array(o, "nodes"), "user " + (name == null ? uuid : name), s, now)));
            }
        }
        if (root.has("tracks") && root.get("tracks").isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("tracks").entrySet()) {
                addTrack(s, e.getKey(), array(e.getValue().getAsJsonObject(), "groups"));
            }
        }
        return s;
    }

    private static List<PermNode> readLuckPermsNodes(JsonArray arr, String holder, Snapshot s, long now) {
        List<PermNode> out = new ArrayList<>();
        for (JsonElement e : arr) {
            if (!e.isJsonObject()) {
                continue;
            }
            JsonObject o = e.getAsJsonObject();
            String key = str(o, "key");
            if (key == null || key.isBlank()) {
                s.skipped.add(holder + ": node without a key");
                continue;
            }
            boolean value = !o.has("value") || o.get("value").getAsBoolean();
            long expiry = 0;
            if (o.has("expiry") && !o.get("expiry").isJsonNull()) {
                long raw = o.get("expiry").getAsLong();
                expiry = raw > 100_000_000_000L ? raw : raw * 1000L; // LuckPerms stores seconds
                if (expiry > 0 && expiry <= now) {
                    s.skipped.add(holder + ": " + key + " (already expired)");
                    continue;
                }
            }
            List<String> servers = List.of(PermNode.GLOBAL);
            List<String> worlds = List.of(PermNode.GLOBAL);
            if (o.has("context") && o.get("context").isJsonObject()) {
                JsonObject ctx = o.getAsJsonObject("context");
                boolean unsupported = false;
                for (String k : ctx.keySet()) {
                    if (!k.equals("server") && !k.equals("world")) {
                        unsupported = true;
                    }
                }
                if (unsupported) {
                    s.skipped.add(holder + ": " + key + " (context " + ctx + " isn't supported, only server and world)");
                    continue;
                }
                if (ctx.has("server")) {
                    servers = values(ctx.get("server"));
                }
                if (ctx.has("world")) {
                    worlds = values(ctx.get("world"));
                }
            }
            for (String server : servers) {
                for (String world : worlds) {
                    out.add(new PermNode(key, value, server, world, expiry));
                }
            }
        }
        return out;
    }

    private static void addTrack(Snapshot s, String rawName, JsonArray groups) {
        String name = lower(rawName);
        if (name == null || !Group.validName(name)) {
            s.skipped.add("track '" + rawName + "': invalid name");
            return;
        }
        List<String> list = new ArrayList<>();
        for (JsonElement g : groups) {
            String group = lower(g.getAsString());
            if (!list.contains(group)) {
                list.add(group);
            }
        }
        s.tracks.put(name, new Track(name, list));
    }

    private static List<String> values(JsonElement el) {
        List<String> out = new ArrayList<>();
        if (el.isJsonArray()) {
            el.getAsJsonArray().forEach(v -> out.add(v.getAsString()));
        } else if (!el.isJsonNull()) {
            out.add(el.getAsString());
        }
        return out.isEmpty() ? List.of(PermNode.GLOBAL) : out;
    }

    private static JsonArray array(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonArray() ? o.getAsJsonArray(key) : new JsonArray();
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : null;
    }

    private static String lower(String s) {
        return s == null ? null : s.trim().toLowerCase(Locale.ROOT);
    }

    private static UUID uuid(String s) {
        try {
            return s == null ? null : UUID.fromString(s.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
