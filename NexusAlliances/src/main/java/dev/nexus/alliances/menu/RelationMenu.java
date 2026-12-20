package dev.nexus.alliances.menu;

import dev.nexus.alliances.AllianceService;
import dev.nexus.alliances.NexusAlliances;
import dev.nexus.alliances.Org;
import dev.nexus.alliances.Relation;
import dev.nexus.alliances.Result;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** One other organisation: only the actions that make sense in the current state are offered. */
public final class RelationMenu extends Menu {

    private final NexusAlliances plugin;
    private final Org me;
    private final Org other;
    private final MenuTemplate template;

    public RelationMenu(NexusAlliances plugin, Org me, Org other) {
        this(plugin, me, other, MenuTemplate.from(plugin.menus().getSection("relation")));
    }

    private RelationMenu(NexusAlliances plugin, Org me, Org other, MenuTemplate template) {
        super(plugin, template.title(Placeholders.of("other", other.name())), template.rows());
        this.plugin = plugin;
        this.me = me;
        this.other = other;
        this.template = template;
        template.configure(this);
    }

    private void run(MenuClick click, java.util.function.Supplier<Result> act) {
        Player p = click.player();
        Result r = act.get();
        plugin.messages().send(p, r.key());
        refresh();
    }

    private Consumer<MenuClick> confirmed(String key, java.util.function.Supplier<Result> act) {
        return click -> ConfirmMenu.builder(plugin)
                .question(plugin.messages().text("confirm." + key, "Are you sure?", click.player()))
                .placeholders(Placeholders.of("other", other.name())).parent(this)
                .onConfirm(player -> {
                    plugin.messages().send(player, act.get().key());
                    // Back to this menu, rebuilt with the new state.
                    new RelationMenu(plugin, me, other).parent(parent()).open(player);
                }).open(click.player());
    }

    @Override
    protected void render() {
        AllianceService svc = plugin.service();
        Relation rel = svc.relation(me, other);
        var incoming = svc.incoming(me).stream().filter(r -> r.from().equals(other.key())).map(r -> r.type()).toList();
        var outgoing = svc.outgoing(me).stream().filter(r -> r.to().equals(other.key())).map(r -> r.type()).toList();
        java.util.UUID who = viewer() == null ? new java.util.UUID(0, 0) : viewer().getUniqueId();
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        if (rel == Relation.NEUTRAL) {
            if (incoming.contains("ALLIANCE")) {
                actions.put("accept", c -> run(c, () -> svc.accept(who, me, other)));
                actions.put("deny", c -> run(c, () -> svc.deny(who, me, other)));
            } else if (outgoing.contains("ALLIANCE")) {
                actions.put("withdraw", c -> run(c, () -> svc.withdraw(who, me, other)));
            } else {
                actions.put("ally", c -> run(c, () -> svc.propose(who, me, other)));
            }
            actions.put("war", confirmed("war", () -> svc.declareWar(who, me, other)));
        } else if (rel == Relation.ALLIED) {
            actions.put("break", confirmed("break", () -> svc.breakAlliance(who, me, other)));
        } else if (rel == Relation.WAR) {
            if (incoming.contains("TRUCE")) {
                actions.put("accept-truce", c -> run(c, () -> svc.acceptTruce(who, me, other)));
                actions.put("deny", c -> run(c, () -> svc.deny(who, me, other)));
            } else if (outgoing.contains("TRUCE")) {
                actions.put("withdraw", c -> run(c, () -> svc.withdraw(who, me, other)));
            } else {
                actions.put("truce", c -> run(c, () -> svc.offerTruce(who, me, other)));
            }
        }
        Placeholders ph = Placeholders.create().add("me", me.name()).add("other", other.name()).add("kind", other.kind())
                .add("state", rel.name().toLowerCase(Locale.ROOT));
        template.apply(this, ph, actions);
        for (int slot : template.slots('i')) {
            set(slot, ItemBuilder.of(rel == Relation.ALLIED ? Material.LIME_BANNER : rel == Relation.WAR ? Material.RED_BANNER
                            : rel == Relation.TRUCE ? Material.WHITE_BANNER : Material.GRAY_BANNER)
                    .name(template.text("info-item.name", "<white><other>"), ph).lore(template.lines("info-item.lore"), ph).build());
        }
    }
}
