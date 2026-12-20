package dev.nexus.npc;

import com.destroystokyo.paper.profile.ProfileProperty;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.placeholder.TextPlaceholders;
import dev.nexus.core.util.StoredLocation;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/** Owns the NPCs and the entities that show them. Main thread only; database writes are queued. */
public final class NpcService {

    public static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,32}");
    public static final int MAX_NPCS = 300;
    public static final int MAX_ACTIONS = 15;

    public enum Result { OK, EXISTS, UNKNOWN, BAD_ID, BAD_VALUE, TOO_MANY }

    private final NexusNPC plugin;
    private final NexusAPI nexus;
    private final NpcStore store;
    private final NamespacedKey tag;
    private final Map<String, Npc> npcs = new LinkedHashMap<>();
    private final Map<String, UUID> live = new HashMap<>();
    private final Map<UUID, Long> lastClick = new HashMap<>();
    private BukkitTask task;
    private long clock;
    private double lookRange = 6;

    public NpcService(NexusNPC plugin, NexusAPI nexus, NpcStore store) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.tag = new NamespacedKey(plugin, "npc");
    }

    public void configure(double lookRange) {
        this.lookRange = Math.max(1, Math.min(48, lookRange));
    }

    public void loadFromStore() throws java.sql.SQLException {
        npcs.clear();
        npcs.putAll(store.loadAll());
    }

    public void start() {
        stop();
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 4L, 4L);
        for (Npc n : npcs.values()) {
            spawn(n);
        }
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (UUID id : new ArrayList<>(live.values())) {
            Entity e = Bukkit.getEntity(id);
            if (e != null) {
                e.remove();
            }
        }
        live.clear();
        lastClick.clear();
    }

    public NamespacedKey tag() {
        return tag;
    }

    // queries

    public Npc get(String id) {
        for (Npc n : npcs.values()) {
            if (n.id().equalsIgnoreCase(id)) {
                return n;
            }
        }
        return null;
    }

    public Collection<Npc> all() {
        return new ArrayList<>(npcs.values());
    }

    /** The NPC an entity shows, or null. */
    public Npc of(Entity entity) {
        if (entity == null) {
            return null;
        }
        String id = entity.getPersistentDataContainer().get(tag, PersistentDataType.STRING);
        return id == null ? null : npcs.get(id);
    }

    public Entity entityOf(Npc npc) {
        UUID id = live.get(npc.id());
        return id == null ? null : Bukkit.getEntity(id);
    }

    /** The NPC bound to a Citizens NPC id, or null. */
    public Npc boundTo(String citizensId) {
        for (Npc n : npcs.values()) {
            if (!n.citizensId().isEmpty() && n.citizensId().equals(citizensId)) {
                return n;
            }
        }
        return null;
    }

    // changes

    public Result create(String id, Location at, Npc.Kind kind, EntityType mobType, String displayName) {
        if (!ID.matcher(id).matches()) {
            return Result.BAD_ID;
        }
        if (get(id) != null) {
            return Result.EXISTS;
        }
        if (npcs.size() >= MAX_NPCS) {
            return Result.TOO_MANY;
        }
        if (kind == Npc.Kind.MOB && !mobAllowed(mobType)) {
            return Result.BAD_VALUE;
        }
        Npc npc = new Npc(id, StoredLocation.of(at), displayName == null || displayName.isBlank() ? id : displayName);
        npc.kind(kind);
        if (mobType != null) {
            npc.mobType(mobType);
        }
        add(npc);
        return Result.OK;
    }

    /** Adds a finished NPC (importers). */
    public Result add(Npc npc) {
        if (!ID.matcher(npc.id()).matches()) {
            return Result.BAD_ID;
        }
        if (get(npc.id()) != null) {
            return Result.EXISTS;
        }
        if (npcs.size() >= MAX_NPCS) {
            return Result.TOO_MANY;
        }
        npcs.put(npc.id(), npc);
        changed(npc);
        return Result.OK;
    }

    /** Mobs that make sense as an NPC: living, spawnable, not a player or a boss that would break its own world rules. */
    public static boolean mobAllowed(EntityType type) {
        return type != null && type.isSpawnable() && type.isAlive() && type != EntityType.PLAYER && type != EntityType.ENDER_DRAGON
                && type != EntityType.WITHER && type != EntityType.GIANT && type != EntityType.MANNEQUIN;
    }

    public Result delete(String id) {
        Npc npc = get(id);
        if (npc == null) {
            return Result.UNKNOWN;
        }
        npcs.remove(npc.id());
        despawn(npc);
        store.delete(npc.id());
        return Result.OK;
    }

    private Result edit(String id, java.util.function.Function<Npc, Result> change) {
        Npc npc = get(id);
        if (npc == null) {
            return Result.UNKNOWN;
        }
        Result r = change.apply(npc);
        if (r == Result.OK) {
            changed(npc);
        }
        return r;
    }

    public Result move(String id, Location to) {
        return edit(id, n -> {
            n.location(StoredLocation.of(to));
            return Result.OK;
        });
    }

    public Result setDisplayName(String id, String name) {
        return edit(id, n -> {
            if (name.isBlank() || name.length() > 200) {
                return Result.BAD_VALUE;
            }
            n.displayName(name);
            return Result.OK;
        });
    }

    public Result setSkin(String id, String skin) {
        return edit(id, n -> {
            if (!skin.isEmpty() && !validSkin(skin)) {
                return Result.BAD_VALUE;
            }
            n.skin(skin);
            return Result.OK;
        });
    }

    public static boolean validSkin(String skin) {
        if (skin.startsWith("texture:")) {
            String[] p = skin.split(":", 3);
            return p.length == 3 && !p[1].isBlank() && p[1].length() < 1500 && p[2].length() < 1500;
        }
        return skin.matches("[A-Za-z0-9_]{1,16}");
    }

    public Result setKind(String id, Npc.Kind kind, EntityType mobType) {
        return edit(id, n -> {
            if (kind == Npc.Kind.MOB && !mobAllowed(mobType)) {
                return Result.BAD_VALUE;
            }
            n.kind(kind);
            if (mobType != null) {
                n.mobType(mobType);
            }
            return Result.OK;
        });
    }

    public Result setPermission(String id, String permission) {
        return edit(id, n -> {
            if (!permission.matches("[A-Za-z0-9_.*-]{0,100}")) {
                return Result.BAD_VALUE;
            }
            n.permission(permission);
            return Result.OK;
        });
    }

    public Result setLook(String id, boolean on) {
        return edit(id, n -> {
            n.lookAtPlayers(on);
            return Result.OK;
        });
    }

    public Result setAnimation(String id, Npc.Animation animation, int seconds) {
        return edit(id, n -> {
            n.animation(animation);
            if (seconds > 0) {
                n.animationSeconds(seconds);
            }
            return Result.OK;
        });
    }

    public Result setEnabled(String id, boolean on) {
        return edit(id, n -> {
            n.enabled(on);
            return Result.OK;
        });
    }

    public Result setCitizens(String id, String citizensId) {
        return edit(id, n -> {
            if (!citizensId.matches("[A-Za-z0-9_.-]{0,32}")) {
                return Result.BAD_VALUE;
            }
            n.citizensId(citizensId);
            return Result.OK;
        });
    }

    public Result setGear(String id, int slot, String material) {
        return edit(id, n -> {
            if (slot < 0 || slot > 4 || !material.isEmpty() && (Material.matchMaterial(material) == null || !Material.matchMaterial(material).isItem())) {
                return Result.BAD_VALUE;
            }
            n.gear()[slot] = material.isEmpty() ? "" : Material.matchMaterial(material).name();
            return Result.OK;
        });
    }

    public Result addAction(String id, String line) {
        return edit(id, n -> {
            if (NpcAction.parse(line) == null) {
                return Result.BAD_VALUE;
            }
            if (n.actions().size() >= MAX_ACTIONS) {
                return Result.TOO_MANY;
            }
            n.actions().add(NpcAction.parse(line).line());
            return Result.OK;
        });
    }

    public Result removeAction(String id, int index) {
        return edit(id, n -> {
            if (index < 0 || index >= n.actions().size()) {
                return Result.BAD_VALUE;
            }
            n.actions().remove(index);
            return Result.OK;
        });
    }

    public Result clearActions(String id) {
        return edit(id, n -> {
            n.actions().clear();
            return Result.OK;
        });
    }

    private void changed(Npc npc) {
        store.save(npc).exceptionally(e -> {
            plugin.getLogger().warning("Could not save NPC " + npc.id() + ": " + e.getMessage());
            return null;
        });
        respawn(npc);
    }

    // entities

    public void respawn(Npc npc) {
        despawn(npc);
        spawn(npc);
    }

    private void despawn(Npc npc) {
        UUID id = live.remove(npc.id());
        if (id != null) {
            Entity e = Bukkit.getEntity(id);
            if (e != null) {
                e.remove();
            }
        }
    }

    /** Spawns the entity when the NPC is enabled, its world is loaded and its chunk is loaded. */
    public void spawn(Npc npc) {
        if (live.containsKey(npc.id()) || !npc.enabled()) {
            return;
        }
        World world = plugin.getServer().getWorld(npc.location().world());
        if (world == null) {
            return;
        }
        Location at = npc.location().toLocation();
        if (!world.isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) {
            return;
        }
        Entity entity;
        try {
            entity = npc.kind() == Npc.Kind.PLAYER
                    ? world.spawn(at, Mannequin.class, m -> prepare(m, npc))
                    : world.spawn(at, npc.mobType().getEntityClass(), e -> prepare(e, npc));
        } catch (RuntimeException e) {
            plugin.getLogger().log(java.util.logging.Level.WARNING, "Could not spawn NPC " + npc.id() + ": " + e.getMessage(), e);
            return;
        }
        live.put(npc.id(), entity.getUniqueId());
    }

    private void prepare(Entity e, Npc npc) {
        e.setPersistent(false);
        e.setInvulnerable(true);
        e.setSilent(true);
        e.getPersistentDataContainer().set(tag, PersistentDataType.STRING, npc.id());
        e.customName(TextFormatter.parse(npc.displayName()));
        e.setCustomNameVisible(true);
        if (e instanceof Mannequin m) {
            m.setImmovable(true);
            m.setDescription(net.kyori.adventure.text.Component.empty());
            applySkin(m, npc.skin());
        }
        if (e instanceof LivingEntity living) {
            living.setAI(false);
            optional(() -> living.setRemoveWhenFarAway(false));
            optional(() -> living.setCollidable(false));
            var eq = living.getEquipment();
            if (eq != null) {
                eq.setItemInMainHand(item(npc.gear()[Npc.HAND]));
                eq.setHelmet(item(npc.gear()[Npc.HEAD]));
                eq.setChestplate(item(npc.gear()[Npc.CHEST]));
                eq.setLeggings(item(npc.gear()[Npc.LEGS]));
                eq.setBoots(item(npc.gear()[Npc.FEET]));
            }
        }
        e.setRotation(npc.location().yaw(), npc.location().pitch());
    }

    /** Runs a setting that is only a refinement; a server that does not support it must not stop the NPC from spawning. */
    private static void optional(Runnable setting) {
        try {
            setting.run();
        } catch (RuntimeException ignored) {
            // nothing to do: the tick task respawns an NPC whose entity went away
        }
    }

    private static ItemStack item(String material) {
        Material m = material == null || material.isEmpty() ? null : Material.matchMaterial(material);
        return m == null ? new ItemStack(Material.AIR) : new ItemStack(m);
    }

    private void applySkin(Mannequin m, String skin) {
        if (skin.isEmpty()) {
            return;
        }
        try {
            if (skin.startsWith("texture:")) {
                String[] p = skin.split(":", 3);
                m.setProfile(ResolvableProfile.resolvableProfile().addProperty(new ProfileProperty("textures", p[1], p[2])).build());
            } else {
                m.setProfile(ResolvableProfile.resolvableProfile().name(skin).build());
            }
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Could not apply the skin '" + skin + "': " + e.getMessage());
        }
    }

    public void spawnInChunk(Chunk chunk) {
        // entities from an earlier run of this plugin can only be there after a crash; they are not persistent, but be sure
        for (Entity e : chunk.getEntities()) {
            if (e.getPersistentDataContainer().has(tag) && !live.containsValue(e.getUniqueId())) {
                e.remove();
            }
        }
        for (Npc n : npcs.values()) {
            StoredLocation l = n.location();
            if (l.world().equals(chunk.getWorld().getName()) && l.blockX() >> 4 == chunk.getX() && l.blockZ() >> 4 == chunk.getZ()) {
                spawn(n);
            }
        }
    }

    public void despawnInChunk(Chunk chunk) {
        for (Npc n : npcs.values()) {
            StoredLocation l = n.location();
            if (l.world().equals(chunk.getWorld().getName()) && l.blockX() >> 4 == chunk.getX() && l.blockZ() >> 4 == chunk.getZ()) {
                despawn(n);
            }
        }
    }

    // animation and looking

    private void tick() {
        clock += 4;
        for (Npc npc : npcs.values()) {
            Entity e = entityOf(npc);
            if (e == null || !e.isValid()) {
                // the entity went away (a plugin removed it, or the game despawned it): draw it again
                live.remove(npc.id());
                spawn(npc);
                continue;
            }
            if (npc.lookAtPlayers()) {
                lookAtNearest(e);
            }
            if (npc.animation() != Npc.Animation.NONE && clock % Math.max(4, npc.animationSeconds() * 20L) < 4 && e instanceof LivingEntity living) {
                switch (npc.animation()) {
                    case SWING -> living.swingMainHand();
                    case SWING_OFFHAND -> living.swingOffHand();
                    case SNEAK -> e.setPose(e.getPose() == Pose.SNEAKING ? Pose.STANDING : Pose.SNEAKING);
                    default -> { }
                }
            }
        }
    }

    private void lookAtNearest(Entity npc) {
        Player best = null;
        double bestDistance = lookRange * lookRange;
        for (Player p : npc.getWorld().getPlayers()) {
            double d = p.getLocation().distanceSquared(npc.getLocation());
            if (d <= bestDistance) {
                best = p;
                bestDistance = d;
            }
        }
        if (best == null) {
            return;
        }
        Location from = npc.getLocation();
        Location to = best.getEyeLocation();
        double dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
        double dy = to.getY() - (from.getY() + 1.6);
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        npc.setRotation(yaw, Math.max(-60f, Math.min(60f, pitch)));
    }

    // clicking

    public void click(Player player, Npc npc, NpcAction.Click click) {
        if (!npc.enabled()) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = lastClick.get(player.getUniqueId());
        if (last != null && now - last < plugin.settingsFile().getInt("click-cooldown-ms", 400)) {
            return;
        }
        lastClick.put(player.getUniqueId(), now);
        if (!npc.permission().isEmpty() && !nexus.permissions().has(player, npc.permission())) {
            plugin.messages().send(player, "npc.no-permission", dev.nexus.core.message.Placeholders.of("npc", npc.displayName()));
            return;
        }
        run(player, npc.actions(), click);
    }

    /** Runs action lines for a player. {@code [wait]} delays everything after it. */
    public void run(Player player, List<String> lines, NpcAction.Click click) {
        long delay = 0;
        boolean sneaking = player.isSneaking();
        for (String line : lines) {
            NpcAction a = NpcAction.parse(line);
            if (a == null || !a.matches(click, sneaking)) {
                continue;
            }
            if (a.type() == NpcAction.Type.WAIT) {
                delay += Integer.parseInt(a.argument());
                continue;
            }
            if (delay == 0) {
                execute(player, a);
            } else {
                plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                    if (player.isOnline()) {
                        execute(player, a);
                    }
                }, delay);
            }
        }
    }

    private void execute(Player player, NpcAction a) {
        String arg = a.argument().replace("%player%", player.getName()).replace("{player}", player.getName());
        try {
            switch (a.type()) {
                case CONSOLE -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), strip(arg));
                case PLAYER -> Bukkit.dispatchCommand(player, strip(arg));
                case MESSAGE -> player.sendMessage(TextFormatter.parse(TextPlaceholders.apply(nexus, player, arg)));
                case SOUND -> nexus.sounds().play(player, arg);
                case MENU -> plugin.openMenu(player, arg);
                case TELEPORT -> teleport(player, arg);
                default -> { }
            }
        } catch (RuntimeException e) {
            plugin.getLogger().warning("NPC action '" + a.line() + "' failed: " + e.getMessage());
        }
    }

    private static String strip(String command) {
        return command.startsWith("/") ? command.substring(1) : command;
    }

    private void teleport(Player player, String arg) {
        String[] t = NpcAction.teleportTarget(arg);
        if (t == null) {
            return;
        }
        Location to;
        if (t[0].equals("world:")) {
            World w = plugin.getServer().getWorld(t[1]);
            to = w == null ? null : w.getSpawnLocation();
        } else {
            World w = plugin.getServer().getWorld(t[0]);
            to = w == null ? null : new Location(w, Double.parseDouble(t[1]), Double.parseDouble(t[2]), Double.parseDouble(t[3]),
                    Float.parseFloat(t[4]), Float.parseFloat(t[5]));
        }
        if (to == null) {
            plugin.messages().send(player, "npc.bad-destination");
            return;
        }
        nexus.teleports().teleport(player, to, dev.nexus.core.teleport.TeleportRequest.instant("npc"));
    }

    public void forget(UUID player) {
        lastClick.remove(player);
    }

    public static List<String> clickNames() {
        return java.util.Arrays.stream(NpcAction.Click.values()).map(c -> c.name().toLowerCase(Locale.ROOT)).toList();
    }
}
