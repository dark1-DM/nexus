package dev.nexus.warps.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.warps.NexusWarps;
import dev.nexus.warps.Warp;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** Rate a warp with 1-5 stars (Stage 5). One tap per star button, so it works the same on Bedrock. */
public final class RateMenu extends Menu {

    private final NexusWarps plugin;
    private final MenuTemplate template;
    private final String warpName;

    public RateMenu(NexusWarps plugin, String warpName) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("rate")), warpName);
    }

    private RateMenu(NexusWarps plugin, MenuTemplate template, String warpName) {
        super(plugin, template.title(Placeholders.of("warp", warpName)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.warpName = warpName;
        template.configure(this);
    }

    @Override
    protected void render() {
        var warp = plugin.warps().get(warpName);
        if (warp.isEmpty() || viewer() == null) {
            return;
        }
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        for (int i = 1; i <= 5; i++) {
            int stars = i;
            actions.put("rate-" + i, click -> rate(click.player(), warp.get(), stars));
        }
        Placeholders ph = plugin.warps().placeholders(warp.get())
                .add("your_rating", plugin.warps().ratings().rating(warp.get().key(), viewer().getUniqueId()));
        template.apply(this, ph, actions);
    }

    /** Rates a warp; players can't rate their own warps. */
    public static void rate(NexusWarps plugin, Player player, Warp warp, int stars) {
        if (warp.isOwnedBy(player.getUniqueId())) {
            plugin.messages().send(player, "rating.own-warp", Placeholders.of("warp", warp.name()));
            plugin.nexus().sounds().play(player, "error");
            return;
        }
        plugin.warps().ratings().rate(warp.key(), player.getUniqueId(), stars);
        plugin.messages().send(player, "rating.rated", plugin.warps().placeholders(warp).add("value", stars));
        plugin.nexus().sounds().play(player, "success");
    }

    private void rate(Player player, Warp warp, int stars) {
        rate(plugin, player, warp, stars);
        refresh();
    }
}
