package dev.nexus.scoreboard;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.placeholder.TextPlaceholders;
import dev.nexus.core.player.NexusPlayer;
import net.kyori.adventure.text.Component;
import io.papermc.paper.scoreboard.numbers.NumberFormat;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Draws the sidebar and the tab list text. One repeating task walks the online players; everything that did not
 * change since the last pass is left alone, so idle boards cost almost no packets.
 */
public final class BoardService {

    /** What one player should see right now. */
    public record Rendered(String layoutId, Component title, List<Component> lines, Component header, Component footer) {
    }

    private static final Pattern ANIM = Pattern.compile("\\{anim:([A-Za-z0-9_\\-]+)}");
    private static final Pattern NEXUS_TOKEN = Pattern.compile("%nexus_[A-Za-z0-9_]+%");
    private static final int HARD_MAX_LINES = 15;

    /** What was last sent to one player, to skip identical updates. */
    private static final class View {
        Scoreboard board;
        Objective objective;
        Component title;
        List<Component> lines = List.of();
        Component header;
        Component footer;
    }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final PrefStore prefs;
    private final Map<UUID, View> views = new HashMap<>();

    private volatile MessageBundle messages;
    private volatile LayoutSet layouts = LayoutSet.EMPTY;
    private String defaultLayout = "default";
    private int maxLines = HARD_MAX_LINES;
    private int updateTicks = 10;
    private boolean sidebarEnabled = true;
    private boolean tabEnabled = true;
    private boolean showNumbers;
    private boolean skipUnresolved = true;
    private Set<String> disabledWorlds = Set.of();
    private String defaultRank = "Member";
    private String rankFormat = "%s";
    private long clock;
    private BukkitTask task;
    private boolean decorateWarned;

    public BoardService(Plugin plugin, NexusAPI nexus, PrefStore prefs, MessageBundle messages) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.prefs = prefs;
        this.messages = messages;
    }

    public void configure(int updateTicks, String defaultLayout, int maxLines, Set<String> disabledWorlds, boolean sidebar,
                          boolean tab, boolean showNumbers, String defaultRank, String rankFormat) {
        this.updateTicks = Math.max(5, Math.min(100, updateTicks));
        this.defaultLayout = defaultLayout;
        this.maxLines = Math.max(1, Math.min(HARD_MAX_LINES, maxLines));
        this.disabledWorlds = disabledWorlds;
        this.sidebarEnabled = sidebar;
        this.tabEnabled = tab;
        this.showNumbers = showNumbers;
        this.defaultRank = defaultRank;
        this.rankFormat = rankFormat.contains("%s") ? rankFormat : "%s";
    }

    public void skipUnresolved(boolean skip) {
        this.skipUnresolved = skip;
    }

    public void layouts(LayoutSet set) {
        this.layouts = set;
    }

    public LayoutSet layouts() {
        return layouts;
    }

    public void messages(MessageBundle bundle) {
        this.messages = bundle;
    }

    public PrefStore prefs() {
        return prefs;
    }

    public boolean sidebarEnabled() {
        return sidebarEnabled;
    }

    public int updateTicks() {
        return updateTicks;
    }

    public void start() {
        stop();
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 20L, updateTicks);
    }

    /** Stops drawing and hands every player their normal scoreboard back. */
    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (Player p : new ArrayList<>(Bukkit.getOnlinePlayers())) {
            clear(p);
        }
        views.clear();
    }

    /** Changes the tick interval and restarts the task; used after a reload. */
    public void restart() {
        if (task != null) {
            start();
        }
    }

    public void tick() {
        clock += updateTicks;
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            try {
                refresh(p);
            } catch (RuntimeException e) {
                plugin.getLogger().log(java.util.logging.Level.WARNING, "Could not update the board of " + p.getName(), e);
            }
        }
    }

    /** Brings one player's sidebar and tab text in line with their layout and settings. */
    public void refresh(Player player) {
        boolean worldOff = disabledWorlds.contains(player.getWorld().getName());
        boolean sidebar = sidebarEnabled && !worldOff && prefs.sidebarOn(player.getUniqueId());
        boolean tab = tabEnabled && !worldOff && prefs.tabOn(player.getUniqueId());
        if (!sidebar && !tab) {
            clear(player);
            return;
        }
        Rendered r = render(player);
        if (r == null) {
            clear(player);
            return;
        }
        View v = views.computeIfAbsent(player.getUniqueId(), k -> new View());
        if (sidebar) {
            applySidebar(player, v, r);
        } else {
            dropSidebar(player, v);
        }
        if (tab) {
            if (!r.header().equals(v.header) || !r.footer().equals(v.footer)) {
                player.sendPlayerListHeaderAndFooter(r.header(), r.footer());
                v.header = r.header();
                v.footer = r.footer();
            }
        } else if (v.header != null || v.footer != null) {
            player.sendPlayerListHeaderAndFooter(Component.empty(), Component.empty());
            v.header = null;
            v.footer = null;
        }
    }

    /** The text a player would see now, or null when no layout fits. Safe to call without sending anything. */
    public Rendered render(Player player) {
        Layout layout = layouts.select(player, defaultLayout);
        if (layout == null) {
            return null;
        }
        Placeholders tokens = tokens(player);
        Component title = format(player, layout.title(clock), tokens);
        List<Component> lines = new ArrayList<>();
        for (String raw : layout.lines()) {
            if (lines.size() >= maxLines) {
                break;
            }
            if (skipUnresolved && unresolved(player, raw)) {
                continue;
            }
            lines.add(format(player, raw, tokens));
        }
        return new Rendered(layout.id(), title, lines, joined(player, layout.header(), tokens), joined(player, layout.footer(), tokens));
    }

    /** True when a %nexus_...% token of the line has no answer (its plugin is not installed), so the line would show raw text. */
    private boolean unresolved(Player player, String raw) {
        if (raw.indexOf("%nexus_") < 0) {
            return false;
        }
        return NEXUS_TOKEN.matcher(TextPlaceholders.apply(nexus, player, expandAnimations(raw))).find();
    }

    private Component joined(Player player, List<String> raw, Placeholders tokens) {
        List<Component> parts = new ArrayList<>();
        for (String line : raw) {
            parts.add(format(player, line, tokens));
        }
        return Component.join(net.kyori.adventure.text.JoinConfiguration.newlines(), parts);
    }

    private Component format(Player player, String raw, Placeholders tokens) {
        String text = expandAnimations(raw);
        text = TextPlaceholders.apply(nexus, player, text);
        return messages.format(text, tokens, player);
    }

    private String expandAnimations(String raw) {
        if (raw.indexOf("{anim:") < 0) {
            return raw;
        }
        Matcher m = ANIM.matcher(raw);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            Animation a = layouts.animation(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(a == null ? "" : a.frame(clock)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private Placeholders tokens(Player player) {
        String group = nexus.integrations().primaryGroup(player);
        String rank = group == null || group.isBlank() ? defaultRank : rankFormat.replace("%s", group);
        String playtime = nexus.players().get(player).map(NexusPlayer::playtimeSeconds).map(s -> nexus.time().formatSeconds(s)).orElse("-");
        return Placeholders.of("player", player.getName())
                .add("online", plugin.getServer().getOnlinePlayers().size())
                .add("max", plugin.getServer().getMaxPlayers())
                .add("world", player.getWorld().getName())
                .add("ping", player.getPing())
                .add("playtime", playtime)
                .parsed("rank", rank);
    }

    // ---- sidebar plumbing ----

    private static String entry(int i) {
        return "§" + Integer.toHexString(i) + "§r";
    }

    private void applySidebar(Player player, View v, Rendered r) {
        if (v.board == null || v.objective == null || player.getScoreboard() != v.board) {
            if (v.board == null || v.objective == null) {
                v.board = plugin.getServer().getScoreboardManager().getNewScoreboard();
                v.objective = v.board.registerNewObjective("nexus_sb", Criteria.DUMMY, r.title());
                v.objective.setDisplaySlot(DisplaySlot.SIDEBAR);
                v.title = r.title();
                v.lines = List.of();
            }
            player.setScoreboard(v.board);
        }
        if (!r.title().equals(v.title)) {
            v.objective.displayName(r.title());
            v.title = r.title();
        }
        int size = r.lines().size();
        boolean resized = size != v.lines.size();
        for (int i = size; i < v.lines.size(); i++) {
            v.board.resetScores(entry(i));
        }
        for (int i = 0; i < size; i++) {
            Component line = r.lines().get(i);
            if (!resized && line.equals(v.lines.get(i))) {
                continue;
            }
            var score = v.objective.getScore(entry(i));
            score.setScore(size - i);
            decorate(score, line);
        }
        v.lines = List.copyOf(r.lines());
    }

    /** Line text and number style. Paper has both; a server without them still gets the score entries, so the failure is only logged once. */
    private void decorate(org.bukkit.scoreboard.Score score, Component line) {
        try {
            score.customName(line);
            score.numberFormat(showNumbers ? null : NumberFormat.blank());
        } catch (RuntimeException e) {
            if (!decorateWarned) {
                decorateWarned = true;
                plugin.getLogger().log(java.util.logging.Level.WARNING, "This server cannot set custom score text, lines will look empty.", e);
            }
        }
    }

    private void dropSidebar(Player player, View v) {
        if (v.board != null) {
            if (player.getScoreboard() == v.board) {
                player.setScoreboard(plugin.getServer().getScoreboardManager().getMainScoreboard());
            }
            v.board = null;
            v.objective = null;
            v.lines = List.of();
            v.title = null;
        }
    }

    /** Removes everything this plugin put on a player's screen. */
    public void clear(Player player) {
        View v = views.remove(player.getUniqueId());
        if (v == null) {
            return;
        }
        dropSidebar(player, v);
        if (v.header != null || v.footer != null) {
            player.sendPlayerListHeaderAndFooter(Component.empty(), Component.empty());
        }
    }

    /** Forgets a player who left (nothing to send to them any more). */
    public void forget(UUID id) {
        views.remove(id);
    }

    public boolean hasBoard(UUID id) {
        View v = views.get(id);
        return v != null && v.board != null;
    }

    /** The sidebar scoreboard of a player, or null. For tests and other plugins that need to read it. */
    public Scoreboard boardOf(UUID id) {
        View v = views.get(id);
        return v == null ? null : v.board;
    }
}
