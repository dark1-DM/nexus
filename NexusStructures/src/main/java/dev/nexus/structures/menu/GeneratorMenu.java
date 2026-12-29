package dev.nexus.structures.menu;

import dev.nexus.menus.MenuItem;
import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.structures.NexusStructures;
import dev.nexus.structures.command.StructureCommands;
import dev.nexus.structures.generator.BuildingGenerator;
import dev.nexus.structures.generator.GeneratorException;
import dev.nexus.structures.generator.GeneratorRegistry;
import dev.nexus.structures.generator.GeneratorService;
import dev.nexus.structures.generator.Spec;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The building generator: the type on the left, one button per setting (left click raises or goes to the next choice, right click
 * lowers or goes back, shift jumps five steps), then turn, mirror, footprint, save and build.
 */
public final class GeneratorMenu extends Menu {

    private static final String[] MIRRORS = {"none", "east-west", "north-south", "both"};

    private final NexusStructures plugin;
    private final MenuTemplate template;
    private BuildingGenerator generator;
    private Map<String, String> values;
    private int rotation;
    private int mirror;

    /** Opens on the given generator id, or the first one when null or unknown. */
    public GeneratorMenu(NexusStructures plugin, String type) {
        this(plugin, type, MenuTemplate.from(plugin.menus().getSection("generator")));
    }

    private GeneratorMenu(NexusStructures plugin, String type, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        BuildingGenerator wanted = type == null ? null : plugin.generators().registry().get(type);
        select(wanted != null ? wanted : plugin.generators().registry().all().stream().findFirst().orElse(null));
        template.configure(this);
    }

    private void select(BuildingGenerator g) {
        generator = g;
        values = g == null ? new LinkedHashMap<>() : GeneratorRegistry.defaultsOf(g);
    }

    private GeneratorRegistry.Design design(Player viewer) throws GeneratorException {
        GeneratorService service = plugin.generators();
        return service.registry().design(generator.id(), values, service.volumeLimit(viewer.hasPermission("nexusstructures.admin")));
    }

    @Override
    protected void render() {
        if (generator == null) {
            return;
        }
        Player viewer = viewer();
        GeneratorService service = plugin.generators();
        List<BuildingGenerator> all = service.registry().all();
        GeneratorRegistry.Design design = null;
        String problem = "";
        try {
            design = design(viewer);
        } catch (GeneratorException e) {
            problem = plugin.messages().text("generate.error." + e.code(), e.code(), viewer).replace("<detail>", e.detail())
                    .replace("<prefix>", "");
        }
        Placeholders ph = Placeholders.create().parsed("name", generator.name()).parsed("description", generator.description())
                .add("type", generator.id()).add("rotation", rotation).add("mirror", MIRRORS[mirror]).add("seconds", plugin.service().settings().previewSeconds())
                .add("count", all.size());
        if (design != null) {
            ph.add("size", design.size()[0] + "x" + design.size()[1] + "x" + design.size()[2]).add("volume", design.volume())
                    .add("limit", service.volumeLimit(viewer.hasPermission("nexusstructures.admin")));
        } else {
            ph.add("size", "-").add("volume", "-").add("limit", service.volumeLimit(viewer.hasPermission("nexusstructures.admin")));
        }
        ph.parsed("problem", problem);

        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("type", MenuItem.clicks(c -> {
            int at = Math.max(0, all.indexOf(generator));
            select(all.get((at + (c.isRight() ? all.size() - 1 : 1)) % all.size()));
            refresh();
        }, ClickType.RIGHT));
        actions.put("rotate", c -> {
            rotation = (rotation + 90) % 360;
            refresh();
        });
        actions.put("mirror", c -> {
            mirror = (mirror + 1) % 4;
            refresh();
        });
        actions.put("preview", c -> {
            try {
                GeneratorRegistry.Design d = design(c.player());
                StructureCommands.outline(plugin, c.player(), d.size()[0], d.size()[1], d.size()[2], generator.groundOffset(), rotation, mirror);
                c.player().closeInventory();
                plugin.messages().send(c.player(), "preview-on", Placeholders.of("seconds", plugin.service().settings().previewSeconds()));
            } catch (GeneratorException e) {
                plugin.messages().send(c.player(), "generate.error." + e.code(), Placeholders.of("detail", e.detail()));
            }
        });
        actions.put("save", c -> start(c.player(), false));
        actions.put("build", c -> start(c.player(), true));
        template.apply(this, ph, actions);

        List<Integer> typeSlots = template.slots('t');
        for (int slot : typeSlots) {
            set(slot, ItemBuilder.retype(template.item("type-item", ph), generator.icon()), actions.get("type"));
        }
        List<Integer> slots = template.slots('p');
        List<Spec> specs = GeneratorRegistry.specsOf(generator);
        for (int i = 0; i < slots.size() && i < specs.size(); i++) {
            Spec spec = specs.get(i);
            Placeholders row = Placeholders.create().addAll(ph).parsed("label", spec.label()).add("value", values.get(spec.key()))
                    .add("range", spec.isNumber() ? spec.min() + " to " + spec.max() : String.join(", ", spec.choices()));
            Material icon = spec.icon().isItem() ? spec.icon() : Material.PAPER;
            set(slots.get(i), ItemBuilder.retype(template.item(spec.isNumber() ? "number-item" : "choice-item", row), icon), MenuItem.clicks(c -> {
                int steps = c.isShift() ? 5 : 1;
                values.put(spec.key(), spec.shifted(values.get(spec.key()), c.isRight() ? -steps : steps));
                refresh();
            }, ClickType.RIGHT, ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT));
        }
        for (int slot : template.slots('i')) {
            set(slot, ItemBuilder.retype(template.item(design == null ? "problem-item" : "info-item", ph), generator.icon()), null);
        }
    }

    private void start(Player p, boolean place) {
        if (!p.hasPermission(GeneratorService.PERMISSION)) {
            return;
        }
        GeneratorService service = plugin.generators();
        try {
            p.closeInventory();
            plugin.messages().send(p, "generate.working", Placeholders.of("type", generator.id()));
            service.prepare(p, generator.id(), values, null).whenComplete((built, error) -> {
                if (error != null) {
                    plugin.getLogger().warning("Generator " + generator.id() + " failed: " + error);
                    plugin.messages().send(p, "generate.error.failed");
                    return;
                }
                String name = built.loaded().meta().name();
                if (!place) {
                    plugin.messages().send(p, "generate.saved", Placeholders.create().add("id", built.loaded().id()).parsed("name", name));
                    return;
                }
                service.place(p, built, p.getLocation(), rotation, mirror, false).thenAccept(r -> StructureCommands.report(plugin, p, r, name));
            });
        } catch (GeneratorException e) {
            plugin.messages().send(p, "generate.error." + e.code().toLowerCase(Locale.ROOT), Placeholders.of("detail", e.detail()));
        }
    }
}
