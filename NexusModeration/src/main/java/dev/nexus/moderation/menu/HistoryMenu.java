package dev.nexus.moderation.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.moderation.Durations;
import dev.nexus.moderation.NexusModeration;
import dev.nexus.moderation.Punishment;
import dev.nexus.moderation.PunishmentType;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Every punishment of one player, newest first. Clicking an active ban or mute lifts it (needs the matching permission). */
public final class HistoryMenu extends PaginatedMenu {

    private final NexusModeration plugin;
    private final MenuTemplate template;
    private final UUID target;
    private final String targetName;
    private volatile List<Punishment> loaded = List.of();
    private volatile boolean isLoaded;

    public HistoryMenu(NexusModeration plugin, UUID target, String targetName) {
        this(plugin, target, targetName, MenuTemplate.from(plugin.menus().getSection("history")));
    }

    private HistoryMenu(NexusModeration plugin, UUID target, String targetName, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create().add("player", targetName)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.target = target;
        this.targetName = targetName;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        plugin.service().store().history(target, plugin.service().settings().historySize()).thenAccept(list -> {
            loaded = list;
            isLoaded = true;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder(false) == this) {
                    refresh();
                }
            });
        });
    }

    public boolean loaded() {
        return isLoaded;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        long now = System.currentTimeMillis();
        for (Punishment p : loaded) {
            String state = p.type().lasting() ? (p.liftedAt() != 0 ? "lifted by " + p.liftedBy() : p.active(now) ? "ACTIVE" : "expired")
                    : p.liftedAt() != 0 ? "cleared" : "";
            Placeholders ph = Placeholders.create().add("id", p.id()).add("staff", p.staffName()).add("reason", p.reason())
                    .add("date", fmt.format(new Date(p.createdAt()))).add("state", state)
                    .add("duration", p.type().lasting() ? (p.permanent() ? "permanent" : Durations.format(p.expiresAt() - p.createdAt())) : "-");
            ItemStack stack = template.item(p.type().name().toLowerCase(Locale.ROOT) + "-item", ph);
            boolean liftable = p.active(now);
            out.add(MenuItem.of(stack, click -> {
                if (!liftable || !click.player().hasPermission(p.type() == PunishmentType.BAN ? "nexusmoderation.ban" : "nexusmoderation.mute")) {
                    return;
                }
                plugin.service().lift(p.type(), target, targetName, click.player()).thenRun(() ->
                        plugin.getServer().getScheduler().runTask(plugin, () -> {
                            if (click.player().isOnline()) {
                                new HistoryMenu(plugin, target, targetName).open(click.player());
                            }
                        }));
            }));
        }
        if (out.isEmpty() && isLoaded) {
            out.add(MenuItem.display(template.item("empty-item", Placeholders.create().add("player", targetName))));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create().add("player", targetName), Map.of());
    }
}
