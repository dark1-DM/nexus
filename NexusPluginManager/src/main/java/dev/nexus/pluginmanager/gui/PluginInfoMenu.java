package dev.nexus.pluginmanager.gui;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.pluginmanager.PluginInfo;
import dev.nexus.pluginmanager.integration.IntegrationStatus;
import dev.nexus.pluginmanager.integration.SupportLevel;
import dev.nexus.pluginmanager.scan.DependencyAnalyzer;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** One plugin: facts from its descriptor and shortcuts to its dependencies, integration, commands and files. */
public final class PluginInfoMenu extends Menu {

    private final PmGui gui;
    private final GuiData data;
    private final PluginInfo info;
    private final MenuTemplate template;

    public PluginInfoMenu(PmGui gui, GuiData data, PluginInfo info) {
        this(gui, data, info, gui.template("plugin"));
    }

    private PluginInfoMenu(PmGui gui, GuiData data, PluginInfo info, MenuTemplate template) {
        super(gui.plugin(), template.title(Placeholders.of("name", info.name())), template.rows());
        this.gui = gui;
        this.data = data;
        this.info = info;
        this.template = template;
        template.configure(this);
    }

    public PluginInfo info() {
        return info;
    }

    private static String join(List<String> list) {
        return list.isEmpty() ? "-" : String.join(", ", list);
    }

    @Override
    protected void render() {
        var problems = data.problemsOf(info.name());
        var status = data.integrationOf(info.name());
        var snapshot = data.snapshot();
        String state = !info.enabled() ? "<#FF5C7A>● " + gui.text("state-disabled")
                : problems.isEmpty() ? "<#5CE1A0>● " + gui.text("state-enabled") : "<#FFB454>● " + gui.text("state-problems");
        var errors = gui.plugin().errors();
        long errorKinds = errors == null ? 0 : errors.collector().groups().stream()
                .filter(g -> g.plugin().equalsIgnoreCase(info.name())).count();
        var update = gui.plugin().updates().last(info.name());
        Placeholders ph = Placeholders.create().add("name", info.name()).add("version", info.version()).parsed("status", state)
                .add("kind", gui.text(info.nexus() ? "kind-nexus" : "kind-third")).add("authors", join(info.authors()))
                .add("api", info.apiVersion().isEmpty() ? "-" : info.apiVersion()).add("main", info.mainClass())
                .add("website", info.website().isEmpty() ? "-" : info.website()).add("order", info.loadIndex() + 1)
                .add("description", info.description().isEmpty() ? "-" : info.description())
                .add("requires", join(info.hardDepends())).add("optional", join(info.softDepends()))
                .add("required-by", join(DependencyAnalyzer.requiredBy(snapshot, info.name(), true)))
                .parsed("problems", problems.isEmpty() ? "<#5CE1A0>none" : "<#FF5C7A>" + problems.size())
                .parsed("level", status.map(s -> gui.level(s.level())).orElse("<dark_gray>-"))
                .add("level-note", status.map(this::levelNote).orElse("Not a plugin Nexus has an inventory entry for."))
                .add("commands", info.commands().size()).add("permissions", info.permissions().size())
                .add("errors", errorKinds)
                .add("update", update.map(u -> u.status().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ')).orElse("not checked"));
        Map<String, Consumer<MenuClick>> handlers = new HashMap<>();
        handlers.put("dependencies", click -> gui.open(click.player(), "dependencies", info.name(), this));
        handlers.put("integration", this::integration);
        handlers.put("commands", click -> list(click, "commands", info.commands(), Material.COMMAND_BLOCK));
        handlers.put("permissions", click -> list(click, "permissions", info.permissions(), Material.NAME_TAG));
        handlers.put("errors", click -> gui.open(click.player(), "errors", info.name(), this));
        handlers.put("configs", click -> gui.open(click.player(), "configs", info.name(), this));
        handlers.put("backups", click -> gui.open(click.player(), "backups", info.name(), this));
        handlers.put("updates", click -> gui.open(click.player(), "updates", null, this));
        template.apply(this, ph, handlers);
    }

    private String levelNote(IntegrationStatus s) {
        if (s.level() == SupportLevel.FULLY_TESTED) {
            return "A recorded test covers this version.";
        }
        return s.hasAdapter() ? "No recorded test for this version." : "No adapter yet: only detected.";
    }

    private void integration(MenuClick click) {
        if (!gui.check(click.player(), "pluginmanager.integrations")) {
            return;
        }
        var status = data.integrationOf(info.name());
        if (status.isEmpty()) {
            gui.tell(click.player(), "no-integration", Placeholders.of("name", info.name()));
            return;
        }
        IntegrationsMenu.openChecks(gui, status.get(), this, click.player());
    }

    private void list(MenuClick click, String heading, List<String> values, Material material) {
        Placeholders none = Placeholders.create();
        List<LinesMenu.Line> lines = new ArrayList<>();
        for (String value : values.stream().sorted(String.CASE_INSENSITIVE_ORDER).toList()) {
            lines.add(new LinesMenu.Line(material, "<white><value>", List.of(),
                    Placeholders.create().add("value", value)));
        }
        LinesMenu menu = new LinesMenu(gui, info.name() + " - " + gui.text("heading-" + heading), lines);
        menu.parent(this);
        menu.open(click.player());
    }
}
