package dev.nexus.claims.menu;

import dev.nexus.claims.ChunkPos;
import dev.nexus.claims.Claim;
import dev.nexus.claims.NexusClaims;
import dev.nexus.claims.command.ClaimCommands;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Staff overview of every claim on the server (or one player's). Left-click manages a claim, right-click teleports
 * to it (nexusclaims.admin.teleport). Plugin action: cycle-sort (largest first / by owner / newest).
 */
public final class AdminClaimsMenu extends PaginatedMenu {

    public static final String PERMISSION = "nexusclaims.admin.list";
    public static final String TELEPORT = "nexusclaims.admin.teleport";

    private enum Sort { SIZE, OWNER, NEWEST }

    private final NexusClaims plugin;
    private final MenuTemplate template;
    private final UUID owner;
    private final String ownerName;
    private Sort sort = Sort.SIZE;

    public AdminClaimsMenu(NexusClaims plugin, UUID owner, String ownerName) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("admin-claims")), owner, ownerName);
    }

    private AdminClaimsMenu(NexusClaims plugin, MenuTemplate template, UUID owner, String ownerName) {
        super(plugin, template.title(Placeholders.of("filter", ownerName == null
                ? plugin.messages().file().getString("format.all-players", "all players") : ownerName)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.owner = owner;
        this.ownerName = ownerName;
        template.configure(this);
        permission(PERMISSION);
    }

    private List<Claim> claims() {
        List<Claim> list = new ArrayList<>(owner == null ? plugin.claims().all() : plugin.claims().claimsOf(owner));
        Comparator<Claim> c = switch (sort) {
            case SIZE -> Comparator.comparingInt((Claim x) -> x.chunks().size()).reversed();
            case OWNER -> Comparator.comparing((Claim x) -> plugin.ownerName(x), String.CASE_INSENSITIVE_ORDER);
            case NEWEST -> Comparator.comparingLong(Claim::createdAt).reversed();
        };
        list.sort(c.thenComparing(Claim::name));
        return list;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (Claim c : claims()) {
            out.add(MenuItem.of(template.item(c.isServerClaim() ? "server-claim-item" : "claim-item",
                    ClaimCommands.placeholders(plugin, c)), click -> {
                if (click.isRight()) {
                    teleport(click.player(), c);
                } else {
                    new ClaimMenu(plugin, c).parent(this).open(click.player());
                }
            }));
        }
        return out;
    }

    /** Teleports staff to the middle of the claim's first chunk, on the highest block. */
    public static boolean teleport(NexusClaims plugin, Player player, Claim c) {
        if (!plugin.nexus().permissions().has(player, TELEPORT)) {
            plugin.nexus().coreMessages().send(player, "general.no-permission");
            return false;
        }
        World world = plugin.getServer().getWorld(c.world());
        if (world == null || c.chunks().isEmpty()) {
            plugin.messages().send(player, "admin.world-not-loaded", ClaimCommands.placeholders(plugin, c));
            return false;
        }
        ChunkPos first = c.chunks().iterator().next();
        int x = first.centerX();
        int z = first.centerZ();
        int y = world.getHighestBlockYAt(x, z) + 1;
        player.closeInventory();
        // NexusCore's teleport service: warm-up, /back and other plugins' teleport rules apply as usual.
        plugin.nexus().teleports().teleport(player, new Location(world, x + 0.5, y, z + 0.5,
                player.getLocation().getYaw(), player.getLocation().getPitch()), "claim").thenAccept(r -> {
            if (r == dev.nexus.core.teleport.TeleportResult.SUCCESS && player.isOnline()) {
                plugin.messages().send(player, "admin.teleported", ClaimCommands.placeholders(plugin, c));
            }
        });
        return true;
    }

    private void teleport(Player player, Claim c) {
        teleport(plugin, player, c);
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        int chunks = 0;
        List<Claim> all = claims();
        for (Claim c : all) {
            chunks += c.chunks().size();
        }
        Placeholders ph = Placeholders.create()
                .add("filter", ownerName == null ? plugin.messages().file().getString("format.all-players", "all players") : ownerName)
                .add("count", all.size()).add("chunks", chunks)
                .parsed("sort", plugin.messages().file().getString("format.sort-" + sort.name().toLowerCase(java.util.Locale.ROOT),
                        sort.name().toLowerCase(java.util.Locale.ROOT)));
        template.apply(this, ph, Map.of("cycle-sort", click -> {
            sort = Sort.values()[(sort.ordinal() + 1) % Sort.values().length];
            setPage(0);
            refresh();
        }));
    }
}
