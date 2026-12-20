package dev.nexus.scoreboard.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.scoreboard.NexusScoreboard;
import dev.nexus.scoreboard.command.ScoreboardCommands;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** Two switches: the sidebar and the tab list text. */
public final class SettingsMenu extends Menu {

    private final NexusScoreboard plugin;
    private final MenuTemplate template;

    public SettingsMenu(NexusScoreboard plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("settings")));
    }

    private SettingsMenu(NexusScoreboard plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
        permission("nexusscoreboard.use");
    }

    private String state(boolean on) {
        return template.text(on ? "state-on" : "state-off", on ? "<green>on" : "<red>off");
    }

    @Override
    protected void render() {
        Player viewer = viewer();
        if (viewer == null) {
            return;
        }
        var boards = plugin.boards();
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("sidebar", c -> {
            ScoreboardCommands.toggle(boards, c.player(), false);
            boards.refresh(c.player());
            refresh();
        });
        actions.put("tab", c -> {
            ScoreboardCommands.toggle(boards, c.player(), true);
            boards.refresh(c.player());
            refresh();
        });
        Placeholders ph = Placeholders.create()
                .parsed("sidebar", state(boards.prefs().sidebarOn(viewer.getUniqueId())))
                .parsed("tab", state(boards.prefs().tabOn(viewer.getUniqueId())));
        template.apply(this, ph, actions);
    }
}
