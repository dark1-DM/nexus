package dev.nexus.claims.menu;

import dev.nexus.claims.Claim;
import dev.nexus.claims.NexusClaims;
import dev.nexus.claims.TrustLevel;
import dev.nexus.claims.command.ClaimCommands;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Trusted players of a claim. Click one to change their level or remove them; the add button asks for a name in chat. */
public final class MembersMenu extends PaginatedMenu {

    private final NexusClaims plugin;
    private final MenuTemplate template;
    private final Claim claim;

    public MembersMenu(NexusClaims plugin, Claim claim) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("members")), claim);
    }

    private MembersMenu(NexusClaims plugin, MenuTemplate template, Claim claim) {
        super(plugin, template.title(ClaimCommands.placeholders(plugin, claim)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.claim = claim;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (Claim.Member m : claim.members().values()) {
            Placeholders ph = ClaimCommands.placeholders(plugin, claim)
                    .add("player", m.name()).add("level", ClaimCommands.levelName(plugin, m.level()));
            ItemStack item = template.item("member-item", ph);
            if (plugin.settingsFile().getBoolean("menu.player-heads", true)) {
                item = ItemBuilder.from(ItemBuilder.retype(item, org.bukkit.Material.PLAYER_HEAD))
                        .skullOwner(plugin.getServer().getOfflinePlayer(m.uuid())).build();
            }
            out.add(MenuItem.of(item, click -> new MemberMenu(plugin, claim, m.uuid()).parent(this).open(click.player())));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", ClaimCommands.placeholders(plugin, claim)));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, ClaimCommands.placeholders(plugin, claim), Map.of("add-member", this::add));
    }

    private void add(MenuClick click) {
        Player p = click.player();
        if (!plugin.nexus().permissions().has(p, "nexusclaims.command.trust")) {
            plugin.nexus().coreMessages().send(p, "general.no-permission");
            return;
        }
        p.closeInventory();
        String prompt = plugin.messages().text("prompt.trust", "<gray>Type the name of the player to trust:", p);
        plugin.nexus().chatInput().request(p, prompt).thenAccept(input -> {
            if (!p.isOnline()) {
                return;
            }
            if (input.isEmpty()) {
                open(p);
                return;
            }
            TrustLevel level = TrustLevel.parse(plugin.settingsFile().getString("menu.default-trust-level", "build"));
            ClaimCommands.trust(plugin, p, claim, input.get().trim(), level == null ? TrustLevel.BUILD : level,
                    () -> open(p));
        });
    }
}
