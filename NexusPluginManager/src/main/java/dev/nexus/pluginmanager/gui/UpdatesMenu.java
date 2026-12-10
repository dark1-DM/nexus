package dev.nexus.pluginmanager.gui;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.pluginmanager.updates.UpdateResult;
import org.bukkit.Material;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Newest versions found by update checks (off by default). Nothing is downloaded or installed. */
public final class UpdatesMenu extends ListMenu {

    private final PmGui.Busy busy = new PmGui.Busy();

    public UpdatesMenu(PmGui gui) {
        super(gui, "updates", Placeholders.create(), true);
    }

    @Override
    protected List<MenuItem> entries() {
        if (!gui.plugin().updates().enabled()) {
            return List.of();
        }
        long now = System.currentTimeMillis();
        List<MenuItem> out = new ArrayList<>();
        for (UpdateResult r : gui.plugin().updates().all()) {
            if (!matches(r.plugin(), r.status().name(), r.latest())) {
                continue;
            }
            String key = r.status().name().toLowerCase(Locale.ROOT).replace('_', '-');
            Placeholders ph = Placeholders.create().add("plugin", r.plugin()).add("installed", r.installed())
                    .add("latest", r.latest().isEmpty() ? "-" : r.latest()).add("source", r.source().isEmpty() ? "-" : r.source())
                    .add("ago", gui.ago(now - r.checkedAt())).add("detail", r.detail())
                    .parsed("status", gui.text("update-" + key));
            Material m = switch (r.status()) {
                case UP_TO_DATE -> Material.LIME_CONCRETE;
                case UPDATE_AVAILABLE -> Material.ORANGE_CONCRETE;
                case ERROR -> Material.RED_CONCRETE;
                default -> Material.GRAY_CONCRETE;
            };
            out.add(MenuItem.display(PmGui.retype(template.item("update-item", ph), m)));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item(gui.plugin().updates().enabled() ? "empty-item" : "disabled-item", frame()));
    }

    @Override
    protected Placeholders frame() {
        return Placeholders.create().add("sources", gui.plugin().updates().sources().size());
    }

    @Override
    protected Map<String, Consumer<MenuClick>> actions() {
        return Map.of("check", this::check);
    }

    private void check(MenuClick click) {
        var player = click.player();
        if (!allowed(click, "pluginmanager.updates")) {
            return;
        }
        if (!gui.plugin().updates().enabled()) {
            gui.tell(player, "updates-off-hint", Placeholders.create());
            return;
        }
        if (!busy.tryStart()) {
            return;
        }
        var sources = gui.plugin().updates().sources();
        List<String[]> toCheck = new ArrayList<>();
        for (Plugin p : gui.plugin().getServer().getPluginManager().getPlugins()) {
            if (sources.keySet().stream().anyMatch(k -> k.equalsIgnoreCase(p.getName()))) {
                toCheck.add(new String[]{p.getName(), p.getPluginMeta().getVersion()});
            }
        }
        if (toCheck.isEmpty()) {
            busy.finish();
            gui.tell(player, "updates-no-sources", Placeholders.create());
            return;
        }
        gui.tell(player, "working", Placeholders.create());
        gui.async(() -> {
            for (String[] n : toCheck) {
                gui.plugin().updates().check(n[0], n[1]);
            }
            return toCheck.size();
        }, count -> {
            busy.finish();
            gui.tell(player, "updates-checked", Placeholders.create().add("count", count));
            if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder() == this) {
                refresh();
            }
        }, error -> {
            busy.finish();
            gui.tell(player, "failed", Placeholders.create().add("message", error));
        });
    }
}
