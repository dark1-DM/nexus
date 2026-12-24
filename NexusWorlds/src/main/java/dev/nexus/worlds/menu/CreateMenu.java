package dev.nexus.worlds.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.worlds.CreateArgs;
import dev.nexus.worlds.NexusWorlds;
import dev.nexus.worlds.Result;
import dev.nexus.worlds.WorldKind;
import dev.nexus.worlds.WorldSpec;
import org.bukkit.Difficulty;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Builds a new world by clicking: type, dimension, difficulty, structures; name and seed are typed in chat. */
public final class CreateMenu extends Menu {

    private static final Difficulty[] DIFFICULTIES = {Difficulty.PEACEFUL, Difficulty.EASY, Difficulty.NORMAL, Difficulty.HARD};
    private static final World.Environment[] ENVIRONMENTS = {World.Environment.NORMAL, World.Environment.NETHER, World.Environment.THE_END};

    private final NexusWorlds plugin;
    private final MenuTemplate template;
    private String name = "";
    private WorldKind kind = WorldKind.NORMAL;
    private World.Environment environment = World.Environment.NORMAL;
    private Difficulty difficulty;
    private Long seed;
    private boolean structures;

    public CreateMenu(NexusWorlds plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("create")));
    }

    private CreateMenu(NexusWorlds plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.difficulty = plugin.manager().settings().defaultDifficulty();
        this.structures = plugin.manager().settings().defaultStructures();
        template.configure(this);
    }

    /** The recipe as it stands now, or null while the name is missing. Exposed for tests. */
    public WorldSpec draft() {
        return name.isEmpty() ? null : new WorldSpec(name, environment, kind, seed, difficulty, structures);
    }

    @Override
    protected void render() {
        Placeholders ph = Placeholders.create().add("world", name.isEmpty() ? "-" : name).add("kind", kind.name().toLowerCase(Locale.ROOT))
                .add("environment", WorldsMenu.environmentName(environment)).add("difficulty", difficulty.name().toLowerCase(Locale.ROOT))
                .add("seed", seed == null ? "random" : String.valueOf(seed)).add("structures", structures ? "on" : "off");
        Map<String, Consumer<MenuClick>> handlers = new HashMap<>();
        handlers.put("set-name", click -> ChatPrompt.ask(plugin, plugin.messages(), click.player(), "create.prompt-name", this, text -> {
            String n = text.trim().toLowerCase(Locale.ROOT);
            if (WorldSpec.NAME.matcher(n).matches()) {
                name = n;
            } else {
                plugin.messages().send(click.player(), "error.bad-name", Placeholders.of("detail", text));
            }
            return true;
        }));
        handlers.put("set-seed", click -> ChatPrompt.ask(plugin, plugin.messages(), click.player(), "create.prompt-seed", this, text -> {
            seed = text.trim().equalsIgnoreCase("random") ? null : CreateArgs.parseSeed(text);
            return true;
        }));
        handlers.put("cycle-kind", click -> {
            kind = kind.next();
            refresh();
        });
        handlers.put("cycle-environment", click -> {
            environment = ENVIRONMENTS[(java.util.Arrays.asList(ENVIRONMENTS).indexOf(environment) + 1) % ENVIRONMENTS.length];
            refresh();
        });
        handlers.put("cycle-difficulty", click -> {
            difficulty = DIFFICULTIES[(java.util.Arrays.asList(DIFFICULTIES).indexOf(difficulty) + 1) % DIFFICULTIES.length];
            refresh();
        });
        handlers.put("toggle-structures", click -> {
            structures = !structures;
            refresh();
        });
        handlers.put("create", click -> create(click.player()));
        template.apply(this, ph, handlers);
    }

    private void create(Player p) {
        WorldSpec spec = draft();
        if (spec == null) {
            plugin.messages().send(p, "error.name-missing");
            return;
        }
        if (!p.hasPermission("nexusworlds.create")) {
            return;
        }
        p.closeInventory();
        plugin.messages().send(p, "info.working");
        Result r = plugin.manager().create(spec, p.getUniqueId().toString());
        plugin.report(p, r.ok() ? Result.ok("created", spec.name()) : r);
        if (r.ok()) {
            plugin.nexus().audit().record(p, plugin, "worlds.create", spec.name(), spec.kind() + "/" + spec.environment());
            new WorldsMenu(plugin).open(p);
        } else {
            open(p);
        }
    }
}
