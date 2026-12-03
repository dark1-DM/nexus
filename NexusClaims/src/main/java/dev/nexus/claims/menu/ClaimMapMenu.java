package dev.nexus.claims.menu;

import dev.nexus.claims.ChunkPos;
import dev.nexus.claims.Claim;
import dev.nexus.claims.ClaimResult;
import dev.nexus.claims.NexusClaims;
import dev.nexus.claims.command.ClaimCommands;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Map of the chunks around the viewer. Each '.' slot of the layout is one chunk, north at the top. Click wilderness to
 * claim it, click one of your claims to open it. Arrow buttons move the view.
 */
public final class ClaimMapMenu extends Menu {

    private final NexusClaims plugin;
    private final MenuTemplate template;
    private final ChunkPos origin;
    private final java.util.UUID viewer;
    private int offsetX;
    private int offsetZ;

    public ClaimMapMenu(NexusClaims plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("map")), viewer);
    }

    private ClaimMapMenu(NexusClaims plugin, MenuTemplate template, Player viewer) {
        super(plugin, template.title(Placeholders.of("player", viewer.getName())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.origin = ChunkPos.of(viewer.getLocation());
        this.viewer = viewer.getUniqueId();
        template.configure(this);
    }

    /** Chunk shown in a map slot, or null if the slot isn't part of the map. */
    public ChunkPos chunkAt(int slot) {
        List<Integer> slots = template.slots('.');
        if (!slots.contains(slot) || slots.isEmpty()) {
            return null;
        }
        int minRow = Integer.MAX_VALUE;
        int maxRow = Integer.MIN_VALUE;
        int minCol = Integer.MAX_VALUE;
        int maxCol = Integer.MIN_VALUE;
        for (int s : slots) {
            minRow = Math.min(minRow, s / 9);
            maxRow = Math.max(maxRow, s / 9);
            minCol = Math.min(minCol, s % 9);
            maxCol = Math.max(maxCol, s % 9);
        }
        int centerRow = (minRow + maxRow) / 2;
        int centerCol = (minCol + maxCol) / 2;
        return origin.offset(slot % 9 - centerCol + offsetX, slot / 9 - centerRow + offsetZ);
    }

    @Override
    protected void render() {
        Placeholders ph = Placeholders.create().add("x", origin.x() + offsetX).add("z", origin.z() + offsetZ)
                .add("world", origin.world());
        int step = Math.max(1, plugin.claims().settings().mapRadius());
        Map<String, Consumer<MenuClick>> actions = Map.of(
                "north", c -> move(0, -step),
                "south", c -> move(0, step),
                "west", c -> move(-step, 0),
                "east", c -> move(step, 0),
                "center", c -> move(-offsetX, -offsetZ));
        template.apply(this, ph, actions);
        for (int slot : template.slots('.')) {
            ChunkPos pos = chunkAt(slot);
            set(slot, cell(pos), click -> onCellClick(click, pos));
        }
    }

    private void move(int dx, int dz) {
        offsetX += dx;
        offsetZ += dz;
        refresh();
    }

    private ItemStack cell(ChunkPos pos) {
        Claim c = plugin.claims().claimAt(pos);
        Placeholders ph = Placeholders.create().add("x", pos.x()).add("z", pos.z())
                .add("block_x", pos.centerX()).add("block_z", pos.centerZ())
                .add("cost", plugin.nexus().economy().format(plugin.claims().settings().costPerChunk()));
        String key;
        if (c == null) {
            key = "wilderness";
        } else {
            ph.addAll(ClaimCommands.placeholders(plugin, c));
            key = c.isServerClaim() ? "server" : c.isOwnedBy(viewer) ? "own" : c.levelOf(viewer) != null ? "trusted" : "other";
        }
        ItemStack item = template.item("cells." + key, ph);
        return pos.equals(origin) ? ItemBuilder.from(item).addLore(
                template.section().getStringList("you-are-here-lore"), ph).glow(true).build() : item;
    }

    private void onCellClick(MenuClick click, ChunkPos pos) {
        Player p = click.player();
        Claim c = plugin.claims().claimAt(pos);
        if (c == null) {
            if (!plugin.nexus().permissions().has(p, "nexusclaims.command.claim")) {
                plugin.nexus().coreMessages().send(p, "general.no-permission");
                return;
            }
            if (!p.getWorld().getName().equals(pos.world())) {
                return;
            }
            ClaimResult r = ClaimCommands.claimChunk(plugin, p, pos);
            if (r.success()) {
                refresh();
            }
            return;
        }
        if (plugin.claims().canManage(p, c)) {
            new ClaimMenu(plugin, c).parent(this).open(p);
        }
    }

}
