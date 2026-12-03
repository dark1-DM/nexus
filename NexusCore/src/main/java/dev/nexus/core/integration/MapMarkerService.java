package dev.nexus.core.integration;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Web map markers (BlueMap) for every Nexus plugin. A plugin registers a marker set with a supplier of its markers
 * (warps, spawns, claims...); NexusCore asks the suppliers on the server thread every {@code refresh-seconds} and pushes
 * a set to BlueMap only when its markers changed. BlueMap is used through reflection, so nothing needs it; when BlueMap
 * is missing, turned off in integrations.yml or reloads, the sets wait and are pushed again when it is back.
 */
public final class MapMarkerService {

    /**
     * One marker. {@code rects} null = a point marker at x/y/z; otherwise an area made of rectangles
     * ({x1, z1, x2, z2} in block coordinates) drawn at height y. Colours are CSS colours like "#7F5AF0" or
     * "rgba(127,90,240,0.25)".
     */
    public record Marker(String id, String world, String label, String detail, double x, double y, double z,
                         List<double[]> rects, String lineColor, String fillColor) {

        public static Marker point(String id, String world, String label, String detail, double x, double y, double z) {
            return new Marker(id, world, label, detail, x, y, z, null, null, null);
        }

        public static Marker area(String id, String world, String label, String detail, double y, List<double[]> rects,
                                  String lineColor, String fillColor) {
            return new Marker(id, world, label, detail, 0, y, 0, List.copyOf(rects), lineColor, fillColor);
        }

        /** A text key to see if anything changed since the last push (arrays have no value equality). */
        String fingerprint() {
            StringBuilder sb = new StringBuilder().append(id).append('|').append(world).append('|').append(label)
                    .append('|').append(detail).append('|').append(x).append(',').append(y).append(',').append(z)
                    .append('|').append(lineColor).append('|').append(fillColor);
            if (rects != null) {
                for (double[] r : rects) {
                    sb.append('|').append(r[0]).append(',').append(r[1]).append(',').append(r[2]).append(',').append(r[3]);
                }
            }
            return sb.toString();
        }
    }

    private record Registration(Plugin owner, String label, boolean defaultHidden, Supplier<Collection<Marker>> supplier) {
    }

    private final Plugin core;
    private final IntegrationService integrations;
    private final Logger log;
    private final Map<String, Registration> sets = new LinkedHashMap<>();
    /** Fingerprint of what was last pushed, by set id (cleared when BlueMap (re)starts). */
    private final Map<String, String> pushed = new LinkedHashMap<>();
    private volatile Object api;
    private boolean hooked;
    private boolean warned;
    private BukkitTask task;
    private int refreshSeconds = 30;

    public MapMarkerService(Plugin core, IntegrationService integrations) {
        this.core = core;
        this.integrations = integrations;
        this.log = core.getLogger();
    }

    /** Settings from NexusCore's config ({@code maps.refresh-seconds}); (re)starts the refresh task. */
    public synchronized void configure(int refreshSeconds) {
        this.refreshSeconds = Math.max(5, refreshSeconds);
        if (task != null) {
            task.cancel();
        }
        task = Bukkit.getScheduler().runTaskTimer(core, this::refresh, 40L, this.refreshSeconds * 20L);
        hook();
    }

    /** True when BlueMap is running, allowed in integrations.yml and has started its API. */
    public boolean active() {
        return api != null && integrations.isActive("BlueMap");
    }

    /**
     * Registers (or replaces) a marker set. {@code id} must be unique, like "nexus-warps"; the supplier runs on the
     * server thread.
     */
    public synchronized void register(Plugin owner, String id, String label, boolean defaultHidden,
                                      Supplier<Collection<Marker>> supplier) {
        sets.put(id, new Registration(owner, label, defaultHidden, supplier));
        pushed.remove(id);
        hook();
        if (Bukkit.isPrimaryThread()) {
            refresh();
        }
    }

    /** Removes a plugin's marker sets from the maps (on disable). */
    public synchronized void unregisterAll(Plugin owner) {
        sets.entrySet().removeIf(e -> {
            if (e.getValue().owner() == owner) {
                removeSet(e.getKey());
                return true;
            }
            return false;
        });
    }

    /** Pushes changed sets now (called by the timer; plugins may call it after a change). */
    public synchronized void refresh() {
        if (!active()) {
            return;
        }
        for (Map.Entry<String, Registration> e : new ArrayList<>(sets.entrySet())) {
            if (!e.getValue().owner().isEnabled()) {
                continue;
            }
            Collection<Marker> markers;
            try {
                markers = e.getValue().supplier().get();
            } catch (RuntimeException ex) {
                log.log(Level.WARNING, "Map markers of " + e.getKey() + " failed", ex);
                continue;
            }
            StringBuilder fp = new StringBuilder(e.getValue().label());
            for (Marker m : markers) {
                fp.append('\n').append(m.fingerprint());
            }
            String key = fp.toString();
            if (key.equals(pushed.get(e.getKey()))) {
                continue;
            }
            if (push(e.getKey(), e.getValue(), markers)) {
                pushed.put(e.getKey(), key);
            }
        }
    }

    public synchronized void shutdown() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (String id : new ArrayList<>(sets.keySet())) {
            removeSet(id);
        }
    }

    // ------------------------------------------------------------------ BlueMap through reflection

    private void hook() {
        if (hooked || Bukkit.getPluginManager().getPlugin("BlueMap") == null) {
            return;
        }
        try {
            Class<?> apiClass = Class.forName("de.bluecolored.bluemap.api.BlueMapAPI");
            Consumer<Object> onEnable = a -> {
                synchronized (this) {
                    api = a;
                    pushed.clear(); // a BlueMap reload starts with empty maps: push everything again
                }
                if (core.isEnabled()) {
                    Bukkit.getScheduler().runTask(core, this::refresh);
                }
            };
            Consumer<Object> onDisable = a -> api = null;
            apiClass.getMethod("onEnable", Consumer.class).invoke(null, onEnable);
            apiClass.getMethod("onDisable", Consumer.class).invoke(null, onDisable);
            hooked = true;
        } catch (ReflectiveOperationException | LinkageError e) {
            warnOnce("could not hook into BlueMap: " + e);
        }
    }

    private boolean push(String id, Registration reg, Collection<Marker> markers) {
        Object a = api;
        if (a == null) {
            return false;
        }
        try {
            // group by world, then add the set to every map of that world
            Map<String, List<Marker>> byWorld = new LinkedHashMap<>();
            for (Marker m : markers) {
                byWorld.computeIfAbsent(m.world(), w -> new ArrayList<>()).add(m);
            }
            for (World world : Bukkit.getWorlds()) {
                List<Marker> list = byWorld.getOrDefault(world.getName(), List.of());
                for (Object map : maps(a, world)) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> markerSets = (Map<String, Object>) call(map, "getMarkerSets");
                    Object set = markerSets.get(id);
                    if (set == null) {
                        if (list.isEmpty()) {
                            continue;
                        }
                        Object builder = Class.forName("de.bluecolored.bluemap.api.markers.MarkerSet").getMethod("builder").invoke(null);
                        call(builder, "label", new Class<?>[]{String.class}, reg.label());
                        call(builder, "toggleable", new Class<?>[]{Boolean.class}, Boolean.TRUE);
                        call(builder, "defaultHidden", new Class<?>[]{Boolean.class}, reg.defaultHidden());
                        set = call(builder, "build");
                        markerSets.put(id, set);
                    }
                    @SuppressWarnings("unchecked")
                    Map<String, Object> setMarkers = (Map<String, Object>) call(set, "getMarkers");
                    java.util.Set<String> keep = new java.util.HashSet<>();
                    for (Marker m : list) {
                        if (m.rects() == null) {
                            setMarkers.put(m.id(), buildPoint(m));
                            keep.add(m.id());
                        } else {
                            putArea(setMarkers, keep, m);
                        }
                    }
                    setMarkers.keySet().removeIf(k -> !keep.contains(k));
                }
            }
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            Throwable cause = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            warnOnce("could not update BlueMap markers (" + id + "): " + cause);
            return false;
        }
    }

    private void removeSet(String id) {
        Object a = api;
        pushed.remove(id);
        if (a == null) {
            return;
        }
        try {
            for (World world : Bukkit.getWorlds()) {
                for (Object map : maps(a, world)) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> markerSets = (Map<String, Object>) call(map, "getMarkerSets");
                    markerSets.remove(id);
                }
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            // BlueMap is shutting down too
        }
    }

    private Collection<?> maps(Object a, World world) throws ReflectiveOperationException {
        Object opt = a.getClass().getMethod("getWorld", Object.class).invoke(a, world);
        Object bmWorld = ((java.util.Optional<?>) opt).orElse(null);
        if (bmWorld == null) {
            return List.of();
        }
        return (Collection<?>) call(bmWorld, "getMaps");
    }

    private Object buildPoint(Marker m) throws ReflectiveOperationException {
        {
            Object b = Class.forName("de.bluecolored.bluemap.api.markers.POIMarker").getMethod("builder").invoke(null);
            call(b, "label", new Class<?>[]{String.class}, m.label());
            call(b, "position", new Class<?>[]{double.class, double.class, double.class}, m.x(), m.y(), m.z());
            if (m.detail() != null) {
                call(b, "detail", new Class<?>[]{String.class}, m.detail());
            }
            return call(b, "build");
        }
    }

    /**
     * BlueMap shapes are single polygons, so an area made of several rectangles becomes one shape marker per rectangle
     * (ids "id", "id#1", ...); only the first is listed in BlueMap's marker list.
     */
    private void putArea(Map<String, Object> setMarkers, java.util.Set<String> keep, Marker m) throws ReflectiveOperationException {
        Class<?> colorClass = Class.forName("de.bluecolored.bluemap.api.math.Color");
        Class<?> shapeClass = Class.forName("de.bluecolored.bluemap.api.math.Shape");
        java.lang.reflect.Constructor<?> rgba = colorClass.getConstructor(int.class, int.class, int.class, float.class);
        float[] l = color(Objects.requireNonNullElse(m.lineColor(), "#7F5AF0"));
        float[] f = color(Objects.requireNonNullElse(m.fillColor(), "rgba(127,90,240,0.2)"));
        Object line = rgba.newInstance((int) l[0], (int) l[1], (int) l[2], l[3]);
        Object fill = rgba.newInstance((int) f[0], (int) f[1], (int) f[2], f[3]);
        int n = 0;
        for (double[] r : m.rects()) {
            Object shape = shapeClass.getMethod("createRect", double.class, double.class, double.class, double.class)
                    .invoke(null, r[0], r[1], r[2], r[3]);
            Object b = Class.forName("de.bluecolored.bluemap.api.markers.ShapeMarker").getMethod("builder").invoke(null);
            call(b, "label", new Class<?>[]{String.class}, m.label());
            call(b, "shape", new Class<?>[]{shapeClass, float.class}, shape, (float) m.y());
            call(b, "centerPosition");
            call(b, "lineColor", new Class<?>[]{colorClass}, line);
            call(b, "fillColor", new Class<?>[]{colorClass}, fill);
            call(b, "depthTestEnabled", new Class<?>[]{boolean.class}, false);
            if (m.detail() != null) {
                call(b, "detail", new Class<?>[]{String.class}, m.detail());
            }
            if (n > 0) {
                call(b, "listed", new Class<?>[]{Boolean.class}, Boolean.FALSE);
            }
            String key = n == 0 ? m.id() : m.id() + "#" + n;
            setMarkers.put(key, call(b, "build"));
            keep.add(key);
            n++;
        }
    }

    private static Object call(Object target, String name) throws ReflectiveOperationException {
        return call(target, name, new Class<?>[0]);
    }

    private static Object call(Object target, String name, Class<?>[] types, Object... args) throws ReflectiveOperationException {
        Method m = findPublic(target.getClass(), name, types);
        return m.invoke(target, args);
    }

    /** Finds the method on a public class or interface (BlueMap's implementation classes are not public). */
    private static Method findPublic(Class<?> type, String name, Class<?>[] types) throws NoSuchMethodException {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            if (java.lang.reflect.Modifier.isPublic(c.getModifiers())) {
                try {
                    return c.getMethod(name, types);
                } catch (NoSuchMethodException ignored) {
                    // look further up
                }
            }
            for (Class<?> i : c.getInterfaces()) {
                try {
                    return i.getMethod(name, types);
                } catch (NoSuchMethodException ignored) {
                    // next
                }
            }
        }
        return type.getMethod(name, types);
    }

    /**
     * A CSS-style colour as {r, g, b, alpha 0-1}: "#rgb", "#rrggbb", "#rrggbbaa" or "rgba(r, g, b, a)" / "rgb(r, g, b)".
     * Anything else is the Nexus purple, so a typo in a config never breaks the map.
     */
    public static float[] color(String text) {
        String t = text == null ? "" : text.trim().toLowerCase(java.util.Locale.ROOT);
        try {
            if (t.startsWith("#")) {
                String h = t.substring(1);
                if (h.length() == 3) {
                    h = "" + h.charAt(0) + h.charAt(0) + h.charAt(1) + h.charAt(1) + h.charAt(2) + h.charAt(2);
                }
                if (h.length() == 6 || h.length() == 8) {
                    float a = h.length() == 8 ? Integer.parseInt(h.substring(6, 8), 16) / 255f : 1f;
                    return new float[]{Integer.parseInt(h.substring(0, 2), 16), Integer.parseInt(h.substring(2, 4), 16),
                            Integer.parseInt(h.substring(4, 6), 16), a};
                }
            } else if (t.startsWith("rgb")) {
                String[] p = t.substring(t.indexOf('(') + 1, t.lastIndexOf(')')).split(",");
                float a = p.length >= 4 ? Float.parseFloat(p[3].trim()) : 1f;
                return new float[]{clamp(Integer.parseInt(p[0].trim())), clamp(Integer.parseInt(p[1].trim())),
                        clamp(Integer.parseInt(p[2].trim())), Math.max(0f, Math.min(1f, a))};
            }
        } catch (RuntimeException ignored) {
            // fall through to the default
        }
        return new float[]{127, 90, 240, 1f};
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }

    /** BlueMap shows marker details as HTML: escape player-written text before putting it in a detail. */
    public static String html(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private void warnOnce(String message) {
        if (!warned) {
            warned = true;
            log.warning("[maps] " + message);
        }
    }
}
