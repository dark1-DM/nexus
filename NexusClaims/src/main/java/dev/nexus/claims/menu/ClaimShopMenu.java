package dev.nexus.claims.menu;

import dev.nexus.claims.ClaimService;
import dev.nexus.claims.NexusClaims;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.item.ItemParser;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Claim blocks shop (Stage 5): bundles of chunks from config.yml {@code claim-blocks.shop.bundles}, each priced at
 * {@code claim-blocks.buy-price} per chunk minus the bundle's discount. Buying asks for confirmation.
 */
public final class ClaimShopMenu extends Menu {

    /** One bundle. */
    public record Bundle(String id, int chunks, double discountPercent, Material icon) {
        public double price(double perChunk) {
            return Math.round(perChunk * chunks * (1 - discountPercent / 100.0) * 100.0) / 100.0;
        }
    }

    private final NexusClaims plugin;
    private final MenuTemplate template;
    private final Player viewer;

    public ClaimShopMenu(NexusClaims plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("shop")), viewer);
    }

    private ClaimShopMenu(NexusClaims plugin, MenuTemplate template, Player viewer) {
        super(plugin, template.title(null), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        template.configure(this);
    }

    public static List<Bundle> bundles(NexusClaims plugin) {
        List<Bundle> out = new ArrayList<>();
        ConfigurationSection root = plugin.settingsFile().getSection("claim-blocks.shop.bundles");
        if (root == null) {
            return out;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection b = root.getConfigurationSection(id);
            if (b == null || b.getInt("chunks", 0) <= 0) {
                continue;
            }
            Material icon = ItemParser.parseMaterial(b.getString("icon", "GRASS_BLOCK"));
            out.add(new Bundle(id.toLowerCase(Locale.ROOT), b.getInt("chunks"),
                    Math.max(0, Math.min(100, b.getDouble("discount-percent", 0))),
                    icon == null ? Material.GRASS_BLOCK : icon));
        }
        return out;
    }

    private Placeholders frame() {
        ClaimService claims = plugin.claims();
        int[] extra = claims.extraChunks(viewer.getUniqueId());
        int max = plugin.settingsFile().getInt("claim-blocks.max-bought", 0);
        return Placeholders.create()
                .add("bought", extra[1])
                .add("max_bought", max <= 0 ? plugin.messages().file().getString("unlimited", "∞") : String.valueOf(max))
                .add("limit", claims.limitText(claims.chunkLimit(viewer)))
                .add("used", claims.chunkCount(viewer.getUniqueId()))
                .add("price", plugin.nexus().economy().format(plugin.settingsFile().getDouble("claim-blocks.buy-price", 0)))
                .add("balance", plugin.nexus().economy().format(plugin.nexus().economy().getBalance(viewer)));
    }

    @Override
    protected void render() {
        template.apply(this, frame(), Map.of());
        double perChunk = plugin.settingsFile().getDouble("claim-blocks.buy-price", 0);
        List<Integer> slots = template.slots('.');
        List<Bundle> bundles = bundles(plugin);
        if (perChunk <= 0) {
            if (!slots.isEmpty()) {
                set(slots.getFirst(), template.item("disabled-item", null), null);
            }
            return;
        }
        for (int i = 0; i < bundles.size() && i < slots.size(); i++) {
            Bundle b = bundles.get(i);
            double price = b.price(perChunk);
            Placeholders ph = frame().add("chunks", b.chunks()).add("bundle_price", plugin.nexus().economy().format(price))
                    .add("discount", (int) Math.round(b.discountPercent()));
            var stack = ItemBuilder.from(ItemBuilder.retype(template.item(b.discountPercent() > 0 ? "bundle-discount" : "bundle",
                    ph), b.icon())).amount(Math.max(1, Math.min(64, b.chunks()))).build();
            set(slots.get(i), stack, click -> confirm(click.player(), b, price));
        }
    }

    private void confirm(Player player, Bundle b, double price) {
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("blocks.shop-confirm", "Buy <chunks> chunks for <bundle_price>?"))
                .placeholders(Placeholders.create().add("chunks", b.chunks())
                        .add("bundle_price", plugin.nexus().economy().format(price)))
                .parent(this)
                .onConfirm(p -> plugin.claims().buyChunks(p, b.chunks(), price).thenAccept(r -> {
                    Placeholders ph = Placeholders.create().add("amount", b.chunks())
                            .add("price", plugin.nexus().economy().format(price))
                            .add("max", plugin.settingsFile().getInt("claim-blocks.max-bought", 0))
                            .add("limit", plugin.claims().limitText(plugin.claims().chunkLimit(p)));
                    plugin.messages().send(p, "blocks.buy-" + r.name().toLowerCase(Locale.ROOT).replace('_', '-'), ph);
                    plugin.nexus().sounds().play(p, plugin.settingsFile().getString(
                            r == ClaimService.BuyResult.BOUGHT ? "sounds.success" : "sounds.error", "error"));
                    if (p.isOnline()) {
                        open(p);
                    }
                }))
                .open(player);
    }
}
