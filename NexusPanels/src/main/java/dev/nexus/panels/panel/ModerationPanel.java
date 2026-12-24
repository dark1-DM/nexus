package dev.nexus.panels.panel;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.MenuClick;
import dev.nexus.moderation.Punishment;
import dev.nexus.panels.Durations;
import dev.nexus.panels.ModerationSource;
import dev.nexus.panels.NexusPanels;
import dev.nexus.panels.PanelMenu;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Moderation at a glance: how many reports wait, the latest punishments (click one for that player) and a search for any
 * player. Warning, muting and banning happen on the player's own page and go through the NexusModeration commands, so
 * their permissions, exemptions and logs apply as usual.
 */
public final class ModerationPanel extends PanelMenu {

    private volatile ModerationSource.Overview overview = new ModerationSource.Overview(List.of(), List.of());
    private volatile boolean loaded;

    public ModerationPanel(NexusPanels plugin) {
        super(plugin, "moderation", null);
    }

    @Override
    protected void onOpen(Player player) {
        super.onOpen(player);
        load();
    }

    private void load() {
        ModerationSource.overview(plugin.settingsFile().getInt("recent-punishments", 6)).thenAccept(o -> {
            overview = o;
            loaded = true;
            refreshLater();
        });
    }

    @Override
    protected NexusPanels.Kind kind() {
        return NexusPanels.Kind.MODERATION;
    }

    @Override
    protected Placeholders values() {
        return Placeholders.create()
                .add("reports", loaded ? String.valueOf(overview.openReports().size()) : "…")
                .add("oldest", overview.openReports().isEmpty() ? "-" : Durations.ago(overview.openReports().getFirst().createdAt(), System.currentTimeMillis()))
                .add("online", Bukkit.getOnlinePlayers().size());
    }

    @Override
    protected Map<String, Consumer<MenuClick>> actions() {
        return Map.of("search", click -> ChatPrompt.ask(plugin, plugin.messages(), click.player(), "prompt.player", this, text -> {
            OfflinePlayer found = lookup(text.trim());
            if (found == null) {
                plugin.messages().send(click.player(), "unknown-player", Placeholders.of("player", text.trim()));
                return true;
            }
            new ModerationTargetPanel(plugin, found).parent(this).open(click.player());
            return false;
        }));
    }

    /** An online player, or an offline one the server has seen. */
    static OfflinePlayer lookup(String name) {
        Player online = Bukkit.getPlayerExact(name);
        return online != null ? online : Bukkit.getOfflinePlayerIfCached(name);
    }

    @Override
    protected void renderExtra() {
        List<Integer> slots = template.slots('.');
        long now = System.currentTimeMillis();
        List<Punishment> recent = overview.recent();
        for (int i = 0; i < slots.size() && i < recent.size(); i++) {
            Punishment p = recent.get(i);
            String type = p.type().name().toLowerCase(Locale.ROOT);
            Placeholders ph = Placeholders.create().add("player", p.targetName()).add("type", type)
                    .add("staff", p.staffName() == null || p.staffName().isEmpty() ? "-" : p.staffName())
                    .add("reason", p.reason() == null || p.reason().isEmpty() ? "-" : p.reason())
                    .add("ago", Durations.ago(p.createdAt(), now))
                    .add("state", p.active(now) ? plugin.messages().text("state.active", "active", viewer()) : plugin.messages().text("state.over", "over", viewer()));
            Material icon = switch (p.type()) {
                case BAN -> Material.BARRIER;
                case MUTE -> Material.GLOW_INK_SAC;
                case WARN -> Material.YELLOW_DYE;
                case KICK -> Material.LEATHER_BOOTS;
            };
            ItemBuilder tile = ItemBuilder.of(icon).name(template.text("recent-item.name", "<white><player>"), ph)
                    .lore(template.lines("recent-item.lore"), ph);
            OfflinePlayer target = Bukkit.getOfflinePlayer(p.target());
            set(slots.get(i), tile.build(), click -> new ModerationTargetPanel(plugin, target).parent(this).open(click.player()));
        }
    }
}
