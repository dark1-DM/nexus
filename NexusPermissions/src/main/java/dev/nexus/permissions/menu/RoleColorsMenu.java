package dev.nexus.permissions.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.permissions.NexusPermissions;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.model.PermNode;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Pick the color of a role's prefix: the prefix text is kept and written again in the chosen color. */
public final class RoleColorsMenu extends PaginatedMenu {

    private static final Pattern HEX = Pattern.compile("#?([0-9a-fA-F]{6})");

    private final NexusPermissions plugin;
    private final MenuTemplate template;
    private final String role;

    public RoleColorsMenu(NexusPermissions plugin, String role) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("role-colors")), role);
    }

    private RoleColorsMenu(NexusPermissions plugin, MenuTemplate template, String role) {
        super(plugin, template.title(Placeholders.of("role", role)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.role = role;
        template.configure(this);
        permission("nexusperms.command.roles");
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (Map<?, ?> entry : template.section().getMapList("palette")) {
            String hex = String.valueOf(entry.get("color"));
            Material material = Material.matchMaterial(String.valueOf(entry.get("material")));
            if (!HEX.matcher(hex).matches() || material == null) {
                continue;
            }
            String name = "<" + hex + "><bold>" + entry.get("name");
            ItemStack stack = ItemBuilder.of(material).name(name, Placeholders.create())
                    .lore(List.of("<gray>Preview: <" + hex + ">" + sample()), Placeholders.create()).build();
            out.add(MenuItem.of(stack, click -> apply(click.player(), hex)));
        }
        return out;
    }

    private String sample() {
        Group g = plugin.manager().group(role).orElse(null);
        String text = g == null ? role : RoleSupport.plain(RoleSupport.ownPrefix(g));
        return text.isEmpty() ? role : text;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.of("role", role), Map.of("custom-color", this::custom));
    }

    private void custom(MenuClick click) {
        Player p = click.player();
        ChatPrompt.ask(plugin, plugin.messages(), p, "roles.prompt-hex", this, text -> {
            var m = HEX.matcher(text.strip());
            if (!m.matches()) {
                plugin.messages().send(p, "roles.bad-hex");
                return true;
            }
            apply(p, "#" + m.group(1).toUpperCase(Locale.ROOT));
            return false;
        });
    }

    private void apply(Player p, String hex) {
        Group g = plugin.manager().group(role).orElse(null);
        if (g == null) {
            return;
        }
        String old = RoleSupport.ownPrefix(g);
        String text = old == null ? "" : RoleSupport.plain(old);
        if (text.isEmpty()) {
            plugin.messages().send(p, "roles.no-prefix-text");
            return;
        }
        boolean bold = old.contains("<bold>") || old.contains("&l");
        boolean space = old.endsWith(" ");
        String value = "<" + hex + ">" + (bold ? "<bold>" + text + "</bold>" : text) + (space ? " " : "");
        var manager = plugin.manager();
        var done = manager.clearGroupNodes(role, "prefix.", PermNode.GLOBAL, PermNode.GLOBAL)
                .thenCompose(r -> manager.setGroupNode(role, PermNode.prefix(g.weight(), value)));
        RoleSupport.apply(plugin, p, done, "meta.prefix", "group " + role, value, () -> {
            plugin.messages().send(p, "roles.color-set", Placeholders.create().add("color", "#" + hex.replace("#", "")));
            open(p);
        });
    }
}
