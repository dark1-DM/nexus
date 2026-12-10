package dev.nexus.loot.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.loot.NexusLoot;
import dev.nexus.loot.distribution.NeedGreed;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.Map;

/** One item, three buttons: need, greed, pass. */
public final class NeedGreedMenu extends Menu {

    private final NeedGreedRun run;
    private final MenuTemplate template;

    public NeedGreedMenu(Plugin plugin, NeedGreedRun run) {
        this(plugin, run, MenuTemplate.from(((NexusLoot) plugin).menus().getSection("needgreed")));
    }

    private NeedGreedMenu(Plugin plugin, NeedGreedRun run, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.run = run;
        this.template = template;
        template.configure(this);
    }

    public NeedGreedRun run() {
        return run;
    }

    @Override
    protected void render() {
        template.apply(this, null, Map.of(
                "need", click -> vote(click, NeedGreed.Choice.NEED),
                "greed", click -> vote(click, NeedGreed.Choice.GREED),
                "pass", click -> vote(click, NeedGreed.Choice.PASS)));
        ItemStack item = run.item();
        if (item != null) {
            for (int slot : template.slots('I')) {
                set(slot, item, null);
            }
        }
    }

    private void vote(dev.nexus.menus.MenuClick click, NeedGreed.Choice choice) {
        if (run.vote(click.player(), choice)) {
            click.player().closeInventory();
        }
    }
}
