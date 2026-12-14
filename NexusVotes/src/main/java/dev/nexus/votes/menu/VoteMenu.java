package dev.nexus.votes.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.votes.NexusVotes;
import dev.nexus.votes.VoteSettings;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;

/** The vote sites (a click prints the link) and the numbers of the player. */
public final class VoteMenu extends Menu {

    private final NexusVotes plugin;
    private final MenuTemplate template;

    public VoteMenu(NexusVotes plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("main")));
    }

    private VoteMenu(NexusVotes plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void render() {
        Player p = viewer();
        var service = plugin.service();
        int streak = service.streak(p.getUniqueId());
        int next = service.settings().streakMilestones().stream().filter(m -> m > streak).findFirst().orElse(0);
        Placeholders ph = Placeholders.of("total", service.total(p.getUniqueId()), "month", service.monthly(p.getUniqueId()), "streak", streak)
                .add("next", next == 0 ? "-" : String.valueOf(next));
        template.apply(this, ph, Map.of("top", click -> {
            p.closeInventory();
            p.performCommand("vote top");
        }));
        List<Integer> slots = template.slots('s');
        List<VoteSettings.Site> sites = service.settings().sites();
        for (int i = 0; i < slots.size() && i < sites.size(); i++) {
            VoteSettings.Site site = sites.get(i);
            Placeholders sp = Placeholders.of("site", site.name(), "url", site.url());
            set(slots.get(i), ItemBuilder.retype(template.item("site-item", sp), site.icon()), click -> {
                Component link = plugin.messages().get("link", sp).clickEvent(ClickEvent.openUrl(site.url()));
                click.player().sendMessage(link);
                click.player().closeInventory();
            });
        }
    }
}
