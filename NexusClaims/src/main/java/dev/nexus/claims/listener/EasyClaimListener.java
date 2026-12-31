package dev.nexus.claims.listener;

import dev.nexus.claims.ChunkPos;
import dev.nexus.claims.Claim;
import dev.nexus.claims.ClaimResult;
import dev.nexus.claims.NexusClaims;
import dev.nexus.claims.command.ClaimCommands;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Statistic;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** The easy ways to claim: the claim tool, claiming while walking, and a hint for new players. Main thread only. */
public final class EasyClaimListener implements Listener {

    private static final long CONFIRM_MILLIS = 10_000L;

    private record Pending(ChunkPos pos, long until) {
    }

    private final NexusClaims plugin;
    private final NamespacedKey toolKey;
    private final Set<UUID> walking = new HashSet<>();
    private final Map<UUID, Pending> pending = new HashMap<>();

    public EasyClaimListener(NexusClaims plugin) {
        this.plugin = plugin;
        this.toolKey = new NamespacedKey(plugin, "claim_tool");
    }

    // ------------------------------------------------------------------ the tool

    public boolean isTool(ItemStack item) {
        return item != null && !item.getType().isAir() && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(toolKey, PersistentDataType.BYTE);
    }

    /** Hands the player a claim tool, unless they carry one already. */
    public void giveTool(Player player) {
        if (!plugin.settingsFile().getBoolean("tool.enabled", true)) {
            plugin.messages().send(player, "tool.disabled");
            return;
        }
        for (ItemStack item : player.getInventory().getContents()) {
            if (isTool(item)) {
                plugin.messages().send(player, "tool.already");
                return;
            }
        }
        Material material = Material.matchMaterial(plugin.settingsFile().getString("tool.item", "STICK"));
        ItemStack tool = ItemBuilder.of(material == null || !material.isItem() || material.isAir() ? Material.STICK : material)
                .name(plugin.messages().file().getString("tool.name", "<gold>Claim tool"), Placeholders.create())
                .lore(plugin.messages().file().getStringList("tool.lore"), Placeholders.create())
                .build();
        var meta = tool.getItemMeta();
        meta.getPersistentDataContainer().set(toolKey, PersistentDataType.BYTE, (byte) 1);
        tool.setItemMeta(meta);
        if (!player.getInventory().addItem(tool).isEmpty()) {
            plugin.messages().send(player, "tool.no-room");
            return;
        }
        plugin.messages().send(player, "tool.given");
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onUse(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || !isTool(event.getItem())
                || (event.getAction() != Action.RIGHT_CLICK_BLOCK && event.getAction() != Action.RIGHT_CLICK_AIR)) {
            return;
        }
        event.setCancelled(true); // the tool never does what its item would do
        Player player = event.getPlayer();
        if (!plugin.settingsFile().getBoolean("tool.enabled", true)) {
            plugin.messages().send(player, "tool.disabled");
            return;
        }
        if (!plugin.nexus().permissions().has(player, "nexusclaims.command.claim")) {
            plugin.nexus().coreMessages().send(player, "general.no-permission");
            return;
        }
        Block block = event.getClickedBlock();
        ChunkPos pos = ChunkPos.of(block == null ? player.getLocation() : block.getLocation());
        double cost = plugin.claims().settings().costPerChunk();
        if (cost > 0 && plugin.claims().claimAt(pos) == null && plugin.settingsFile().getBoolean("tool.confirm-when-paid", true)) {
            Pending before = pending.get(player.getUniqueId());
            if (before == null || !before.pos().equals(pos) || before.until() < System.currentTimeMillis()) {
                pending.put(player.getUniqueId(), new Pending(pos, System.currentTimeMillis() + CONFIRM_MILLIS));
                plugin.messages().send(player, "tool.confirm", Placeholders.of("price", plugin.nexus().economy().format(cost),
                        "x", pos.x() << 4, "z", pos.z() << 4));
                return;
            }
        }
        pending.remove(player.getUniqueId());
        ClaimCommands.claimChunk(plugin, player, pos);
    }

    /** While the tool is in hand: claim borders, and the outline of the free chunk underfoot. */
    public void drawForHolders() {
        if (!plugin.settingsFile().getBoolean("tool.enabled", true)) {
            return;
        }
        Particle free;
        try {
            free = Particle.valueOf(plugin.settingsFile().getString("tool.free-particle", "FLAME").toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            free = Particle.FLAME;
        }
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            if (!isTool(player.getInventory().getItemInMainHand())) {
                continue;
            }
            plugin.visualizer().draw(player);
            Location at = player.getLocation();
            if (plugin.claims().claimAt(at) == null) {
                plugin.visualizer().outline(player, ChunkPos.of(at), free);
            }
        }
    }

    // ------------------------------------------------------------------ claiming while walking

    public boolean isWalking(UUID player) {
        return walking.contains(player);
    }

    /** /claim auto: switches claiming while walking on or off. */
    public void toggleWalking(Player player) {
        if (walking.remove(player.getUniqueId())) {
            plugin.messages().send(player, "auto.switched-off");
            return;
        }
        if (!plugin.settingsFile().getBoolean("auto-claim.enabled", true)) {
            plugin.messages().send(player, "auto.disabled");
            return;
        }
        walking.add(player.getUniqueId());
        plugin.messages().send(player, "auto.switched-on", Placeholders.of("price",
                plugin.nexus().economy().format(plugin.claims().settings().costPerChunk())));
        // the chunk it is switched on in starts the area
        ChunkPos here = ChunkPos.of(player.getLocation());
        if (plugin.claims().claimAt(here) == null) {
            auto(player, here);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        Location from = event.getFrom();
        Location to = event.getTo();
        if (!walking.contains(player.getUniqueId()) || to.getWorld() == null
                || ((from.getBlockX() >> 4) == (to.getBlockX() >> 4) && (from.getBlockZ() >> 4) == (to.getBlockZ() >> 4))) {
            return;
        }
        ChunkPos pos = ChunkPos.of(to);
        // only grows what the player has, so wandering off doesn't scatter new claims behind them
        if (plugin.claims().claimAt(pos) == null && touchesOwn(player.getUniqueId(), pos)) {
            auto(player, pos);
        }
    }

    private boolean touchesOwn(UUID owner, ChunkPos pos) {
        for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            Claim near = plugin.claims().claimAt(pos.offset(d[0], d[1]));
            if (near != null && near.isOwnedBy(owner)) {
                return true;
            }
        }
        return false;
    }

    private void auto(Player player, ChunkPos pos) {
        if (!plugin.settingsFile().getBoolean("auto-claim.enabled", true)
                || !plugin.nexus().permissions().has(player, "nexusclaims.command.auto")) {
            walking.remove(player.getUniqueId());
            return;
        }
        ClaimResult result = plugin.claims().claim(player, pos);
        if (result.success()) {
            ClaimCommands.report(plugin, player, result, plugin.claims().claimAt(pos), Placeholders.create());
            double cost = plugin.claims().settings().costPerChunk();
            if (cost > 0) {
                plugin.messages().send(player, "claim.paid", Placeholders.of("cost", plugin.nexus().economy().format(cost)));
            }
            return;
        }
        // these won't get better by walking on; anything else only means this chunk can't be had
        if (result == ClaimResult.CHUNK_LIMIT || result == ClaimResult.CLAIM_LIMIT || result == ClaimResult.NOT_ENOUGH_MONEY
                || result == ClaimResult.ECONOMY_UNAVAILABLE) {
            walking.remove(player.getUniqueId());
            ClaimCommands.report(plugin, player, result, null, Placeholders.create());
            plugin.messages().send(player, "auto.switched-off");
        }
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent event) {
        if (walking.remove(event.getPlayer().getUniqueId())) {
            plugin.messages().send(event.getPlayer(), "auto.switched-off");
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        walking.remove(event.getPlayer().getUniqueId());
        pending.remove(event.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ new players

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> prompt(player),
                Math.max(1, plugin.settingsFile().getInt("starter.delay-seconds", 10)) * 20L);
    }

    /** Tells a new player without land how to claim. */
    void prompt(Player player) {
        if (!player.isOnline() || !plugin.settingsFile().getBoolean("starter.enabled", true)
                || !plugin.nexus().permissions().has(player, "nexusclaims.command.claim")
                || plugin.claims().settings().isWorldDisabled(player.getWorld().getName())
                || !plugin.claims().claimsOf(player.getUniqueId()).isEmpty()) {
            return;
        }
        long played = player.getStatistic(Statistic.PLAY_ONE_MINUTE) / (20L * 60);
        if (played < plugin.settingsFile().getInt("starter.max-playtime-minutes", 120)) {
            plugin.messages().send(player, "starter.prompt");
        }
    }
}
