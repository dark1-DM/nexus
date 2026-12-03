package dev.nexus.claims.menu;

import dev.nexus.claims.Claim;
import dev.nexus.claims.ClaimFlag;
import dev.nexus.claims.ClaimResult;
import dev.nexus.claims.NexusClaims;
import dev.nexus.claims.command.ClaimCommands;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.item.ItemParser;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.core.message.Placeholders;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Map;

/** Toggles for a claim's flags. Flags a player can't change show as locked. */
public final class FlagsMenu extends Menu {

    private final NexusClaims plugin;
    private final MenuTemplate template;
    private final Claim claim;

    public FlagsMenu(NexusClaims plugin, Claim claim) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("flags")), claim);
    }

    private FlagsMenu(NexusClaims plugin, MenuTemplate template, Claim claim) {
        super(plugin, template.title(ClaimCommands.placeholders(plugin, claim)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.claim = claim;
        template.configure(this);
    }

    @Override
    protected void render() {
        template.apply(this, ClaimCommands.placeholders(plugin, claim), Map.of());
        List<Integer> slots = template.slots('.');
        ClaimFlag[] flags = ClaimFlag.values();
        for (int i = 0; i < flags.length && i < slots.size(); i++) {
            ClaimFlag flag = flags[i];
            set(slots.get(i), itemFor(flag), click -> toggle(click.player(), flag));
        }
    }

    private ItemStack itemFor(ClaimFlag flag) {
        boolean on = claim.flag(flag);
        Placeholders ph = ClaimCommands.flagPlaceholders(plugin, flag, on).add("claim", claim.name())
                .add("description", plugin.messages().file().getString("flag-descriptions." + flag.id(), ""));
        ItemStack base = template.item(on ? "flag-on" : "flag-off", ph);
        Material icon = ItemParser.parseMaterial(template.section().getString("flag-icons." + flag.id(), "PAPER"));
        ItemStack stack = icon == null ? base : ItemBuilder.retype(base, icon);
        return ItemBuilder.from(stack).glow(on).build();
    }

    private void toggle(Player p, ClaimFlag flag) {
        if (plugin.claims().byId(claim.id()) == null) {
            back(p);
            return;
        }
        boolean value = !claim.flag(flag);
        ClaimResult r = plugin.claims().setFlag(p, claim, flag, value);
        ClaimCommands.report(plugin, p, r, claim, ClaimCommands.flagPlaceholders(plugin, flag, value));
        refresh();
    }
}
