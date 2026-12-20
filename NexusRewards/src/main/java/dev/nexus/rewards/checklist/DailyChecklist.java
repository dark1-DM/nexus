package dev.nexus.rewards.checklist;

import dev.nexus.core.checklist.ChecklistClaim;
import dev.nexus.core.checklist.ChecklistEntry;
import dev.nexus.core.checklist.ChecklistProvider;
import dev.nexus.core.message.Placeholders;
import dev.nexus.rewards.NexusRewards;
import dev.nexus.rewards.PlayerRewards;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.logging.Level;

/**
 * The daily checklist: everything every plugin registered as a {@link ChecklistProvider} in one list, one button that claims
 * all of it, and a streak bonus for using that button day after day.
 * <p>
 * The streak counts days in a row on which the button handed out at least {@code checklist.streak-bonus.min-claimed} entries.
 * The bonus is a percentage of the money the other plugins paid out (quests, salary, weekly rewards); the daily reward has its
 * own streak bonus and is left out so it is never boosted twice.
 */
public final class DailyChecklist {

    /** One provider and what it shows right now. */
    public record Section(ChecklistProvider provider, List<ChecklistEntry> entries) {
    }

    /** What the claim button did. */
    public record Outcome(int claimed, double money, double bonus, int streak, double percent) {
        public static final Outcome NOTHING = new Outcome(0, 0, 0, 0, 0);
    }

    private final NexusRewards plugin;

    public DailyChecklist(NexusRewards plugin) {
        this.plugin = plugin;
    }

    /** Every registered provider, in menu order. */
    public List<ChecklistProvider> providers() {
        List<ChecklistProvider> list = new ArrayList<>();
        for (RegisteredServiceProvider<ChecklistProvider> r : plugin.getServer().getServicesManager().getRegistrations(ChecklistProvider.class)) {
            if (r.getPlugin().isEnabled()) {
                list.add(r.getProvider());
            }
        }
        list.sort(Comparator.comparingInt(ChecklistProvider::order).thenComparing(ChecklistProvider::id));
        return list;
    }

    public List<Section> sections(Player player) {
        List<Section> out = new ArrayList<>();
        for (ChecklistProvider p : providers()) {
            try {
                List<ChecklistEntry> entries = p.entries(player);
                if (!entries.isEmpty()) {
                    out.add(new Section(p, entries));
                }
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Checklist provider " + p.id() + " failed", e);
            }
        }
        return out;
    }

    /** Entries that can be claimed right now, over all providers. */
    public int ready(Player player) {
        int n = 0;
        for (Section s : sections(player)) {
            for (ChecklistEntry e : s.entries()) {
                if (e.state() == ChecklistEntry.State.READY) {
                    n++;
                }
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ streak

    private double streakPercentPerDay() {
        return Math.max(0, plugin.settingsFile().getDouble("checklist.streak-bonus.percent-per-day", 5));
    }

    private double streakMaxPercent() {
        return Math.max(0, plugin.settingsFile().getDouble("checklist.streak-bonus.max-percent", 50));
    }

    public int minClaimed() {
        return Math.max(1, plugin.settingsFile().getInt("checklist.streak-bonus.min-claimed", 2));
    }

    /** Bonus percent for a streak: nothing on day 1, then {@code percent-per-day} more for every day, up to the maximum. */
    public double percentFor(int streak) {
        return Math.min(streakMaxPercent(), Math.max(0, streak - 1) * streakPercentPerDay());
    }

    /** The streak the player holds today (0 when they missed a day). */
    public int streak(Player player) {
        PlayerRewards d = plugin.rewards().data(player.getUniqueId());
        return d == null ? 0 : plugin.rewards().checklistStreak(d);
    }

    // ------------------------------------------------------------------ claim

    /** Claims everything that is ready. Sends the messages. */
    public Outcome claimAll(Player player) {
        PlayerRewards d = plugin.rewards().data(player.getUniqueId());
        if (d == null) {
            plugin.messages().send(player, "error.not-loaded");
            return Outcome.NOTHING;
        }
        ChecklistClaim total = ChecklistClaim.NOTHING;
        for (ChecklistProvider p : providers()) {
            try {
                total = total.plus(p.claimAll(player));
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Checklist provider " + p.id() + " failed while claiming", e);
            }
        }
        if (total.claimed() == 0) {
            plugin.messages().send(player, "checklist.nothing");
            plugin.nexus().sounds().play(player, plugin.settingsFile().getString("sounds.error", "error"));
            return Outcome.NOTHING;
        }
        int streak = streak(player);
        if (total.claimed() >= minClaimed()) {
            streak = plugin.rewards().recordChecklistDay(player.getUniqueId(), d);
        }
        double percent = percentFor(streak);
        double bonus = Math.round(total.money() * percent) / 100.0;
        Placeholders ph = Placeholders.create().add("count", total.claimed()).add("streak", streak)
                .add("percent", (long) Math.floor(percent)).add("money", plugin.nexus().economy().format(bonus));
        if (bonus > 0 && plugin.nexus().economy().isAvailable() && plugin.nexus().economy().deposit(player, bonus).success()) {
            plugin.messages().send(player, "checklist.claimed-bonus", ph);
        } else {
            bonus = 0;
            plugin.messages().send(player, "checklist.claimed", ph);
        }
        plugin.nexus().sounds().play(player, plugin.settingsFile().getString("sounds.claim", "success"));
        return new Outcome(total.claimed(), total.money(), bonus, streak, percent);
    }
}
