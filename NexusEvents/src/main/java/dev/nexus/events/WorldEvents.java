package dev.nexus.events;

import dev.nexus.claims.ChunkPos;
import dev.nexus.claims.ClaimService;
import dev.nexus.claims.NexusClaims;
import dev.nexus.core.message.Placeholders;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * The events that happen in the world: finding blocks (supply drop, treasure hunt), King of the Hill and boss
 * invasions. Main thread only. Placed blocks are written to world-props.yml before anything else happens, so they are
 * taken away after a crash too.
 */
public final class WorldEvents implements Listener {

    private static final int ATTEMPTS = 25;

    /** What one running world event has in the world. */
    private static final class State {
        final EventDef def;
        Location centre;
        final Set<Block> targets = new LinkedHashSet<>();
        UUID boss;
        boolean ready;
        boolean ended;

        State(EventDef def) {
            this.def = def;
        }
    }

    private final NexusEvents plugin;
    private final Map<Long, State> states = new HashMap<>();
    private final Random random = new Random();
    private final File propsFile;
    private boolean cleanedLeftovers;
    /** Loads a chunk without stopping the server. Tests replace it: the mock server has no background loading. */
    java.util.function.BiFunction<World, int[], CompletableFuture<?>> chunkLoader = (world, chunk) -> world.getChunkAtAsync(chunk[0], chunk[1]);

    WorldEvents(NexusEvents plugin) {
        this.plugin = plugin;
        this.propsFile = new File(plugin.getDataFolder(), "world-props.yml");
    }

    /** False for a boss invasion without NexusBosses, so the schedule leaves it alone. */
    boolean available(EventDef d) {
        return d.arena() == null || d.arena().kind() != EventDef.Kind.BOSS_INVASION || spawner() != null;
    }

    private BossSpawner spawner() {
        return plugin.getServer().getServicesManager().load(BossSpawner.class);
    }

    void tick(long now) {
        if (!cleanedLeftovers) {
            cleanedLeftovers = true;
            removeLeftovers();
        }
        Map<Long, EventService.Live> running = new HashMap<>();
        for (EventService.Live l : plugin.service().running()) {
            if (l.def.arena() != null && l.endsAt > now) {
                running.put(l.runId, l);
            }
        }
        for (var it = states.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            if (!running.containsKey(entry.getKey())) {
                remove(entry.getKey(), entry.getValue());
                it.remove();
            }
        }
        for (EventService.Live l : running.values()) {
            if (l.done) {
                continue;
            }
            State s = states.get(l.runId);
            if (s == null) {
                begin(l);
            } else if (s.ready && s.def.arena().kind() == EventDef.Kind.KING_OF_THE_HILL) {
                hill(l, s);
            }
        }
    }

    /** Where a running event is, for the boss bar; null while it has no place yet. */
    Location where(EventService.Live l) {
        State s = states.get(l.runId);
        return s == null || !s.ready ? null : s.centre;
    }

    // ---- starting ----

    private void begin(EventService.Live l) {
        State s = new State(l.def);
        states.put(l.runId, s);
        EventDef.Arena a = l.def.arena();
        World world = plugin.getServer().getWorld(a.world());
        if (world == null) {
            fail(l, "world '" + a.world() + "' is not loaded");
            return;
        }
        Location spawn = world.getSpawnLocation();
        int margin = a.kind() == EventDef.Kind.KING_OF_THE_HILL ? a.zone() + 8 : 16;
        find(world, () -> around(spawn.getBlockX(), spawn.getBlockZ(), a.minRadius(), a.maxRadius()), margin, ATTEMPTS, ground -> {
            if (s.ended) {
                return;
            }
            if (ground == null) {
                fail(l, "no free place was found between " + a.minRadius() + " and " + a.maxRadius() + " blocks from spawn");
                return;
            }
            s.centre = ground.getLocation().add(0.5, 0, 0.5);
            switch (a.kind()) {
                case SUPPLY_DROP -> {
                    place(s, ground);
                    ready(l, s);
                }
                // a restarted hunt hides only what had not been found yet
                case TREASURE_HUNT -> hide(l, s, world, (int) Math.max(1, a.count() - l.total()), ATTEMPTS * 2);
                case KING_OF_THE_HILL -> ready(l, s);
                case BOSS_INVASION -> {
                    BossSpawner bosses = spawner();
                    s.boss = bosses == null ? null : bosses.spawn(a.boss(), s.centre, instance(l.runId));
                    if (s.boss == null) {
                        fail(l, "boss '" + a.boss() + "' could not be spawned (is NexusBosses running and the boss defined?)");
                    } else {
                        ready(l, s);
                    }
                }
            }
        });
    }

    private void hide(EventService.Live l, State s, World world, int left, int tries) {
        if (left == 0 || tries == 0) {
            if (s.targets.isEmpty()) {
                fail(l, "no place to hide the treasure was found");
            } else {
                ready(l, s);
            }
            return;
        }
        int spread = s.def.arena().spread();
        find(world, () -> around(s.centre.getBlockX(), s.centre.getBlockZ(), 0, spread), 1, 1, ground -> {
            if (s.ended) {
                return;
            }
            boolean fresh = ground != null && !s.targets.contains(ground);
            if (fresh) {
                place(s, ground);
            }
            hide(l, s, world, fresh ? left - 1 : left, tries - 1);
        });
    }

    private void ready(EventService.Live l, State s) {
        s.ready = true;
        announce("broadcast.world." + s.def.arena().kind().key(), s, null);
    }

    private void fail(EventService.Live l, String why) {
        plugin.getLogger().warning("Event " + l.def.id() + " was ended: " + why + ".");
        l.done = true;
    }

    private int[] around(int x, int z, int min, int max) {
        double angle = random.nextDouble() * Math.PI * 2;
        double distance = min + random.nextDouble() * Math.max(0, max - min);
        return new int[]{x + (int) Math.round(Math.cos(angle) * distance), z + (int) Math.round(Math.sin(angle) * distance)};
    }

    /** Gives {@code then} a free block on open ground outside claims and regions, or null when none was found. */
    private void find(World world, java.util.function.Supplier<int[]> pick, int margin, int tries, Consumer<Block> then) {
        if (tries == 0) {
            then.accept(null);
            return;
        }
        int[] at = pick.get();
        if (!world.getWorldBorder().isInside(new Location(world, at[0], 64, at[1])) || isProtected(world, at[0], at[1], margin)) {
            find(world, pick, margin, tries - 1, then);
            return;
        }
        CompletableFuture<?> loaded = world.isChunkLoaded(at[0] >> 4, at[1] >> 4) ? CompletableFuture.completedFuture(null)
                : chunkLoader.apply(world, new int[]{at[0] >> 4, at[1] >> 4});
        Runnable check = () -> {
            Block ground = world.getHighestBlockAt(at[0], at[1]);
            Block above = ground.getRelative(0, 1, 0);
            if (ground.getType().isSolid() && !Tag.LEAVES.isTagged(ground.getType()) && above.getType().isAir()) {
                then.accept(above);
            } else {
                find(world, pick, margin, tries - 1, then);
            }
        };
        if (loaded.isDone()) {
            check.run();
        } else {
            loaded.thenRun(() -> plugin.getServer().getScheduler().runTask(plugin, check));
        }
    }

    private boolean isProtected(World world, int x, int z, int margin) {
        if (plugin.nexus().regions().overlap(world, x - margin, z - margin, x + margin, z + margin) != null) {
            return true;
        }
        // the class is only touched when NexusClaims is running
        return plugin.getServer().getPluginManager().isPluginEnabled("NexusClaims") && claimed(world, x, z, margin);
    }

    private static boolean claimed(World world, int x, int z, int margin) {
        ClaimService claims = org.bukkit.plugin.java.JavaPlugin.getPlugin(NexusClaims.class).claims();
        for (int cx = (x - margin) >> 4; cx <= (x + margin) >> 4; cx++) {
            for (int cz = (z - margin) >> 4; cz <= (z + margin) >> 4; cz++) {
                ChunkPos pos = new ChunkPos(world.getName(), cx, cz);
                if (claims.claimAt(pos) != null || claims.externalOverlap(pos) != null) {
                    return true;
                }
            }
        }
        return false;
    }

    // ---- playing ----

    private void hill(EventService.Live l, State s) {
        int zone = s.def.arena().zone();
        List<Player> inside = new ArrayList<>();
        for (Player p : s.centre.getWorld().getPlayers()) {
            Location at = p.getLocation();
            double dx = at.getX() - s.centre.getX();
            double dz = at.getZ() - s.centre.getZ();
            if (plays(p) && !p.isDead() && dx * dx + dz * dz <= zone * zone && Math.abs(at.getY() - s.centre.getY()) <= zone) {
                inside.add(p);
            }
        }
        if (inside.size() == 1) {
            plugin.service().addScore(l, inside.getFirst(), 1);
        }
        for (Player p : inside) {
            p.sendActionBar(plugin.messages().get(inside.size() == 1 ? "hill.holding" : "hill.contested",
                    Placeholders.of("score", String.valueOf(l.scoreOf(p.getUniqueId()))), p));
        }
    }

    private static boolean plays(Player p) {
        return p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE;
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        Block block = e.getClickedBlock();
        if (block != null && owner(block) != null) {
            e.setCancelled(true);
            if (e.getHand() != EquipmentSlot.OFF_HAND) {
                claim(e.getPlayer(), block);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onBreak(BlockBreakEvent e) {
        if (owner(e.getBlock()) != null) {
            e.setCancelled(true);
            claim(e.getPlayer(), e.getBlock());
        }
    }

    private void claim(Player player, Block block) {
        Long run = owner(block);
        EventService.Live l = run == null ? null : plugin.service().running().stream().filter(r -> r.runId == run).findFirst().orElse(null);
        if (l == null || l.done || !plays(player)) {
            return;
        }
        State s = states.get(run);
        s.targets.remove(block);
        clear(block, s.def.arena().block());
        saveProps();
        plugin.service().addScore(l, player, 1);
        if (s.targets.isEmpty()) {
            l.done = true;
        }
        announce("broadcast.world.found", s, Placeholders.create().add("player", player.getName()).add("event", s.def.name())
                .add("left", String.valueOf(s.targets.size())));
    }

    private Long owner(Block block) {
        for (var e : states.entrySet()) {
            if (e.getValue().targets.contains(block)) {
                return e.getKey();
            }
        }
        return null;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        for (var entry : states.entrySet()) {
            if (!e.getEntity().getUniqueId().equals(entry.getValue().boss)) {
                continue;
            }
            Object by = e.getDamager() instanceof Projectile shot ? shot.getShooter() : e.getDamager();
            if (by instanceof Player p && plays(p) && e.getEntity() instanceof org.bukkit.entity.LivingEntity boss) {
                long dealt = Math.round(Math.min(e.getFinalDamage(), boss.getHealth()));
                plugin.service().running().stream().filter(l -> l.runId == entry.getKey() && !l.done)
                        .forEach(l -> plugin.service().addScore(l, p, dealt));
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(EntityDeathEvent e) {
        for (var entry : states.entrySet()) {
            if (e.getEntity().getUniqueId().equals(entry.getValue().boss)) {
                plugin.service().running().stream().filter(l -> l.runId == entry.getKey()).forEach(l -> l.done = true);
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> owner(b) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> owner(b) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPiston(BlockPistonExtendEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> owner(b) != null)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPiston(BlockPistonRetractEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> owner(b) != null)) {
            e.setCancelled(true);
        }
    }

    private void announce(String key, State s, Placeholders placeholders) {
        Placeholders ph = placeholders != null ? placeholders : Placeholders.create().add("event", s.def.name())
                .add("x", String.valueOf(s.centre.getBlockX())).add("y", String.valueOf(s.centre.getBlockY())).add("z", String.valueOf(s.centre.getBlockZ()))
                .add("world", s.centre.getWorld().getName()).add("left", String.valueOf(s.targets.size()));
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            plugin.messages().send(p, key, ph);
        }
        plugin.messages().send(plugin.getServer().getConsoleSender(), key, ph);
    }

    // ---- taking things away again ----

    private void place(State s, Block block) {
        s.targets.add(block);
        saveProps(); // written first: a crash right after still finds the block
        block.setType(s.def.arena().block(), false);
    }

    private static void clear(Block block, Material placed) {
        if (block.getType() == placed) {
            block.setType(Material.AIR, false);
        }
    }

    private void remove(long run, State s) {
        s.ended = true;
        for (Block block : s.targets) {
            clear(block, s.def.arena().block());
        }
        s.targets.clear();
        BossSpawner bosses = s.boss == null ? null : spawner();
        if (bosses != null) {
            bosses.remove(s.def.arena().boss(), instance(run));
        }
        saveProps();
    }

    /** Removes everything; running events get a new place when the plugin starts again. */
    void removeAll() {
        states.forEach(this::remove);
        states.clear();
        saveProps();
    }

    private static String instance(long run) {
        return "event" + run;
    }

    private void saveProps() {
        List<String> props = new ArrayList<>();
        for (State s : states.values()) {
            for (Block b : s.targets) {
                props.add(b.getWorld().getName() + ";" + b.getX() + ";" + b.getY() + ";" + b.getZ() + ";" + s.def.arena().block().name());
            }
        }
        YamlConfiguration yml = new YamlConfiguration();
        yml.set("blocks", props);
        try {
            yml.save(propsFile);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Could not write " + propsFile.getName(), e);
        }
    }

    private void removeLeftovers() {
        if (!propsFile.exists()) {
            return;
        }
        for (String line : YamlConfiguration.loadConfiguration(propsFile).getStringList("blocks")) {
            String[] part = line.split(";");
            World world = part.length == 5 ? plugin.getServer().getWorld(part[0]) : null;
            Material placed = part.length == 5 ? Material.matchMaterial(part[4]) : null;
            if (world != null && placed != null) {
                clear(world.getBlockAt(Integer.parseInt(part[1]), Integer.parseInt(part[2]), Integer.parseInt(part[3])), placed);
            }
        }
        saveProps();
    }
}
