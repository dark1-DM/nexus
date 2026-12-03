package dev.nexus.claims.menu;

import dev.nexus.claims.Claim;
import dev.nexus.claims.NexusClaims;
import dev.nexus.claims.command.ClaimCommands;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Claims of other players where the viewer is trusted. Managers can open the claim's menu. */
public final class TrustedClaimsMenu extends PaginatedMenu {

    private final NexusClaims plugin;
    private final MenuTemplate template;
    private final Player viewer;

    public TrustedClaimsMenu(NexusClaims plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("trusted-claims")), viewer);
    }

    private TrustedClaimsMenu(NexusClaims plugin, MenuTemplate template, Player viewer) {
        super(plugin, template.title(Placeholders.of("player", viewer.getName())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (Claim c : plugin.claims().trustedIn(viewer.getUniqueId())) {
            Placeholders ph = ClaimCommands.placeholders(plugin, c)
                    .add("level", ClaimCommands.levelName(plugin, c.levelOf(viewer.getUniqueId())));
            out.add(MenuItem.of(template.item("claim-item", ph), click -> {
                if (plugin.claims().canManage(click.player(), c)) {
                    new ClaimMenu(plugin, c).parent(this).open(click.player());
                }
            }));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.of("player", viewer.getName()), Map.of());
    }
}
