package dev.nexus.events.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.events.EventDef;
import dev.nexus.events.NexusEvents;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.sql.SQLException;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/** Edits one event of config.yml. Every change is saved at once; a run that is going on keeps its old settings. */
public final class EventEditorMenu extends Menu {

    private final NexusEvents plugin;
    private final MenuTemplate template;
    private final String id;

    public EventEditorMenu(NexusEvents plugin, String id) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("event-editor")), id);
    }

    private EventEditorMenu(NexusEvents plugin, MenuTemplate template, String id) {
        super(plugin, template.title(Placeholders.of("id", id)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.id = id;
        template.configure(this);
        permission("nexusevents.admin");
    }

    @Override
    protected void render() {
        ConfigurationSection s = plugin.settingsFile().getSection("events." + id);
        if (s == null) {
            return;
        }
        boolean on = s.getBoolean("enabled", true);
        var running = plugin.service().running(id);
        Placeholders ph = Placeholders.create().add("id", id).add("event", s.getString("name", id))
                .add("enabled", word(on ? "editor.switched-on" : "editor.switched-off"))
                .add("state", word(running != null ? "editor.running" : "editor.stopped"))
                .add("duration", String.valueOf(s.getInt("duration-minutes", 30)))
                .add("every", String.valueOf(s.getInt("every-minutes", 0)))
                .add("min", String.valueOf(s.getLong("min-score", 1)))
                .add("times", list(s.getStringList("daily-at")))
                .add("days", list(s.getStringList("days")))
                .add("prize1", money(s, "prizes.1.money")).add("prize2", money(s, "prizes.2.money")).add("prize3", money(s, "prizes.3.money"))
                .add("participation", money(s, "participation.money"))
                .add("target", "community".equalsIgnoreCase(s.getString("mode", "competition")) ? String.valueOf(s.getLong("target", 1000)) : word("editor.none"));
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("enabled", c -> change(c.player(), "enabled", !on));
        actions.put("duration", c -> change(c.player(), "duration-minutes", step(c, s.getInt("duration-minutes", 30), 5, 1, 1440)));
        actions.put("every", c -> change(c.player(), "every-minutes", step(c, s.getInt("every-minutes", 0), 30, 0, 10080)));
        actions.put("min-score", c -> change(c.player(), "min-score", step(c, (int) s.getLong("min-score", 1), 1, 1, 1_000_000)));
        actions.put("target", c -> {
            if ("community".equalsIgnoreCase(s.getString("mode", "competition"))) {
                change(c.player(), "target", (long) step(c, (int) s.getLong("target", 1000), 100, 100, 10_000_000));
            }
        });
        actions.put("daily-at", c -> ask(c.player(), "daily-at", "editor.ask-times", EventEditorMenu::times));
        actions.put("days", c -> ask(c.player(), "days", "editor.ask-days", EventEditorMenu::days));
        for (int i = 1; i <= 3; i++) {
            String path = "prizes." + i + ".money";
            actions.put("prize" + i, c -> ask(c.player(), path, "editor.ask-money", EventEditorMenu::amount));
        }
        actions.put("participation", c -> ask(c.player(), "participation.money", "editor.ask-money", EventEditorMenu::amount));
        actions.put("run", c -> run(c.player()));
        template.apply(this, ph, actions);
    }

    /** Left adds a step, right takes one away; shift makes the step ten times bigger. */
    private static int step(MenuClick click, int value, int by, int min, int max) {
        long next = value + (long) (click.isRight() ? -by : by) * (click.isShift() ? 10 : 1);
        return (int) Math.max(min, Math.min(max, next));
    }

    private void run(Player player) {
        EventDef def = plugin.service().def(id);
        boolean running = plugin.service().running(id) != null;
        if (!running && def == null) {
            plugin.messages().send(player, "error.disabled");
            return;
        }
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            String result;
            try {
                if (running) {
                    result = plugin.service().stop(id) ? "admin.stopped" : "error.not-running";
                } else {
                    result = plugin.service().start(def, System.currentTimeMillis()) != null ? "admin.started" : "error.already-running";
                }
            } catch (SQLException e) {
                result = "error.failed";
            }
            String key = result;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                plugin.messages().send(player, key);
                if (player.getOpenInventory().getTopInventory().getHolder(false) == this) {
                    refresh();
                }
            });
        });
    }

    private void change(Player player, String path, Object value) {
        plugin.saveEventValue(id, path, value);
        plugin.nexus().audit().record(player, plugin, "event.edit", id, path + " = " + value);
        refresh();
    }

    /** Asks in chat; {@code parse} returns null when the answer is not usable. The menu reopens either way. */
    private void ask(Player player, String path, String prompt, Function<String, Object> parse) {
        player.closeInventory();
        plugin.nexus().chatInput().request(player, word(prompt)).thenAccept(answer -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || !player.hasPermission("nexusevents.admin")) {
                return;
            }
            if (answer.isPresent()) {
                Object value = parse.apply(answer.get().trim());
                if (value == null) {
                    plugin.messages().send(player, "editor.invalid");
                } else {
                    plugin.saveEventValue(id, path, value);
                    plugin.nexus().audit().record(player, plugin, "event.edit", id, path + " = " + value);
                }
            }
            new EventEditorMenu(plugin, id).parent(new EditorListMenu(plugin)).open(player);
        }));
    }

    private static Object amount(String text) {
        try {
            double v = Double.parseDouble(text);
            return Double.isFinite(v) && v >= 0 && v <= 1_000_000_000 ? Math.round(v * 100) / 100.0 : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Object times(String text) {
        if (text.equalsIgnoreCase("none")) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String part : text.split("[,\\s]+")) {
            try {
                out.add(LocalTime.parse(part).toString());
            } catch (RuntimeException e) {
                return null;
            }
        }
        return out;
    }

    private static Object days(String text) {
        if (text.equalsIgnoreCase("none")) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String part : text.split("[,\\s]+")) {
            var day = EventDef.day(part);
            if (day == null) {
                return null;
            }
            out.add(day.name().toLowerCase(Locale.ROOT));
        }
        return out;
    }

    private String word(String key) {
        return plugin.messages().file().getString(key, key);
    }

    private String list(List<String> values) {
        return values.isEmpty() ? word("editor.none") : String.join(", ", values);
    }

    private static String money(ConfigurationSection s, String path) {
        double v = s.getDouble(path, 0);
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }
}
