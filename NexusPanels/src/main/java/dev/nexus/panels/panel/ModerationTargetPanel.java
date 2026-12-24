package dev.nexus.panels.panel;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.MenuClick;
import dev.nexus.moderation.Punishment;
import dev.nexus.panels.Durations;
import dev.nexus.panels.ModerationSource;
import dev.nexus.panels.NexusPanels;
import dev.nexus.panels.PanelMenu;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * One player as staff see them: what is in force, how many warnings count and the last punishments, with buttons to warn,
 * mute, ban and lift. Each button asks for what the command needs (reason, length) in chat, then runs the real command as
 * the staff member, so NexusModeration decides who may do what.
 */
public final class ModerationTargetPanel extends PanelMenu {

    private final OfflinePlayer target;
    private volatile ModerationSource.Standing standing = new ModerationSource.Standing(null, null, 0, 0, List.of());
    private volatile boolean loaded;

    public ModerationTargetPanel(NexusPanels plugin, OfflinePlayer target) {
        super(plugin, "moderation-player", Placeholders.of("player", name(target)));
        this.target = target;
    }

    private static String name(OfflinePlayer p) {
        return p.getName() != null ? p.getName() : p.getUniqueId().toString().substring(0, 8);
    }

    @Override
    protected String subjectName() {
        return name(target);
    }

    @Override
    protected void onOpen(Player player) {
        super.onOpen(player);
        load();
    }

    private void load() {
        ModerationSource.standing(target.getUniqueId(), 5).thenAccept(s -> {
            standing = s;
            loaded = true;
            refreshLater();
        });
    }

    private String describe(Punishment p, String none) {
        if (p == null) {
            return none;
        }
        String until = p.expiresAt() == 0 ? plugin.messages().text("state.permanent", "permanent", viewer())
                : Durations.compact((p.expiresAt() - System.currentTimeMillis()) / 1000) + " left";
        return until + (p.reason() == null || p.reason().isEmpty() ? "" : " · " + p.reason());
    }

    @Override
    protected Placeholders values() {
        Player v = viewer();
        String none = plugin.messages().text("state.none", "none", v);
        String wait = "…";
        Placeholders ph = Placeholders.create().add("player", name(target))
                .parsed("status", plugin.messages().text(target.isOnline() ? "status.online" : "status.offline", target.isOnline() ? "online" : "offline", v))
                .add("ban", loaded ? describe(standing.ban(), none) : wait)
                .add("mute", loaded ? describe(standing.mute(), none) : wait)
                .add("warns", loaded ? String.valueOf(standing.warns()) : wait)
                .add("days", loaded ? String.valueOf(standing.warnWindowDays()) : wait);
        long now = System.currentTimeMillis();
        List<Punishment> history = standing.history();
        for (int i = 0; i < 5; i++) {
            String line = "";
            if (i < history.size()) {
                Punishment p = history.get(i);
                line = p.type().name().toLowerCase(Locale.ROOT) + " · " + Durations.ago(p.createdAt(), now)
                        + (p.reason() == null || p.reason().isEmpty() ? "" : " · " + p.reason());
            } else if (i == 0) {
                line = loaded ? none : wait;
            }
            ph.add("h" + (i + 1), line);
        }
        return ph;
    }

    @Override
    protected Map<String, Consumer<MenuClick>> actions() {
        Map<String, Consumer<MenuClick>> out = new HashMap<>();
        out.put("warn", click -> reasoned(click.player(), "warn", false, false));
        out.put("kick", click -> reasoned(click.player(), "kick", false, false));
        out.put("mute", click -> reasoned(click.player(), "mute", true, false));
        out.put("ban", click -> reasoned(click.player(), "ban", true, true));
        out.put("unmute", click -> lift(click.player(), "unmute"));
        out.put("unban", click -> lift(click.player(), "unban"));
        out.put("clearwarns", click -> confirm(click.player(), "clearwarns", "clearwarns " + name(target)));
        return out;
    }

    /** Asks for the length (when {@code timed}) and the reason, then runs the command. A ban is confirmed first. */
    private void reasoned(Player staff, String command, boolean timed, boolean confirm) {
        if (timed) {
            ChatPrompt.ask(plugin, plugin.messages(), staff, "prompt.duration", this, length -> {
                String text = length.trim();
                askReason(staff, command, text.equals("0") || text.equalsIgnoreCase("perm") ? null : text, confirm);
                return false;
            });
        } else {
            askReason(staff, command, null, confirm);
        }
    }

    private void askReason(Player staff, String command, String length, boolean confirm) {
        ChatPrompt.ask(plugin, plugin.messages(), staff, "prompt.reason", this, reason -> {
            String base = length == null ? command : "temp" + command;
            String line = base + " " + name(target) + (length == null ? "" : " " + length) + " " + reason.trim();
            if (confirm) {
                confirm(staff, command, line);
            } else {
                dispatch(staff, line);
            }
            return false;
        });
    }

    private void lift(Player staff, String command) {
        confirm(staff, command, command + " " + name(target));
    }

    private void confirm(Player staff, String key, String line) {
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().text("confirm." + key, "Run this?", staff))
                .placeholders(Placeholders.of("player", name(target), "command", "/" + line))
                .parent(this)
                .onConfirm(p -> dispatch(p, line))
                .open(staff);
    }

    private void dispatch(Player staff, String line) {
        staff.performCommand(line);
        // The write is asynchronous; read the standing again a moment later.
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (staff.isOnline()) {
                open(staff);
                load();
            }
        }, 10L);
    }
}
