package dev.nexus.dungeons;

import dev.nexus.bosses.BossKilledEvent;
import dev.nexus.bosses.BossService;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.progress.CustomProgress;
import dev.nexus.instances.Instance;
import dev.nexus.instances.InstanceManager;
import dev.nexus.loot.LootService;
import dev.nexus.mobs.MobKilledEvent;
import dev.nexus.mobs.MobService;
import dev.nexus.mobs.TrackedMob;
import dev.nexus.structures.PlaceOptions;
import dev.nexus.structures.StructureService;
import dev.nexus.structures.Template;
import dev.nexus.structures.TemplateLibrary;
import dev.nexus.structures.Transform;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.FaceAttachable;
import org.bukkit.block.data.type.Switch;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.logging.Level;

/**
 * Runs the dungeons: the lobby and ready check, the instance and the rooms, the objectives room by room, lives and revives, the boss,
 * completion (records, lockouts, rewards) and everything that ends a run early. Keys are spent and refunded, and runs end, only through
 * guarded database transactions, so a crash or a second trigger cannot pay or refund twice.
 */
public final class DungeonService implements Listener {

    public enum Status { OK, UNKNOWN, NO_DIFFICULTY, NO_PERMISSION, NOT_LEADER, TOO_FEW, TOO_MANY, BUSY, LOCKED, NO_KEYS, LIMIT, BROKEN, NOT_ENTITLED }

    public record StartResult(Status status, String detail) {
        public boolean ok() {
            return status == Status.OK;
        }
    }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final DungeonStore store;
    private final InstanceManager instances;
    private final StructureService structures;
    private final BossService bosses;
    private final MobService mobs;
    private final LootService loot;
    private final MessageBundle messages;
    private final LongSupplier clock;
    private final Random random;
    private final String serverId;
    private volatile DungeonSettings settings;
    private volatile Map<String, DungeonDefinition> defs = Map.of();
    private volatile Function<UUID, PartyView> partyLookup = id -> null;
    private volatile java.util.function.Predicate<String> instanceTemplates = id -> true;
    private final Map<String, DungeonRun> runs = new ConcurrentHashMap<>();
    private final Map<UUID, String> runOf = new ConcurrentHashMap<>();
    private final Map<UUID, ReadyCheck> checks = new ConcurrentHashMap<>();
    private final Map<String, String> chests = new ConcurrentHashMap<>();
    private final Map<String, String> switches = new ConcurrentHashMap<>();
    private final NamespacedKey reviveTag;
    private int completed;
    private int failed;
    private int aborted;
    private int refunded;

    public DungeonService(Plugin plugin, NexusAPI nexus, DungeonStore store, InstanceManager instances, StructureService structures, BossService bosses,
                          MobService mobs, LootService loot, MessageBundle messages, DungeonSettings settings, LongSupplier clock, Random random, String serverId) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.instances = instances;
        this.structures = structures;
        this.bosses = bosses;
        this.mobs = mobs;
        this.loot = loot;
        this.messages = messages;
        this.settings = settings;
        this.clock = clock;
        this.random = random;
        this.serverId = serverId;
        this.reviveTag = new NamespacedKey(plugin, "revive");
    }

    // ------------------------------------------------------------------ configuration and lookups

    public DungeonSettings settings() {
        return settings;
    }

    public void update(DungeonSettings s, Map<String, DungeonDefinition> fresh) {
        this.settings = s;
        for (DungeonDefinition d : fresh.values()) {
            String perm = "nexusdungeons.enter." + d.id();
            if (Bukkit.getPluginManager().getPermission(perm) == null) {
                Bukkit.getPluginManager().addPermission(new org.bukkit.permissions.Permission(perm, "Enter the dungeon " + d.id() + ".",
                        org.bukkit.permissions.PermissionDefault.TRUE));
            }
        }
        for (String old : defs.keySet()) {
            if (!fresh.containsKey(old)) {
                var p = Bukkit.getPluginManager().getPermission("nexusdungeons.enter." + old);
                if (p != null) {
                    Bukkit.getPluginManager().removePermission(p);
                }
            }
        }
        this.defs = Map.copyOf(fresh);
    }

    /** Tells whether NexusInstances has a template with that name (checked by {@link #problems}). */
    public void instanceTemplates(java.util.function.Predicate<String> exists) {
        this.instanceTemplates = exists;
    }

    public void partyLookup(Function<UUID, PartyView> lookup) {
        this.partyLookup = lookup;
    }

    public Map<String, DungeonDefinition> definitions() {
        return defs;
    }

    public Optional<DungeonDefinition> definition(String id) {
        return Optional.ofNullable(defs.get(id.toLowerCase(Locale.ROOT)));
    }

    public DungeonStore store() {
        return store;
    }

    public Optional<DungeonRun> runOf(UUID player) {
        String id = runOf.get(player);
        return id == null ? Optional.empty() : Optional.ofNullable(runs.get(id));
    }

    public Optional<DungeonRun> run(String id) {
        return Optional.ofNullable(runs.get(id));
    }

    public List<DungeonRun> runs() {
        return new ArrayList<>(runs.values());
    }

    public Optional<ReadyCheck> checkOf(UUID player) {
        return Optional.ofNullable(checks.get(player));
    }

    public int completedRuns() {
        return completed;
    }

    public int failedRuns() {
        return failed;
    }

    public int abortedRuns() {
        return aborted;
    }

    public int refundedKeys() {
        return refunded;
    }

    public String serverId() {
        return serverId;
    }

    // ------------------------------------------------------------------ keys (API)

    public int keys(UUID player, String dungeon) {
        try {
            return store.keys(player, dungeon.toLowerCase(Locale.ROOT));
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not read keys: " + e.getMessage());
            return 0;
        }
    }

    public boolean grantKeys(UUID player, String dungeon, int amount) {
        try {
            store.addKeys(player, dungeon.toLowerCase(Locale.ROOT), amount);
            return true;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not give keys: " + e.getMessage());
            return false;
        }
    }

    /** Why a player may not enter now, as a message key plus a value to show; empty when they may. */
    public Optional<String> lockedReason(Player p, DungeonDefinition d) {
        if (!p.hasPermission("nexusdungeons.enter." + d.id())) {
            return Optional.of("no-permission");
        }
        if (d.lockout().type() != DungeonDefinition.LockoutType.NONE) {
            try {
                String window = LockoutWindow.key(d.lockout().type(), clock.getAsLong());
                if (store.clearsIn(p.getUniqueId(), d.id(), window) >= d.lockout().clears()) {
                    return Optional.of("locked");
                }
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Could not read a lockout: " + e.getMessage());
            }
        }
        return Optional.empty();
    }

    // ------------------------------------------------------------------ lobby and ready check

    /**
     * Opens the lobby of a dungeon for the player's party (or for the player alone). Everyone is asked to confirm; a solo player starts at
     * once.
     */
    public StartResult create(Player leader, String dungeonId, String difficultyId) {
        DungeonDefinition d = defs.get(dungeonId.toLowerCase(Locale.ROOT));
        if (d == null) {
            return new StartResult(Status.UNKNOWN, dungeonId);
        }
        DungeonDefinition.Difficulty diff = d.difficulty(difficultyId);
        if (diff == null) {
            return new StartResult(Status.NO_DIFFICULTY, String.valueOf(difficultyId));
        }
        if (!leader.hasPermission("nexusdungeons.create")) {
            return new StartResult(Status.NO_PERMISSION, "");
        }
        PartyView party = partyLookup.apply(leader.getUniqueId());
        Map<UUID, String> members = new LinkedHashMap<>();
        if (party != null) {
            if (!party.leader().equals(leader.getUniqueId())) {
                return new StartResult(Status.NOT_LEADER, "");
            }
            for (UUID member : party.members()) {
                Player online = Bukkit.getPlayer(member);
                if (online != null) {
                    members.put(member, online.getName());
                }
            }
        } else {
            members.put(leader.getUniqueId(), leader.getName());
        }
        if (members.size() < d.minParty()) {
            return new StartResult(Status.TOO_FEW, String.valueOf(d.minParty()));
        }
        if (members.size() > d.maxParty()) {
            return new StartResult(Status.TOO_MANY, String.valueOf(d.maxParty()));
        }
        for (UUID id : members.keySet()) {
            if (runOf.containsKey(id) || checks.containsKey(id)) {
                return new StartResult(Status.BUSY, members.get(id));
            }
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                Optional<String> why = lockedReason(p, d);
                if (why.isPresent()) {
                    return new StartResult(why.get().equals("locked") ? Status.LOCKED : Status.NOT_ENTITLED, p.getName());
                }
                if (d.keys() > 0 && keys(id, d.id()) < d.keys()) {
                    return new StartResult(Status.NO_KEYS, p.getName());
                }
            }
        }
        if (runs.size() >= settings.maxRuns()) {
            return new StartResult(Status.LIMIT, String.valueOf(settings.maxRuns()));
        }
        if (!problems(d).isEmpty()) {
            return new StartResult(Status.BROKEN, problems(d).getFirst());
        }
        ReadyCheck check = new ReadyCheck(d, diff, leader.getUniqueId(), members, clock.getAsLong() + d.readySeconds() * 1000L);
        members.keySet().forEach(id -> checks.put(id, check));
        if (members.size() == 1) {
            launch(check);
            return new StartResult(Status.OK, "");
        }
        Placeholders ph = Placeholders.create().parsed("dungeon", d.display()).parsed("difficulty", diff.display()).add("leader", leader.getName());
        for (UUID id : members.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && !id.equals(leader.getUniqueId())) {
                messages.send(p, "ready.invited", ph);
            }
        }
        return new StartResult(Status.OK, "");
    }

    /** Things that make a dungeon unusable (missing templates, a room without doorways). Empty when it can run. */
    public List<String> problems(DungeonDefinition d) {
        List<String> out = new ArrayList<>();
        if (!instanceTemplates.test(d.instanceTemplate())) {
            out.add("NexusInstances has no template '" + d.instanceTemplate() + "' (add it to its templates.yml)");
        }
        TemplateLibrary lib = structures.templates();
        List<String> ids = new ArrayList<>(List.of(d.entrance(), d.bossRoom()));
        d.pool().forEach(w -> ids.add(w.template()));
        for (String id : ids) {
            TemplateLibrary.Loaded l = lib.get(id);
            if (l == null) {
                out.add("template '" + id + "' does not exist in NexusStructures");
            } else if (l.meta().connectors().isEmpty()) {
                out.add("template '" + id + "' has no connectors");
            }
        }
        if (!d.boss().isBlank() && bosses.definition(d.boss()).isEmpty()) {
            out.add("boss '" + d.boss() + "' is not defined in NexusBosses");
        }
        if (d.boss().isBlank()) {
            out.add("the dungeon names no boss");
        }
        for (var e : d.roomSettings().entrySet()) {
            for (DungeonDefinition.MobSpawn m : e.getValue().mobs()) {
                if (mobs.definition(m.mob()).isEmpty()) {
                    out.add("mob '" + m.mob() + "' of room " + e.getKey() + " is not defined in NexusMobs");
                }
            }
        }
        return out;
    }

    public void ready(Player p, boolean value) {
        ReadyCheck c = checks.get(p.getUniqueId());
        if (c == null) {
            messages.send(p, "ready.none");
            return;
        }
        c.set(p.getUniqueId(), value);
        notifyCheck(c, value ? "ready.is-ready" : "ready.not-ready", p.getName());
        if (c.allReady()) {
            launch(c);
        }
    }

    /** The leader cancels the lobby. */
    public boolean cancelCheck(Player leader) {
        ReadyCheck c = checks.get(leader.getUniqueId());
        if (c == null || !c.leader().equals(leader.getUniqueId())) {
            return false;
        }
        dropCheck(c);
        notifyCheck(c, "ready.cancelled", leader.getName());
        return true;
    }

    private void dropCheck(ReadyCheck c) {
        c.members().keySet().forEach(id -> checks.remove(id, c));
    }

    private void notifyCheck(ReadyCheck c, String key, String who) {
        Placeholders ph = Placeholders.create().parsed("dungeon", c.definition().display()).add("player", who)
                .add("ready", c.readyCount()).add("total", c.members().size());
        for (UUID id : c.members().keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                messages.send(p, key, ph);
            }
        }
    }

    /** Called about once a second: lets lobbies that nobody answered expire. */
    public void expireChecks() {
        long now = clock.getAsLong();
        for (ReadyCheck c : new ArrayList<>(new java.util.HashSet<>(checks.values()))) {
            if (now >= c.expiresAt()) {
                dropCheck(c);
                notifyCheck(c, "ready.expired", "");
            }
        }
    }

    // ------------------------------------------------------------------ starting a run

    private void launch(ReadyCheck check) {
        dropCheck(check);
        DungeonDefinition d = check.definition();
        List<UUID> ids = new ArrayList<>(check.members().keySet());
        for (UUID id : ids) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || runOf.containsKey(id)) {
                notifyMembers(ids, "start.member-gone", Placeholders.of("player", check.members().get(id)));
                return;
            }
            Optional<String> why = lockedReason(p, d);
            if (why.isPresent()) {
                notifyMembers(ids, why.get().equals("locked") ? "start.locked" : "no-permission", Placeholders.of("player", p.getName()));
                return;
            }
        }
        if (runs.size() >= settings.maxRuns()) {
            notifyMembers(ids, "start.limit", Placeholders.of("max", settings.maxRuns()));
            return;
        }
        long now = clock.getAsLong();
        String runId = UUID.randomUUID().toString();
        long seed = random.nextLong();
        DungeonRun run = new DungeonRun(runId, d, check.difficulty(), seed, check.leader(), now);
        for (UUID id : ids) {
            run.members.put(id, new DungeonRun.Member(id, check.members().get(id), check.difficulty().lives()));
            runOf.put(id, runId);
        }
        runs.put(runId, run);
        notifyMembers(ids, "start.preparing", Placeholders.create().parsed("dungeon", d.display()));
        DungeonStore.RunRow row = new DungeonStore.RunRow(runId, d.id(), check.difficulty().id(), serverId, check.leader(), ids, DungeonStore.PREPARING, "", seed, now, 0, 0, Map.of());
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Optional<UUID> lacking;
            try {
                lacking = store.beginRun(row, d.keys());
            } catch (SQLException e) {
                plugin.getLogger().log(Level.SEVERE, "Could not start run " + runId + ": " + e.getMessage(), e);
                Bukkit.getScheduler().runTask(plugin, () -> dropRun(run, "database"));
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (lacking.isPresent()) {
                    notifyMembers(ids, "start.no-key", Placeholders.of("player", run.members.get(lacking.get()).name));
                    dropRun(run, "keys");
                } else {
                    createInstance(run);
                }
            });
        });
    }

    private void notifyMembers(Iterable<UUID> ids, String key, Placeholders ph) {
        for (UUID id : ids) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                messages.send(p, key, ph);
            }
        }
    }

    /** Forgets a run that never started (nothing was spent, or it was refunded). */
    private void dropRun(DungeonRun run, String reason) {
        run.members.keySet().forEach(id -> runOf.remove(id, run.id));
        runs.remove(run.id);
        run.phase = DungeonRun.Phase.ENDING;
        plugin.getLogger().fine("Run " + run.id + " dropped before it started: " + reason);
    }

    private void createInstance(DungeonRun run) {
        List<UUID> ids = new ArrayList<>(run.members.keySet());
        instances.create(run.def.instanceTemplate(), run.leader, ids).whenComplete((result, error) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (error != null || result == null || !result.ok()) {
                abort(run, "instance: " + (result == null ? String.valueOf(error) : result.status() + " " + result.detail()));
                return;
            }
            run.instance = result.instance();
            run.world = run.instance.world();
            if (run.world == null) {
                abort(run, "the instance has no world");
                return;
            }
            buildLayout(run);
        }));
    }

    private DungeonLayout.Shapes shapes() {
        TemplateLibrary lib = structures.templates();
        return id -> {
            TemplateLibrary.Loaded l = lib.get(id);
            return l == null ? null : new DungeonLayout.RoomShape(id, l.template().sizeX(), l.template().sizeY(), l.template().sizeZ(), l.meta().connectors());
        };
    }

    private void buildLayout(DungeonRun run) {
        DungeonDefinition d = run.def;
        int rooms = d.minRooms() + (d.maxRooms() > d.minRooms() ? new Random(run.seed).nextInt(d.maxRooms() - d.minRooms() + 1) : 0);
        rooms = Math.max(0, rooms + run.difficulty.rooms());
        Optional<DungeonLayout.Plan> plan = Optional.empty();
        // a different seed offset when the first arrangement does not fit: the run keeps its own seed for everything else
        for (int attempt = 0; attempt < 6 && plan.isEmpty(); attempt++) {
            plan = DungeonLayout.generate(new DungeonLayout.Spec(d.entrance(), d.bossRoom(), d.pool(), rooms, run.seed + attempt * 7919L), shapes());
        }
        if (plan.isEmpty()) {
            abort(run, "no layout fits");
            return;
        }
        run.plan = plan.get();
        run.originX = 0;
        run.originY = 64;
        run.originZ = 0;
        for (int i = 0; i < run.plan.rooms().size(); i++) {
            DungeonLayout.RoomPlan r = run.plan.rooms().get(i);
            boolean boss = i == run.plan.rooms().size() - 1;
            run.rooms.add(new DungeonRun.RoomState(r, boss ? DungeonDefinition.RoomSettings.PLAIN : d.settingsOf(r.template()), boss));
        }
        placeNext(run);
    }

    private void placeNext(DungeonRun run) {
        if (run.phase == DungeonRun.Phase.ENDING) {
            return;
        }
        if (run.placeIndex >= run.plan.rooms().size()) {
            finishPrepare(run);
            return;
        }
        DungeonLayout.RoomPlan r = run.plan.rooms().get(run.placeIndex);
        Location at = new Location(run.world, run.originX + r.ox(), run.originY + r.oy(), run.originZ + r.oz());
        structures.place(r.template(), at, new PlaceOptions(r.rotation(), 0, false, true, "dungeon", null, false)).whenComplete((res, err) ->
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (err != null || res == null || !res.ok()) {
                        abort(run, "room " + r.template() + ": " + (res == null ? String.valueOf(err) : res.status() + " " + res.detail()));
                        return;
                    }
                    run.placements.add(res.placementId());
                    run.placeIndex++;
                    placeNext(run);
                }));
    }

    private Location worldOf(DungeonRun run, DungeonLayout.Port p) {
        return new Location(run.world, run.originX + p.x(), run.originY + p.y(), run.originZ + p.z());
    }

    private void finishPrepare(DungeonRun run) {
        TemplateLibrary lib = structures.templates();
        for (int i = 0; i < run.rooms.size(); i++) {
            DungeonRun.RoomState rs = run.rooms.get(i);
            DungeonLayout.RoomPlan r = rs.plan;
            TemplateLibrary.Loaded l = lib.get(r.template());
            Template t = l.template();
            Transform tf = new Transform(r.rotation(), false, false, t.sizeX(), t.sizeZ());
            List<int[]> doorways = new ArrayList<>();
            l.meta().connectors().forEach(c -> doorways.add(new int[]{c.x(), c.y(), c.z()}));
            double cx = t.sizeX() / 2.0;
            double cz = t.sizeZ() / 2.0;
            List<RoomCells.Cell> cells = new ArrayList<>(RoomCells.spawnCells(t, doorways, 2));
            cells.sort(java.util.Comparator.comparingDouble((RoomCells.Cell c) -> (c.x() - cx) * (c.x() - cx) + (c.z() - cz) * (c.z() - cz))
                    .thenComparingInt(RoomCells.Cell::x).thenComparingInt(RoomCells.Cell::z));
            for (RoomCells.Cell c : cells) {
                rs.cells.add(new Location(run.world, run.originX + r.ox() + tf.x(c.x(), c.z()) + 0.5, run.originY + r.oy() + c.y(), run.originZ + r.oz() + tf.z(c.x(), c.z()) + 0.5));
            }
            if (i == 0) {
                rs.checkpoint = rs.cells.isEmpty() ? new Location(run.world, run.originX + r.ox() + r.width() / 2.0, run.originY + r.oy() + 1, run.originZ + r.oz() + r.depth() / 2.0) : rs.cells.getFirst();
            } else {
                DungeonLayout.Door in = run.plan.doors().get(i - 1);
                DungeonLayout.Port entry = in.b();
                rs.checkpoint = new Location(run.world, run.originX + entry.x() - entry.dx() * 2 + 0.5, run.originY + entry.y(), run.originZ + entry.z() - entry.dz() * 2 + 0.5);
            }
        }
        for (DungeonLayout.Port seal : run.plan.seals()) {
            fill(run, seal, run.def.seal());
        }
        for (DungeonLayout.Door door : run.plan.doors()) {
            setDoor(run, door, false);
        }
        boolean activated;
        try {
            activated = store.activate(run.id, run.instance.id());
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not mark run " + run.id + " active: " + e.getMessage(), e);
            abort(run, "database");
            return;
        }
        if (!activated) {
            abort(run, "the run was ended elsewhere");
            return;
        }
        run.phase = DungeonRun.Phase.ACTIVE;
        run.startedAt = clock.getAsLong();
        run.endsAt = run.def.timeLimitMinutes() > 0 ? run.startedAt + run.def.timeLimitMinutes() * 60_000L : 0;
        Location start = run.rooms.getFirst().checkpoint;
        for (DungeonRun.Member m : run.members.values()) {
            Player p = Bukkit.getPlayer(m.id);
            if (p == null) {
                m.offlineSince = clock.getAsLong();
                continue;
            }
            InstanceManager.EnterResult er = instances.enter(p, run.instance);
            if (er != InstanceManager.EnterResult.OK) {
                m.left = true;
                runOf.remove(m.id, run.id);
                continue;
            }
            p.teleport(start);
            messages.send(p, "start.entered", Placeholders.create().parsed("dungeon", run.def.display()).parsed("difficulty", run.difficulty.display()).add("lives", m.lives));
        }
        run.rooms.getFirst().active = true;
        run.rooms.getFirst().startedAt = run.startedAt;
        clearRoom(run, 0);
        Bukkit.getPluginManager().callEvent(new DungeonStartedEvent(run));
    }

    // ------------------------------------------------------------------ blocks: doors, seals, switches, chests

    private void fill(DungeonRun run, DungeonLayout.Port p, Material material) {
        for (int h = 0; h < run.def.doorHeight(); h++) {
            Block b = run.world.getBlockAt(run.originX + p.x(), run.originY + p.y() + h, run.originZ + p.z());
            b.setType(material, false);
        }
    }

    private void setDoor(DungeonRun run, DungeonLayout.Door door, boolean open) {
        Material m = open ? Material.AIR : run.def.door();
        fill(run, door.a(), m);
        fill(run, door.b(), m);
        if (open) {
            Location at = worldOf(run, door.a());
            run.world.playSound(at, Sound.BLOCK_IRON_DOOR_OPEN, 1f, 0.8f);
        }
    }

    private void placeSwitches(DungeonRun run, DungeonRun.RoomState room, int index) {
        List<Location> cells = new ArrayList<>(room.cells);
        Collections.shuffle(cells, new Random(run.seed + index * 31L));
        for (int i = 0; i < Math.min(room.settings.switches(), cells.size()); i++) {
            Location at = cells.get(i);
            Block b = at.getBlock();
            BlockData data = Bukkit.createBlockData(Material.POLISHED_BLACKSTONE_BUTTON);
            if (data instanceof Switch sw) {
                sw.setAttachedFace(FaceAttachable.AttachedFace.FLOOR);
            }
            b.setBlockData(data, false);
            String key = key(b.getLocation());
            room.switches.put(key, b.getLocation());
            switches.put(key, run.id + ":" + index);
        }
        room.switchesSince = clock.getAsLong();
    }

    private static String key(Location l) {
        return l.getWorld().getName() + ":" + l.getBlockX() + ":" + l.getBlockY() + ":" + l.getBlockZ();
    }

    private void clearBlocks(DungeonRun run) {
        for (DungeonRun.RoomState r : run.rooms) {
            r.switches.keySet().forEach(switches::remove);
            if (r.chest != null) {
                chests.remove(key(r.chest));
            }
        }
    }

    // ------------------------------------------------------------------ the tick

    /** About every half second: objectives, time limit, absent players, bars. One broken run never stops the others. */
    public void tick() {
        long now = clock.getAsLong();
        for (DungeonRun run : new ArrayList<>(runs.values())) {
            try {
                tickRun(run, now);
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Dungeon run " + run.id + " failed during its tick: " + e, e);
            }
        }
    }

    private void tickRun(DungeonRun run, long now) {
        if (run.phase == DungeonRun.Phase.PREPARING) {
            if (now - run.createdAt > settings.prepareTimeoutSeconds() * 1000L) {
                abort(run, "preparing took too long");
            }
            return;
        }
        if (run.phase == DungeonRun.Phase.ENDING) {
            if (now >= run.endsAt) {
                closeRun(run);
            }
            return;
        }
        if (run.endsAt > 0 && now >= run.endsAt) {
            fail(run, "time");
            return;
        }
        for (DungeonRun.Member m : run.members.values()) {
            if (m.left) {
                continue;
            }
            Player p = Bukkit.getPlayer(m.id);
            if (p == null) {
                if (m.offlineSince == 0) {
                    m.offlineSince = now;
                } else if (now - m.offlineSince > run.def.rejoinSeconds() * 1000L) {
                    leaveRun(run, m, "offline");
                }
            } else {
                m.offlineSince = 0;
                if (!p.getWorld().equals(run.world)) {
                    leaveRun(run, m, "outside");
                }
            }
        }
        if (run.phase != DungeonRun.Phase.ACTIVE) {
            return;
        }
        if (run.participants().isEmpty() || run.everyoneDown()) {
            fail(run, run.participants().isEmpty() ? "abandoned" : "wiped");
            return;
        }
        updateBar(run, now);
        while (run.current < run.rooms.size() && run.rooms.get(run.current).cleared) {
            run.current++;
        }
        if (run.current >= run.rooms.size()) {
            return;
        }
        DungeonRun.RoomState room = run.rooms.get(run.current);
        if (!room.active) {
            for (DungeonRun.Member m : run.members.values()) {
                Player p = Bukkit.getPlayer(m.id);
                if (p != null && !m.left && !m.fallen && room.plan.contains(p.getLocation().getX() - run.originX, p.getLocation().getY() - run.originY, p.getLocation().getZ() - run.originZ)) {
                    activate(run, run.current, room);
                    break;
                }
            }
            return;
        }
        roomTick(run, run.current, room, now);
    }

    private void roomTick(DungeonRun run, int index, DungeonRun.RoomState room, long now) {
        DungeonDefinition.RoomSettings s = room.settings;
        room.mobs.removeIf(id -> {
            Entity e = Bukkit.getEntity(id);
            return e == null || !e.isValid() || e.isDead();
        });
        if (room.boss) {
            return; // the boss kill event ends this room
        }
        switch (s.objective()) {
            case CLEAR -> {
                if (room.mobs.isEmpty()) {
                    clearRoom(run, index);
                }
            }
            case KEY -> {
                Entity keeper = room.keeper == null ? null : Bukkit.getEntity(room.keeper);
                if (keeper == null || !keeper.isValid() || keeper.isDead()) {
                    removeMobs(room);
                    clearRoom(run, index);
                }
            }
            case TIMER -> {
                long elapsed = (now - room.startedAt) / 1000;
                if (s.waveSeconds() > 0 && elapsed < s.seconds() && now >= room.nextWave) {
                    room.nextWave = now + s.waveSeconds() * 1000L;
                    spawnMobs(run, room, index);
                }
                if (elapsed >= s.seconds()) {
                    removeMobs(room);
                    clearRoom(run, index);
                }
            }
            case SWITCHES -> {
                if (room.pressed.size() >= room.switches.size() && !room.switches.isEmpty()) {
                    clearRoom(run, index);
                } else if (s.seconds() > 0 && !room.pressed.isEmpty() && now - room.switchesSince > s.seconds() * 1000L) {
                    room.pressed.clear();
                    room.switchesSince = now;
                    tellRun(run, "room.switches-reset", Placeholders.of("n", index + 1));
                } else {
                    for (Location l : room.switches.values()) {
                        if (!room.pressed.contains(key(l))) {
                            l.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, l.clone().add(0.5, 0.4, 0.5), 2, 0.15, 0.2, 0.15, 0);
                        }
                    }
                }
            }
            case NONE -> clearRoom(run, index);
        }
    }

    private void removeMobs(DungeonRun.RoomState room) {
        for (UUID id : room.mobs) {
            Entity e = Bukkit.getEntity(id);
            if (e != null) {
                e.remove();
            }
        }
        room.mobs.clear();
    }

    private void activate(DungeonRun run, int index, DungeonRun.RoomState room) {
        room.active = true;
        room.startedAt = clock.getAsLong();
        room.nextWave = room.startedAt + Math.max(1, room.settings.waveSeconds()) * 1000L;
        if (room.boss) {
            spawnBoss(run, room);
            tellRun(run, "room.boss", Placeholders.create().parsed("boss", bosses.definition(run.def.boss()).map(b -> b.display()).orElse(run.def.boss())));
            return;
        }
        switch (room.settings.objective()) {
            case CLEAR, KEY, TIMER -> spawnMobs(run, room, index);
            case SWITCHES -> placeSwitches(run, room, index);
            case NONE -> {
            }
        }
        tellRun(run, "room.entered", Placeholders.create().add("n", index + 1).add("total", run.rooms.size()).add("goal", messages.text("objective." + room.settings.objective().name(), "", null)));
    }

    private double partyScale(DungeonRun run) {
        long present = run.participants().size();
        return 1.0 + settings.scalePerExtraPlayer() * Math.max(0, present - 1);
    }

    private void spawnMobs(DungeonRun run, DungeonRun.RoomState room, int index) {
        Random r = new Random(run.seed * 31 + index * 17L + room.wavesSpawned++);
        List<Location> cells = new ArrayList<>(room.cells);
        Collections.shuffle(cells, r);
        int used = 0;
        for (DungeonDefinition.MobSpawn ms : room.settings.mobs()) {
            int count = Math.max(1, (int) Math.round(ms.count() * run.difficulty.mobs() * partyScale(run)));
            for (int i = 0; i < count; i++) {
                if (cells.isEmpty()) {
                    return;
                }
                Location at = cells.get(used++ % cells.size());
                MobService.SpawnResult res = mobs.spawn(ms.mob(), at, TrackedMob.Source.API, null);
                if (!res.ok()) {
                    plugin.getLogger().warning("Run " + run.id + ": NexusMobs refused " + ms.mob() + " in room " + (index + 1) + " (" + res.status() + ")");
                    continue;
                }
                scale(res.entity(), run.difficulty.health(), run.difficulty.damage());
                room.mobs.add(res.entity().getUniqueId());
                if (room.settings.objective() == DungeonDefinition.Objective.KEY && room.keeper == null && ms.mob().equals(room.settings.keeper())) {
                    room.keeper = res.entity().getUniqueId();
                    res.entity().setGlowing(true);
                }
            }
        }
        if (room.settings.objective() == DungeonDefinition.Objective.KEY && room.keeper == null) {
            // the keeper is spawned on its own so a room cannot be left without one
            MobService.SpawnResult res = mobs.spawn(room.settings.keeper(), cells.isEmpty() ? room.checkpoint : cells.getFirst(), TrackedMob.Source.API, null);
            if (res.ok()) {
                scale(res.entity(), run.difficulty.health(), run.difficulty.damage());
                room.keeper = res.entity().getUniqueId();
                res.entity().setGlowing(true);
                room.mobs.add(room.keeper);
            }
        }
    }

    private static void scale(LivingEntity e, double health, double damage) {
        AttributeInstance max = e.getAttribute(Attribute.MAX_HEALTH);
        if (max != null && health != 1.0) {
            max.setBaseValue(max.getBaseValue() * health);
            e.setHealth(max.getValue());
        }
        AttributeInstance dmg = e.getAttribute(Attribute.ATTACK_DAMAGE);
        if (dmg != null && damage != 1.0) {
            dmg.setBaseValue(dmg.getBaseValue() * damage);
        }
    }

    private void spawnBoss(DungeonRun run, DungeonRun.RoomState room) {
        Location at = room.cells.isEmpty() ? room.checkpoint : room.cells.getFirst();
        BossService.SpawnResult r = bosses.spawn(run.def.boss(), at, run.id, run.difficulty.health() * partyScale(run), run.difficulty.damage());
        if (!r.ok()) {
            plugin.getLogger().warning("Could not spawn the boss of run " + run.id + ": " + r.status());
            fail(run, "boss");
        }
    }

    // ------------------------------------------------------------------ objectives met

    private void clearRoom(DungeonRun run, int index) {
        DungeonRun.RoomState room = run.rooms.get(index);
        if (room.cleared) {
            return;
        }
        room.cleared = true;
        room.active = true;
        if (index < run.plan.doors().size()) {
            setDoor(run, run.plan.doors().get(index), true);
        }
        if (!room.settings.chestTable().isBlank() && !room.cells.isEmpty()) {
            Location at = room.cells.get(room.cells.size() - 1).clone();
            at.getBlock().setType(Material.CHEST, false);
            room.chest = at.getBlock().getLocation();
            chests.put(key(room.chest), run.id + ":" + index);
        }
        if (room.boss || room.settings.objective() != DungeonDefinition.Objective.NONE) {
            tellRun(run, room.boss ? "room.boss-down" : "room.cleared", Placeholders.of("n", index + 1));
        }
        Bukkit.getPluginManager().callEvent(new DungeonRoomClearedEvent(run, index));
        if (room.boss) {
            complete(run);
        }
    }

    @EventHandler
    public void onMobKilled(MobKilledEvent event) {
        UUID id = event.entity().getUniqueId();
        for (DungeonRun run : runs.values()) {
            for (DungeonRun.RoomState room : run.rooms) {
                if (room.mobs.remove(id)) {
                    return;
                }
            }
        }
    }

    @EventHandler
    public void onBossKilled(BossKilledEvent event) {
        DungeonRun run = event.instanceKey() == null ? null : runs.get(event.instanceKey());
        if (run == null || run.phase != DungeonRun.Phase.ACTIVE) {
            return;
        }
        for (var e : event.ranking()) {
            if (e.damage() > 0) {
                run.bossDamage.put(e.player(), e.damage());
            }
        }
        DungeonRun.RoomState last = run.rooms.getLast();
        clearRoom(run, run.rooms.size() - 1);
        last.mobs.clear();
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null || event.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) {
            return;
        }
        Block b = event.getClickedBlock();
        String k = key(b.getLocation());
        String sw = switches.get(k);
        if (sw != null) {
            pressSwitch(event.getPlayer(), k, sw);
            return;
        }
        String chest = chests.get(k);
        if (chest != null) {
            event.setCancelled(true);
            openChest(event.getPlayer(), chest);
        }
    }

    private void pressSwitch(Player p, String key, String ref) {
        String[] f = ref.split(":");
        DungeonRun run = runs.get(f[0]);
        if (run == null || !run.members.containsKey(p.getUniqueId()) || run.members.get(p.getUniqueId()).fallen) {
            return;
        }
        DungeonRun.RoomState room = run.rooms.get(Integer.parseInt(f[1]));
        if (!room.cleared && room.pressed.add(key)) {
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 0.8f + 0.2f * room.pressed.size());
            tellRun(run, "room.switch", Placeholders.of("pressed", room.pressed.size(), "total", room.switches.size()));
        }
    }

    private void openChest(Player p, String ref) {
        String[] f = ref.split(":");
        DungeonRun run = runs.get(f[0]);
        if (run == null || !run.members.containsKey(p.getUniqueId()) || run.members.get(p.getUniqueId()).left) {
            return;
        }
        int index = Integer.parseInt(f[1]);
        String table = run.rooms.get(index).settings.chestTable();
        String kind = "chest:" + index;
        UUID id = p.getUniqueId();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean added;
            try {
                added = store.addClaim(run.id, id, kind, table);
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Chest claim of " + p.getName() + " failed: " + e.getMessage());
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                Player live = Bukkit.getPlayer(id);
                if (live == null) {
                    return;
                }
                if (!added) {
                    messages.send(live, "chest.already");
                    return;
                }
                live.playSound(live.getLocation(), Sound.BLOCK_CHEST_OPEN, 1f, 1f);
                deliver(new DungeonStore.Claim(run.id, id, kind, table, false));
            });
        });
    }

    // ------------------------------------------------------------------ deaths, lives, revives

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player p)) {
            return;
        }
        String id = runOf.get(p.getUniqueId());
        DungeonRun run = id == null ? null : runs.get(id);
        if (run == null || run.phase == DungeonRun.Phase.PREPARING || !p.getWorld().equals(run.world)) {
            return;
        }
        DungeonRun.Member m = run.members.get(p.getUniqueId());
        if (m == null || m.left) {
            return;
        }
        if (m.fallen || run.phase == DungeonRun.Phase.ENDING) {
            event.setCancelled(true);
            return;
        }
        if (clock.getAsLong() < m.protectedUntil) {
            event.setCancelled(true);
            return;
        }
        if (p.getHealth() - event.getFinalDamage() > 0) {
            return;
        }
        event.setCancelled(true);
        m.deaths++;
        m.lives--;
        Location where = run.rooms.get(Math.min(run.current, run.rooms.size() - 1)).checkpoint;
        if (m.lives > 0) {
            m.protectedUntil = clock.getAsLong() + settings.deathProtectionSeconds() * 1000L;
            p.setHealth(p.getAttribute(Attribute.MAX_HEALTH).getValue());
            p.setFireTicks(0);
            p.setFallDistance(0);
            p.teleport(where);
            messages.send(p, "death.lost-life", Placeholders.of("lives", m.lives));
            tellRunExcept(run, p.getUniqueId(), "death.mate-fell", Placeholders.of("player", p.getName(), "lives", m.lives));
        } else {
            m.lives = 0;
            m.fallen = true;
            p.setHealth(p.getAttribute(Attribute.MAX_HEALTH).getValue());
            p.setGameMode(GameMode.SPECTATOR);
            p.teleport(where);
            messages.send(p, "death.fallen");
            tellRunExcept(run, p.getUniqueId(), "death.mate-fallen", Placeholders.of("player", p.getName()));
        }
    }

    /** The revive item: a tagged stack that a living member spends to stand a fallen member up. */
    public ItemStack reviveItem(int amount) {
        ItemStack stack = new ItemStack(settings.reviveMaterial(), Math.max(1, amount));
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(TextFormatter.parse(settings.reviveName()));
        meta.lore(List.of(TextFormatter.parse("<gray>Stand a fallen party member up in a dungeon.")));
        meta.getPersistentDataContainer().set(reviveTag, PersistentDataType.BYTE, (byte) 1);
        stack.setItemMeta(meta);
        return stack;
    }

    private boolean isRevive(ItemStack s) {
        return s != null && s.hasItemMeta() && s.getItemMeta().getPersistentDataContainer().has(reviveTag, PersistentDataType.BYTE);
    }

    public enum ReviveResult { OK, NOT_IN_RUN, NO_TARGET, NOT_FALLEN, NO_ITEM, SELF }

    public ReviveResult revive(Player reviver, Player target) {
        DungeonRun run = runOf(reviver.getUniqueId()).orElse(null);
        if (run == null || run.phase != DungeonRun.Phase.ACTIVE) {
            return ReviveResult.NOT_IN_RUN;
        }
        if (target == null || !run.members.containsKey(target.getUniqueId())) {
            return ReviveResult.NO_TARGET;
        }
        if (target.equals(reviver)) {
            return ReviveResult.SELF;
        }
        DungeonRun.Member me = run.members.get(reviver.getUniqueId());
        DungeonRun.Member them = run.members.get(target.getUniqueId());
        if (me.fallen || them.left || !them.fallen) {
            return ReviveResult.NOT_FALLEN;
        }
        for (ItemStack s : reviver.getInventory().getContents()) {
            if (isRevive(s)) {
                s.setAmount(s.getAmount() - 1);
                them.fallen = false;
                them.lives = 1;
                them.protectedUntil = clock.getAsLong() + settings.deathProtectionSeconds() * 1000L;
                target.setGameMode(GameMode.SURVIVAL);
                target.teleport(reviver.getLocation());
                target.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 100, 1));
                messages.send(target, "death.revived", Placeholders.of("player", reviver.getName()));
                tellRun(run, "death.revived-all", Placeholders.of("player", target.getName(), "by", reviver.getName()));
                return ReviveResult.OK;
            }
        }
        return ReviveResult.NO_ITEM;
    }

    // ------------------------------------------------------------------ members leaving, joining, quitting

    /** A member leaves for good (command, grace over, left the world). */
    public void leaveRun(DungeonRun run, DungeonRun.Member m, String reason) {
        if (m.left) {
            return;
        }
        m.left = true;
        runOf.remove(m.id, run.id);
        if (run.instance != null) {
            run.instance.allowed().remove(m.id);
        }
        Player p = Bukkit.getPlayer(m.id);
        if (p != null) {
            if (p.getGameMode() == GameMode.SPECTATOR) {
                p.setGameMode(GameMode.SURVIVAL);
            }
            if (run.world != null && p.getWorld().equals(run.world)) {
                instances.leave(p);
            }
            if (run.bar != null) {
                run.bar.removePlayer(p);
            }
            messages.send(p, "leave." + (reason.equals("command") ? "you" : "removed"));
        }
        tellRunExcept(run, m.id, "leave.mate", Placeholders.of("player", m.name));
    }

    public boolean leave(Player p) {
        Optional<DungeonRun> run = runOf(p.getUniqueId());
        if (run.isEmpty()) {
            ReadyCheck c = checks.get(p.getUniqueId());
            if (c != null) {
                if (c.leader().equals(p.getUniqueId())) {
                    cancelCheck(p);
                } else {
                    c.members().keySet().forEach(id -> checks.remove(id, c));
                    // the lobby lives on for the others without this player: simplest is to cancel it
                    notifyCheck(c, "ready.cancelled", p.getName());
                }
                return true;
            }
            return false;
        }
        leaveRun(run.get(), run.get().members.get(p.getUniqueId()), "command");
        return true;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        ReadyCheck c = checks.get(id);
        if (c != null) {
            dropCheck(c);
            notifyCheck(c, "ready.cancelled", event.getPlayer().getName());
        }
        runOf(id).ifPresent(run -> {
            DungeonRun.Member m = run.members.get(id);
            if (m != null && !m.left) {
                m.offlineSince = clock.getAsLong();
            }
            if (run.bar != null) {
                run.bar.removePlayer(event.getPlayer());
            }
        });
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        runOf(p.getUniqueId()).ifPresent(run -> {
            DungeonRun.Member m = run.members.get(p.getUniqueId());
            if (m == null || m.left) {
                return;
            }
            m.offlineSince = 0;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!p.isOnline() || run.instance == null || run.world == null || run.phase == DungeonRun.Phase.PREPARING) {
                    return;
                }
                if (!p.getWorld().equals(run.world) && instances.enter(p, run.instance) == InstanceManager.EnterResult.OK) {
                    p.teleport(run.rooms.get(Math.min(run.current, run.rooms.size() - 1)).checkpoint);
                    if (m.fallen) {
                        p.setGameMode(GameMode.SPECTATOR);
                    }
                }
            }, 10L);
        });
        if (nexus != null) {
            deliverPending(p.getUniqueId());
        }
    }

    // ------------------------------------------------------------------ the bar

    private void updateBar(DungeonRun run, long now) {
        if (run.bar == null) {
            run.bar = Bukkit.createBossBar("", org.bukkit.boss.BarColor.PURPLE, org.bukkit.boss.BarStyle.SEGMENTED_10);
        }
        int cleared = (int) run.rooms.stream().filter(DungeonRun.RoomState::cleared).count();
        run.bar.setProgress(Math.max(0, Math.min(1, cleared / (double) run.rooms.size())));
        String time = run.endsAt > 0 ? " - " + nexus.time().formatMillis(Math.max(0, run.endsAt - now)) + " left" : "";
        run.bar.setTitle(run.def.display().replaceAll("<[^>]*>", "") + " - room " + Math.min(run.current + 1, run.rooms.size()) + "/" + run.rooms.size() + time);
        for (DungeonRun.Member m : run.members.values()) {
            Player p = Bukkit.getPlayer(m.id);
            if (p == null) {
                continue;
            }
            if (m.left) {
                run.bar.removePlayer(p);
            } else if (!run.bar.getPlayers().contains(p)) {
                run.bar.addPlayer(p);
            }
        }
    }

    private void tellRun(DungeonRun run, String key, Placeholders ph) {
        for (DungeonRun.Member m : run.members.values()) {
            Player p = Bukkit.getPlayer(m.id);
            if (p != null && !m.left) {
                messages.send(p, key, ph);
            }
        }
    }

    private void tellRunExcept(DungeonRun run, UUID except, String key, Placeholders ph) {
        for (DungeonRun.Member m : run.members.values()) {
            Player p = Bukkit.getPlayer(m.id);
            if (p != null && !m.left && !m.id.equals(except)) {
                messages.send(p, key, ph);
            }
        }
    }

    // ------------------------------------------------------------------ ending a run

    private void complete(DungeonRun run) {
        if (run.completed || run.phase != DungeonRun.Phase.ACTIVE) {
            return;
        }
        run.completed = true;
        run.phase = DungeonRun.Phase.ENDING;
        long now = clock.getAsLong();
        long duration = Math.max(0, now - run.startedAt);
        run.endsAt = now + run.def.endSeconds() * 1000L;
        Map<UUID, String> winners = new LinkedHashMap<>();
        run.participants().forEach(m -> winners.put(m.id, m.name));
        String window = LockoutWindow.key(run.def.lockout().type(), now);
        String table = run.def.rewards().table();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean ok;
            try {
                ok = store.complete(run.id, run.def.id(), run.difficulty.id(), now, duration, winners, window, table);
            } catch (SQLException e) {
                plugin.getLogger().log(Level.SEVERE, "Could not record the completion of run " + run.id + ": " + e.getMessage(), e);
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!ok) {
                    plugin.getLogger().warning("Run " + run.id + " was no longer active when it completed; nothing was paid.");
                    return;
                }
                completed++;
                tellRun(run, "end.completed", Placeholders.create().parsed("dungeon", run.def.display()).add("time", nexus.time().formatMillis(duration)));
                for (DungeonRun.Member m : run.participants()) {
                    Player p = Bukkit.getPlayer(m.id);
                    if (p != null) {
                        CustomProgress.fire(p, "dungeon.clear", 1, p.getLocation());
                        CustomProgress.fire(p, "dungeon.clear." + run.def.id(), 1, p.getLocation());
                        CustomProgress.fire(p, "dungeon.clear." + run.def.id() + "." + run.difficulty.id(), 1, p.getLocation());
                    }
                }
                if (settings.broadcastClears()) {
                    messages.broadcast("end.broadcast", Placeholders.create().parsed("dungeon", run.def.display()).add("players", String.join(", ", winners.values()))
                            .add("time", nexus.time().formatMillis(duration)));
                }
                deliverFinals(run, winners.keySet());
                Bukkit.getPluginManager().callEvent(new DungeonEndedEvent(run, DungeonStore.COMPLETED, duration));
            });
        });
        tellRun(run, "end.leaving", Placeholders.of("seconds", run.def.endSeconds()));
    }

    private void deliverFinals(DungeonRun run, Set<UUID> ids) {
        if (run.def.rewards().table().isBlank()) {
            return;
        }
        for (UUID id : ids) {
            deliver(new DungeonStore.Claim(run.id, id, "final", run.def.rewards().table(), false));
        }
    }

    /** Ends a run that did not succeed (time, wipe, everybody left). No refund: the run was played. */
    public void fail(DungeonRun run, String reason) {
        if (run.phase == DungeonRun.Phase.ENDING) {
            return;
        }
        run.phase = DungeonRun.Phase.ENDING;
        long now = clock.getAsLong();
        run.endsAt = now + run.def.endSeconds() * 1000L;
        run.endReason = reason;
        long duration = Math.max(0, now - run.startedAt);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                store.fail(run.id, now, duration);
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Could not record the failure of run " + run.id + ": " + e.getMessage());
            }
        });
        failed++;
        tellRun(run, "end.failed." + reason, Placeholders.create().parsed("dungeon", run.def.display()));
        Bukkit.getPluginManager().callEvent(new DungeonEndedEvent(run, DungeonStore.FAILED, duration));
        // a run that ends because nobody is left has nobody to wait for
        if (reason.equals("abandoned")) {
            run.endsAt = now;
        }
    }

    /** Ends a run that could not start or was interrupted, and gives the keys back (once, by the guarded transaction). */
    public void abort(DungeonRun run, String reason) {
        if (run.phase == DungeonRun.Phase.ENDING && run.endReason.equals("aborted")) {
            return;
        }
        plugin.getLogger().warning("Dungeon run " + run.id + " aborted: " + reason);
        run.phase = DungeonRun.Phase.ENDING;
        run.endReason = "aborted";
        run.endsAt = clock.getAsLong();
        long now = clock.getAsLong();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean back = false;
            try {
                back = store.abort(run.id, now);
            } catch (SQLException e) {
                plugin.getLogger().log(Level.SEVERE, "Could not abort run " + run.id + ": " + e.getMessage(), e);
            }
            boolean refundedNow = back;
            Bukkit.getScheduler().runTask(plugin, () -> {
                aborted++;
                if (refundedNow) {
                    refunded += run.def.keys() * run.members.size();
                }
                tellRun(run, refundedNow && run.def.keys() > 0 ? "end.aborted-refund" : "end.aborted", Placeholders.of("keys", run.def.keys()));
                Bukkit.getPluginManager().callEvent(new DungeonEndedEvent(run, DungeonStore.ABORTED, 0));
                closeRun(run);
            });
        });
    }

    private void closeRun(DungeonRun run) {
        if (runs.remove(run.id) == null) {
            return;
        }
        clearBlocks(run);
        if (run.bar != null) {
            run.bar.removeAll();
        }
        for (DungeonRun.Member m : run.members.values()) {
            runOf.remove(m.id, run.id);
            Player p = Bukkit.getPlayer(m.id);
            if (p != null && p.getGameMode() == GameMode.SPECTATOR) {
                p.setGameMode(GameMode.SURVIVAL);
            }
        }
        for (DungeonRun.RoomState r : run.rooms) {
            removeMobs(r);
        }
        if (run.world != null) {
            bosses.fight(run.def.boss() + "@" + run.id).ifPresent(f -> bosses.cancel(f.key(), 0));
        }
        if (run.instance != null) {
            if (run.world != null) {
                structures.forgetWorld(run.world.getName());
            }
            instances.closeNow(run.instance, "dungeon-" + run.endReason);
        }
    }

    /** Admin: moves the player to the entry of a room of the run they are in. */
    public boolean gotoRoom(Player p, int number) {
        DungeonRun run = runOf(p.getUniqueId()).orElse(null);
        if (run == null || run.phase != DungeonRun.Phase.ACTIVE || number < 1 || number > run.rooms.size()) {
            return false;
        }
        p.teleport(run.rooms.get(number - 1).checkpoint);
        return true;
    }

    /** Admin: ends a run now as aborted (keys back). */
    public boolean abortRun(String id) {
        DungeonRun run = runs.get(id);
        if (run == null) {
            return false;
        }
        abort(run, "ended by an admin");
        return true;
    }

    // ------------------------------------------------------------------ crash recovery

    /**
     * Run once at start: runs this server left unfinished (a crash or a kill) are ended as aborted and their keys returned. Each refund is
     * the guarded transaction, so running this twice, or on two servers sharing the database, changes nothing the second time.
     */
    public int recover() throws SQLException {
        int n = 0;
        long now = clock.getAsLong();
        for (DungeonStore.RunRow r : store.unfinishedOf(serverId)) {
            if (runs.containsKey(r.id())) {
                continue;
            }
            if (store.abort(r.id(), now)) {
                n++;
                aborted++;
                refunded += r.keysSpent().values().stream().mapToInt(Integer::intValue).sum();
                plugin.getLogger().warning("Dungeon run " + r.id() + " (" + r.dungeon() + ") was interrupted; the keys were returned.");
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ rewards

    private void deliverPending(UUID player) {
        Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, () -> {
            try {
                List<DungeonStore.Claim> pending = store.pendingOf(player);
                if (!pending.isEmpty()) {
                    Bukkit.getScheduler().runTask(plugin, () -> pending.forEach(this::deliver));
                }
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Could not look up pending dungeon rewards: " + e.getMessage());
            }
        }, 40L);
    }

    /** Gives one owed reward to an online player, once: whoever flips the row from open to done gives it. */
    public void deliver(DungeonStore.Claim claim) {
        Player p = Bukkit.getPlayer(claim.player());
        if (p == null || loot == null || claim.table().isBlank()) {
            return;
        }
        if (loot.table(claim.table()) == null) {
            plugin.getLogger().warning("Reward table '" + claim.table() + "' does not exist; the reward of " + p.getName() + " stays open.");
            return;
        }
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean mine;
            try {
                mine = store.markDone(claim.runId(), claim.player(), claim.kind());
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Could not claim a dungeon reward: " + e.getMessage());
                return;
            }
            if (!mine) {
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                try {
                    Player live = Bukkit.getPlayer(claim.player());
                    Player target = live != null ? live : p;
                    loot.give(target, loot.roll(claim.table(), loot.context(target)));
                    rewarded++;
                    messages.send(target, claim.kind().equals("final") ? "reward.final" : "reward.chest", Placeholders.of("table", claim.table()));
                } catch (RuntimeException e) {
                    plugin.getLogger().log(Level.WARNING, "Reward '" + claim.table() + "' failed, it will be tried again: " + e);
                    Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                        try {
                            store.reopen(claim.runId(), claim.player(), claim.kind());
                        } catch (SQLException ex) {
                            plugin.getLogger().log(Level.SEVERE, "Could not reopen the reward of run " + claim.runId() + ": " + ex.getMessage());
                        }
                    });
                }
            });
        });
    }

    private int rewarded;

    public int rewardsGiven() {
        return rewarded;
    }

    public void shutdown() {
        for (DungeonRun run : new ArrayList<>(runs.values())) {
            if (run.phase == DungeonRun.Phase.ACTIVE || run.phase == DungeonRun.Phase.PREPARING) {
                // a clean stop interrupts the run the same way a crash does: the keys go back
                try {
                    store.abort(run.id, clock.getAsLong());
                } catch (SQLException e) {
                    plugin.getLogger().log(Level.WARNING, "Could not abort run " + run.id + " at shutdown: " + e.getMessage());
                }
            }
            clearBlocks(run);
            if (run.bar != null) {
                run.bar.removeAll();
            }
        }
    }

    /** Registers a run that was built by hand, for tests of the rules that act on a running dungeon. */
    void adopt(DungeonRun run) {
        runs.put(run.id, run);
        run.members.keySet().forEach(id -> runOf.put(id, run.id));
    }

    Map<String, Object> debug() {
        Map<String, Object> m = new HashMap<>();
        m.put("runs", runs.size());
        return m;
    }
}
