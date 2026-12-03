package dev.nexus.claims.menu;

import dev.nexus.claims.Claim;
import dev.nexus.claims.NexusClaims;
import dev.nexus.claims.command.ClaimCommands;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** Paginated list of a player's claims with buttons to claim the current chunk, open the map and show borders. */
public final class ClaimsMenu extends PaginatedMenu {

    private final NexusClaims plugin;
    private final MenuTemplate template;
    private final UUID owner;
    private final String ownerName;

    public ClaimsMenu(NexusClaims plugin, UUID owner, String ownerName) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("claims")), owner, ownerName);
    }

    private ClaimsMenu(NexusClaims plugin, MenuTemplate template, UUID owner, String ownerName) {
        super(plugin, template.title(Placeholders.of("player", ownerName)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.owner = owner;
        this.ownerName = ownerName;
        template.configure(this);
    }

    public UUID claimOwner() {
        return owner;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (Claim c : plugin.claims().claimsOf(owner)) {
            out.add(MenuItem.of(template.item("claim-item", ClaimCommands.placeholders(plugin, c)),
                    click -> new ClaimMenu(plugin, c).parent(this).open(click.player())));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.of("player", ownerName)));
    }

    @Override
    protected void renderFrame() {
        Player online = plugin.getServer().getPlayer(owner);
        String unknown = plugin.messages().file().getString("format.unknown", "?");
        Placeholders ph = Placeholders.create()
                .add("player", ownerName)
                .add("count", plugin.claims().claimsOf(owner).size())
                .add("used", plugin.claims().chunkCount(owner))
                .add("limit", online == null ? unknown : plugin.claims().limitText(plugin.claims().chunkLimit(online)))
                .add("claim_limit", online == null ? unknown : plugin.claims().limitText(plugin.claims().claimLimit(online)))
                .add("cost", plugin.nexus().economy().format(plugin.claims().settings().costPerChunk()))
                .add("earned", online == null ? unknown : String.valueOf(plugin.claims().earnedChunks(online)))
                .add("bonus", plugin.claims().extraChunks(owner)[0])
                .add("bought", plugin.claims().extraChunks(owner)[1]);
        Map<String, Consumer<MenuClick>> actions = Map.of(
                "claim-here", this::claimHere,
                "map", click -> {
                    if (has(click.player(), "nexusclaims.command.map")) {
                        new ClaimMapMenu(plugin, click.player()).parent(this).open(click.player());
                    }
                },
                "show-borders", click -> {
                    if (has(click.player(), "nexusclaims.command.show")) {
                        click.player().closeInventory();
                        plugin.visualizer().show(click.player());
                        plugin.messages().send(click.player(), "claim.showing",
                                Placeholders.of("seconds", plugin.claims().settings().showSeconds()));
                    }
                },
                "trusted", click -> new TrustedClaimsMenu(plugin, click.player()).parent(this).open(click.player()));
        template.apply(this, ph, actions);
    }

    private boolean has(Player p, String node) {
        if (plugin.nexus().permissions().has(p, node)) {
            return true;
        }
        plugin.nexus().coreMessages().send(p, "general.no-permission");
        return false;
    }

    private void claimHere(MenuClick click) {
        Player p = click.player();
        if (has(p, "nexusclaims.command.claim")) {
            ClaimCommands.claimHere(plugin, p);
            refresh();
        }
    }
}
