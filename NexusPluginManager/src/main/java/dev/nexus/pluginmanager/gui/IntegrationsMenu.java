package dev.nexus.pluginmanager.gui;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.pluginmanager.integration.Check;
import dev.nexus.pluginmanager.integration.Finding;
import dev.nexus.pluginmanager.integration.IntegrationStatus;
import dev.nexus.pluginmanager.integration.SupportLevel;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Support level of every plugin in the inventory. Levels are exactly what the integration manager evaluated: nothing is
 * "Fully tested" unless a recorded test run covers the installed version.
 */
public final class IntegrationsMenu extends ListMenu {

    private final GuiData data;

    public IntegrationsMenu(PmGui gui, GuiData data) {
        super(gui, "integrations", Placeholders.create(), true);
        this.data = data;
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (IntegrationStatus s : data.integrations()) {
            if (!matches(s.plugin().id(), String.join(" ", s.installed()), s.level().name())) {
                continue;
            }
            Placeholders ph = Placeholders.create().add("name", s.plugin().id()).parsed("level", gui.level(s.level()))
                    .add("installed", s.installed().isEmpty() ? "-" : String.join(", ", s.installed()))
                    .add("hook", s.nexusHook().isEmpty() ? "-" : s.nexusHook())
                    .add("adapter", s.hasAdapter() ? gui.text("adapter-yes") : gui.text("adapter-no"))
                    .add("note", s.testedNote());
            ItemBuilder b = template.itemBuilder("integration-item", ph);
            out.add(MenuItem.of(PmGui.retype(b.build(), PmGui.levelMaterial(s.level())), click -> {
                if (allowed(click, "pluginmanager.integrations")) {
                    openChecks(gui, s, this, click.player());
                }
            }));
        }
        return out;
    }

    @Override
    protected Placeholders frame() {
        return Placeholders.create().add("findings", data.findings().size());
    }

    @Override
    protected Map<String, Consumer<MenuClick>> actions() {
        return Map.of("overlaps", click -> {
            if (!allowed(click, "pluginmanager.integrations")) {
                return;
            }
            List<LinesMenu.Line> lines = new ArrayList<>();
            for (Finding f : data.findings()) {
                lines.add(new LinesMenu.Line(Material.ORANGE_CONCRETE, "<#FFB454><detail>",
                        f.advice().isEmpty() ? List.of() : List.of("<gray><advice>"),
                        Placeholders.create().add("detail", f.detail()).add("advice", f.advice())));
            }
            child(click, new LinesMenu(gui, gui.text("heading-overlaps"), lines));
        });
    }

    /** The adapter checks of one integration as a list: passed or failed, with the detail each check reported. */
    static void openChecks(PmGui gui, IntegrationStatus s, Menu parent, Player player) {
        List<LinesMenu.Line> lines = new ArrayList<>();
        lines.add(new LinesMenu.Line(PmGui.levelMaterial(s.level()), "<white><bold><name>",
                List.of("<gray>Level: <level>", "<gray>Installed: <white><installed>"),
                Placeholders.create().add("name", s.plugin().id()).parsed("level", gui.level(s.level()))
                        .add("installed", s.installed().isEmpty() ? "-" : String.join(", ", s.installed()))));
        if (s.level() == SupportLevel.DETECTED && s.checks().isEmpty()) {
            lines.add(new LinesMenu.Line(Material.PAPER, "<gray>" + gui.text(s.hasAdapter() ? "no-checks-ran" : "no-adapter"),
                    List.of(), Placeholders.create()));
        }
        for (Check c : s.checks()) {
            lines.add(new LinesMenu.Line(c.passed() ? Material.LIME_CONCRETE : Material.RED_CONCRETE,
                    (c.passed() ? "<#5CE1A0>passed " : "<#FF5C7A>failed ") + "<white><feature>",
                    c.detail().isEmpty() ? List.of() : List.of("<gray><detail>"),
                    Placeholders.create().add("feature", c.feature()).add("detail", c.detail())));
        }
        if (!s.testedNote().isEmpty()) {
            lines.add(new LinesMenu.Line(Material.WRITABLE_BOOK, "<gray><note>", List.of(),
                    Placeholders.create().add("note", s.testedNote())));
        }
        LinesMenu menu = new LinesMenu(gui, s.plugin().id() + " - " + gui.text("heading-checks"), lines);
        menu.parent(parent);
        menu.open(player);
    }
}
