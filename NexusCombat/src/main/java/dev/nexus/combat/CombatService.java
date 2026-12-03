package dev.nexus.combat;

import dev.nexus.combat.event.CombatTagEvent;
import dev.nexus.combat.event.CombatUntagEvent;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.player.NexusPlayer;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.ToLongFunction;

/**
 * Combat tags, PvP toggles and new-player protection. Main thread only. Other plugins can use
 * {@link #isTagged(UUID)} and {@link #canFight(Player, Player)}.
 */
public final class CombatService {

    public static final String DATA_NS = "combat";

    /** Why one player may not hurt another. */
    public enum Block { NONE, ATTACKER_PVP_OFF, VICTIM_PVP_OFF, ATTACKER_PROTECTED, VICTIM_PROTECTED }

    private final NexusCombat plugin;
    private final NexusAPI nexus;
    private CombatSettings settings;
    private final Map<UUID, Long> tags = new HashMap<>();
    private final Map<UUID, UUID> opponents = new HashMap<>();
    private final Map<UUID, BossBar> bars = new HashMap<>();
    /** Players with PvP turned off (/pvp off); loaded from NexusCore player data. */
    private final Map<UUID, Boolean> pvpOff = new HashMap<>();
    /** Players who ended their new-player protection early. */
    private final Map<UUID, Boolean> protectionEnded = new HashMap<>();
    private final Map<UUID, Long> lastToggle = new HashMap<>();
    private LongSupplier clock = System::currentTimeMillis;
    private ToLongFunction<Player> playtime;

    public CombatService(NexusCombat plugin, NexusAPI nexus, CombatSettings settings) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.settings = settings;
        this.playtime = p -> nexus.players().get(p).map(NexusPlayer::playtimeSeconds).orElse(Long.MAX_VALUE / 2);
    }

    void setPlaytime(ToLongFunction<Player> playtime) {
        this.playtime = playtime;
    }

    void setClock(LongSupplier clock) {
        this.clock = clock;
    }

    public void update(CombatSettings settings) {
        this.settings = settings;
    }

    public CombatSettings settings() {
        return settings;
    }

    // ---------------------------------------------------------------- tags

    public boolean isTagged(UUID uuid) {
        Long until = tags.get(uuid);
        return until != null && until > clock.getAsLong();
    }

    public long remainingMillis(UUID uuid) {
        Long until = tags.get(uuid);
        return until == null ? 0 : Math.max(0, until - clock.getAsLong());
    }

    public Optional<UUID> opponent(UUID uuid) {
        return Optional.ofNullable(opponents.get(uuid));
    }

    /** Tags (or re-tags) a player for {@code combat.tag-seconds}. Tells them when they weren't tagged before. */
    public void tag(Player player, Player opponent) {
        tag(player, opponent, settings.tagSeconds());
    }

    /**
     * Tags (or re-tags) a player for {@code seconds}; a shorter new tag never cuts an existing one. Fires
     * {@link CombatTagEvent}; returns false when the tag was skipped (bypass permission or a cancelled event).
     */
    public boolean tag(Player player, Player opponent, int seconds) {
        if (nexus.permissions().has(player, "nexuscombat.bypass.tag")) {
            return false;
        }
        boolean wasTagged = isTagged(player.getUniqueId());
        CombatTagEvent event = new CombatTagEvent(player, opponent, !wasTagged, seconds);
        plugin.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return false;
        }
        long until = clock.getAsLong() + event.seconds() * 1000L;
        tags.merge(player.getUniqueId(), until, (old, now) -> wasTagged ? Math.max(old, now) : now);
        if (opponent != null) {
            opponents.put(player.getUniqueId(), opponent.getUniqueId());
        }
        if (!wasTagged) {
            plugin.messages().send(player, "tag.tagged", Placeholders.of("seconds", event.seconds(),
                    "opponent", opponent == null ? plugin.messages().file().getString("format.monster", "a monster") : opponent.getName()));
            nexus.sounds().play(player, plugin.settingsFile().getString("sounds.tagged", "error"));
            if (settings.blockFlight() && player.isFlying() && !nexus.permissions().has(player, "nexuscombat.bypass.flight")) {
                player.setFlying(false);
                player.setAllowFlight(false);
            }
            if (settings.blockElytra() && player.isGliding()) {
                player.setGliding(false);
            }
        }
        return true;
    }

    /** Removes a tag; {@code notify} tells the player they are out of combat. */
    public void untag(Player player, boolean notify) {
        untag(player, notify, notify ? CombatUntagEvent.Reason.EXPIRED : CombatUntagEvent.Reason.PLUGIN);
    }

    /** Removes a tag and fires {@link CombatUntagEvent} when the player was tagged. */
    public void untag(Player player, boolean notify, CombatUntagEvent.Reason reason) {
        UUID id = player.getUniqueId();
        boolean was = tags.remove(id) != null;
        opponents.remove(id);
        BossBar bar = bars.remove(id);
        if (bar != null) {
            player.hideBossBar(bar);
        }
        if (was && notify) {
            plugin.messages().send(player, "tag.expired");
            nexus.sounds().play(player, plugin.settingsFile().getString("sounds.untagged", "success"));
        }
        if (was) {
            plugin.getServer().getPluginManager().callEvent(new CombatUntagEvent(player, reason));
        }
    }

    public void forget(UUID uuid) {
        tags.remove(uuid);
        opponents.remove(uuid);
        bars.remove(uuid);
        pvpOff.remove(uuid);
        protectionEnded.remove(uuid);
        lastToggle.remove(uuid);
    }

    /** Called every second: action bar / boss bar countdowns and expiry. */
    public void tick() {
        for (UUID id : Map.copyOf(tags).keySet()) {
            Player p = plugin.getServer().getPlayer(id);
            if (p == null) {
                tags.remove(id);
                continue;
            }
            long left = remainingMillis(id);
            if (left <= 0) {
                untag(p, true, CombatUntagEvent.Reason.EXPIRED);
                continue;
            }
            long seconds = (left + 999) / 1000;
            Placeholders ph = Placeholders.of("seconds", seconds);
            if (settings.actionbar()) {
                p.sendActionBar(plugin.messages().get("tag.actionbar", ph, p));
            }
            if (settings.bossbar()) {
                float progress = Math.max(0f, Math.min(1f, left / (Math.max(settings.tagSeconds(), settings.mobTagSeconds()) * 1000f)));
                BossBar bar = bars.get(id);
                if (bar == null) {
                    bar = BossBar.bossBar(plugin.messages().get("tag.bossbar", ph, p), progress,
                            settings.bossbarColor(), settings.bossbarOverlay());
                    bars.put(id, bar);
                    p.showBossBar(bar);
                } else {
                    bar.name(plugin.messages().get("tag.bossbar", ph, p));
                    bar.progress(progress);
                    bar.color(settings.bossbarColor());
                    bar.overlay(settings.bossbarOverlay());
                }
            }
        }
    }

    // ---------------------------------------------------------------- pvp toggle and protection

    /** Loads the player's PvP toggle and protection state from NexusCore player data. */
    public void load(Player player) {
        UUID id = player.getUniqueId();
        nexus.players().getAllData(id, DATA_NS).thenAccept(map -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            pvpOff.put(id, "off".equals(map.get("pvp")));
            protectionEnded.put(id, "ended".equals(map.get("protection")));
            if (player.isOnline()) {
                plugin.npcs().joined(player, map.containsKey(LogoutNpcs.KILLED_KEY));
            }
        }));
    }

    public boolean pvpEnabled(Player player) {
        return !settings.allowPvpToggle() || !pvpOff.getOrDefault(player.getUniqueId(), false);
    }

    /** Minutes of new-player protection left (0 = not protected). */
    public long protectionMinutesLeft(Player player) {
        if (settings.newbieProtectionMinutes() <= 0 || protectionEnded.getOrDefault(player.getUniqueId(), false)
                || nexus.permissions().has(player, "nexuscombat.bypass.protection")) {
            return 0;
        }
        long played = playtime.applyAsLong(player) / 60;
        return Math.max(0, settings.newbieProtectionMinutes() - played);
    }

    public Block canFight(Player attacker, Player victim) {
        if (!pvpEnabled(attacker)) {
            return Block.ATTACKER_PVP_OFF;
        }
        if (!pvpEnabled(victim)) {
            return Block.VICTIM_PVP_OFF;
        }
        if (protectionMinutesLeft(attacker) > 0) {
            return Block.ATTACKER_PROTECTED;
        }
        if (protectionMinutesLeft(victim) > 0) {
            return Block.VICTIM_PROTECTED;
        }
        return Block.NONE;
    }

    /** Result keys: pvp.toggled-on/off, pvp.cooldown, pvp.tagged, pvp.disabled. */
    public String setPvp(Player player, boolean on) {
        if (!settings.allowPvpToggle()) {
            return "pvp.disabled";
        }
        if (isTagged(player.getUniqueId())) {
            return "pvp.tagged";
        }
        Long last = lastToggle.get(player.getUniqueId());
        if (last != null && clock.getAsLong() - last < settings.toggleCooldownSeconds() * 1000L
                && !nexus.permissions().has(player, "nexuscombat.bypass.toggle-cooldown")) {
            return "pvp.cooldown";
        }
        lastToggle.put(player.getUniqueId(), clock.getAsLong());
        pvpOff.put(player.getUniqueId(), !on);
        nexus.players().setData(player.getUniqueId(), DATA_NS, "pvp", on ? "on" : "off");
        return on ? "pvp.toggled-on" : "pvp.toggled-off";
    }

    public void endProtection(Player player) {
        protectionEnded.put(player.getUniqueId(), true);
        nexus.players().setData(player.getUniqueId(), DATA_NS, "protection", "ended");
    }

    public long toggleCooldownLeft(Player player) {
        Long last = lastToggle.get(player.getUniqueId());
        return last == null ? 0 : Math.max(0, last + settings.toggleCooldownSeconds() * 1000L - clock.getAsLong());
    }
}
