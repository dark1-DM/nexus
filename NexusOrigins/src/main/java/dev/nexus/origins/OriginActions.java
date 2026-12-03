package dev.nexus.origins;

import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;

/** Picking or switching with the player-facing messages, shared by the commands and the menus. */
public final class OriginActions {

    private OriginActions() {
    }

    public static boolean choose(NexusOrigins plugin, Player player, Origin origin) {
        OriginService s = plugin.origins();
        PlayerOrigin d = s.data(player.getUniqueId());
        boolean switching = d != null && d.origin != null;
        double cost = d == null ? 0 : s.cost(d);
        OriginService.ChangeResult r = s.choose(player, origin, false);
        Placeholders ph = s.placeholders(origin, d == null ? 1 : d.level());
        var msg = plugin.messages();
        switch (r) {
            case OK -> {
                msg.send(player, switching ? "choose.switched" : "choose.picked", ph);
                if (cost > 0) {
                    msg.send(player, "choose.paid", Placeholders.of("cost", plugin.nexus().economy().format(cost)));
                }
            }
            case SAME -> msg.send(player, "choose.same", ph);
            case NO_PERMISSION -> msg.send(player, "choose.no-permission", ph);
            case SWITCHING_OFF -> msg.send(player, "choose.switching-off");
            case COOLDOWN -> msg.send(player, "choose.cooldown",
                    Placeholders.of("time", plugin.nexus().time().formatMillis(s.cooldown(player))));
            case NO_MONEY -> msg.send(player, "choose.no-money", Placeholders.of("cost", plugin.nexus().economy().format(cost)));
            case NOT_LOADED -> msg.send(player, "error.not-loaded");
            case CANCELLED -> msg.send(player, "error.cancelled");
            default -> msg.send(player, "error.unknown-origin", Placeholders.of("origin", "?"));
        }
        return r == OriginService.ChangeResult.OK;
    }
}
