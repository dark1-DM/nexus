package dev.nexus.claims.menu;

import dev.nexus.claims.Claim;
import dev.nexus.claims.ClaimResult;
import dev.nexus.claims.NexusClaims;
import dev.nexus.claims.TrustLevel;
import dev.nexus.claims.command.ClaimCommands;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** One trusted player: one button per trust level (the current one glows) and a remove button. */
public final class MemberMenu extends Menu {

    private final NexusClaims plugin;
    private final MenuTemplate template;
    private final Claim claim;
    private final UUID member;

    public MemberMenu(NexusClaims plugin, Claim claim, UUID member) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("member")), claim, member);
    }

    private MemberMenu(NexusClaims plugin, MenuTemplate template, Claim claim, UUID member) {
        super(plugin, template.title(placeholders(plugin, claim, member)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.claim = claim;
        this.member = member;
        template.configure(this);
    }

    private static Placeholders placeholders(NexusClaims plugin, Claim claim, UUID member) {
        Claim.Member m = claim.members().get(member);
        return ClaimCommands.placeholders(plugin, claim)
                .add("player", m == null ? "?" : m.name())
                .add("level", m == null ? "-" : ClaimCommands.levelName(plugin, m.level()));
    }

    @Override
    protected void render() {
        Claim.Member m = claim.members().get(member);
        if (m == null) {
            return;
        }
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        for (TrustLevel level : TrustLevel.values()) {
            actions.put("level-" + level.id(), click -> setLevel(click.player(), level));
        }
        actions.put("remove", this::remove);
        template.apply(this, placeholders(plugin, claim, member), actions);
        // The button of the current level glows.
        for (int slot = 0; slot < size(); slot++) {
            var item = itemAt(slot);
            if (item == null || item.item() == null) {
                continue;
            }
            String action = actionOf(slot);
            if (action != null && action.equals("level-" + m.level().id())) {
                set(slot, ItemBuilder.from(item.item()).glow(true).build(), item.action());
            }
        }
    }

    /** Which level button sits in a slot, from the layout chars of the config. */
    private String actionOf(int slot) {
        var items = template.section().getConfigurationSection("items");
        if (items == null) {
            return null;
        }
        for (String key : items.getKeys(false)) {
            if (key.length() == 1 && template.slots(key.charAt(0)).contains(slot)) {
                return items.getString(key + ".action", "").toLowerCase(Locale.ROOT);
            }
        }
        return null;
    }

    private void setLevel(Player p, TrustLevel level) {
        Claim.Member m = claim.members().get(member);
        if (m == null) {
            back(p);
            return;
        }
        ClaimResult r = plugin.claims().trust(p, claim, member, m.name(), level);
        ClaimCommands.report(plugin, p, r, claim, Placeholders.of("player", m.name(), "level", ClaimCommands.levelName(plugin, level)));
        refresh();
    }

    private void remove(MenuClick click) {
        Player p = click.player();
        Claim.Member m = claim.members().get(member);
        if (m == null) {
            back(p);
            return;
        }
        ClaimResult r = plugin.claims().untrust(p, claim, member);
        ClaimCommands.report(plugin, p, r, claim, Placeholders.of("player", m.name()));
        if (r.success()) {
            back(p);
        }
    }
}
