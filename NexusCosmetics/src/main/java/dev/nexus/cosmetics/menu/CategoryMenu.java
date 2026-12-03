package dev.nexus.cosmetics.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.cosmetics.Cosmetic;
import dev.nexus.cosmetics.CosmeticType;
import dev.nexus.cosmetics.NexusCosmetics;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Every cosmetic of one type, marked equipped, owned or locked. A click opens the cosmetic's options. */
public final class CategoryMenu extends PaginatedMenu {

    private final NexusCosmetics plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private final CosmeticType type;

    public CategoryMenu(NexusCosmetics plugin, Player viewer, CosmeticType type) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("category")), viewer, type);
    }

    private CategoryMenu(NexusCosmetics plugin, MenuTemplate template, Player viewer, CosmeticType type) {
        super(plugin, template.title(Placeholders.of("type", plugin.typeName(type), "player", viewer.getName())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.type = type;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (Cosmetic c : plugin.catalog().of(type)) {
            out.add(MenuItem.of(icon(plugin, template, viewer, c, "cosmetic-item"),
                    click -> new CosmeticMenu(plugin, viewer, c).parent(this).open(viewer)));
        }
        return out;
    }

    /** The cosmetic's icon in its equipped/owned/locked look, with its description first. */
    static ItemStack icon(NexusCosmetics plugin, MenuTemplate template, Player viewer, Cosmetic c, String base) {
        String state = state(plugin, viewer, c);
        Placeholders ph = placeholders(plugin, viewer, c);
        ItemBuilder b = template.itemBuilder(base + "." + state, ph);
        ItemStack item = ItemBuilder.retype(b.build(), c.icon());
        var meta = item.getItemMeta();
        List<Component> lore = new ArrayList<>();
        for (String line : c.description()) {
            lore.add(plugin.messages().format(line, ph, viewer));
        }
        if (meta.lore() != null) {
            lore.addAll(meta.lore());
        }
        meta.lore(lore);
        item.setItemMeta(meta);
        return item;
    }

    static String state(NexusCosmetics plugin, Player viewer, Cosmetic c) {
        var service = plugin.cosmetics();
        Cosmetic worn = service.equipped(viewer, c.type());
        if (worn != null && worn.id().equals(c.id()) && service.owns(viewer, c)) {
            return "equipped";
        }
        return service.owns(viewer, c) ? "owned" : "locked";
    }

    static Placeholders placeholders(NexusCosmetics plugin, Player viewer, Cosmetic c) {
        String state = state(plugin, viewer, c);
        var msg = plugin.messages().file();
        String price = plugin.nexus().economy().format(c.price());
        String how = msg.getString("how." + c.unlock().name().toLowerCase(java.util.Locale.ROOT), "").replace("<price>", price);
        return Placeholders.create().parsed("cosmetic", plugin.displayName(c)).add("id", c.id())
                .parsed("rarity", plugin.catalog().rarity(c.rarity()).name()).add("type", plugin.typeName(c.type()))
                .add("price", price).parsed("state", msg.getString("state." + state, state) + " <gray>" + state)
                .parsed("how", how);
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        Cosmetic worn = plugin.cosmetics().active(viewer, type);
        Placeholders ph = Placeholders.create().add("type", plugin.typeName(type))
                .add("owned", plugin.cosmetics().ownedCount(viewer, type)).add("total", plugin.catalog().of(type).size())
                .parsed("equipped", worn == null ? plugin.messages().file().getString("none", "none") : plugin.displayName(worn));
        template.apply(this, ph, Map.of());
    }
}
