package dev.nexus.combat.menu;

import dev.nexus.combat.CombatService;
import dev.nexus.combat.NexusCombat;
import dev.nexus.combat.command.CombatCommands;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;

/** Status of the viewer: combat tag ('T'), PvP toggle button ('P') and new-player protection ('S'). */
public final class CombatMenu extends Menu {

    private final NexusCombat plugin;
    private final MenuTemplate template;
    private final UUID viewer;

    public CombatMenu(NexusCombat plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("status")), viewer);
    }

    private CombatMenu(NexusCombat plugin, MenuTemplate template, Player viewer) {
        super(plugin, template.title(Placeholders.of("player", viewer.getName())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer.getUniqueId();
        template.configure(this);
    }

    @Override
    protected void render() {
        Player player = plugin.getServer().getPlayer(viewer);
        if (player == null) {
            return;
        }
        CombatService combat = plugin.combat();
        long left = combat.remainingMillis(viewer);
        long protection = combat.protectionMinutesLeft(player);
        Placeholders ph = Placeholders.create().add("player", player.getName())
                .add("seconds", (left + 999) / 1000)
                .add("opponent", combat.opponent(viewer).map(o -> plugin.getServer().getOfflinePlayer(o).getName()).orElse("-"))
                .add("protection", plugin.nexus().time().formatSeconds(protection * 60))
                .add("cooldown", plugin.nexus().time().formatMillis(combat.toggleCooldownLeft(player)));
        template.apply(this, ph, Map.of());
        for (int slot : template.slots('T')) {
            set(slot, template.item(combat.isTagged(viewer) ? "tag-item.tagged" : "tag-item.safe", ph));
        }
        if (combat.settings().allowPvpToggle()) {
            for (int slot : template.slots('P')) {
                set(slot, template.item(combat.pvpEnabled(player) ? "pvp-item.on" : "pvp-item.off", ph), click -> {
                    CombatCommands.toggle(plugin, click.player(), !combat.pvpEnabled(click.player()));
                    refresh();
                });
            }
        }
        if (protection > 0) {
            for (int slot : template.slots('S')) {
                set(slot, template.item("protection-item", ph), click -> {
                    combat.endProtection(click.player());
                    plugin.messages().send(click.player(), "protection.ended");
                    refresh();
                });
            }
        }
    }
}
