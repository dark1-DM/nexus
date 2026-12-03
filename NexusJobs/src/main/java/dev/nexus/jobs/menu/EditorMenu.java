package dev.nexus.jobs.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.jobs.Job;
import dev.nexus.jobs.JobEditor;
import dev.nexus.jobs.NexusJobs;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Admin: every job, plus a button to create one. Click a job to edit it. */
public final class EditorMenu extends PaginatedMenu {

    private final NexusJobs plugin;
    private final MenuTemplate template;
    private final Player viewer;

    public EditorMenu(NexusJobs plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("editor")), viewer);
    }

    private EditorMenu(NexusJobs plugin, MenuTemplate template, Player viewer) {
        super(plugin, template.title(null), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        template.configure(this);
        permission(JobEditor.PERMISSION);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (Job job : plugin.catalog().all()) {
            Placeholders ph = plugin.jobs().placeholders(job, 1).add("actions", plugin.editor().actions(job.id()).size())
                    .add("permission", job.permission().isEmpty() ? "-" : job.permission());
            out.add(MenuItem.of(ItemBuilder.retype(template.item("job-item", ph), job.icon()),
                    c -> new JobEditorMenu(plugin, job.id()).parent(this).open(viewer)));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create(), Map.of("new-job", c -> ask(plugin, viewer, "editor.prompt-new-job", this, text -> {
            String id = text.trim().toLowerCase(java.util.Locale.ROOT);
            if (plugin.editor().create(id)) {
                plugin.messages().send(viewer, "editor.created", Placeholders.of("job", id));
                new JobEditorMenu(plugin, id).parent(this).open(viewer);
                return false;
            }
            plugin.messages().send(viewer, "editor.bad-value");
            return true;
        })));
    }

    /** See {@link dev.nexus.menus.ChatPrompt#ask}. */
    static void ask(NexusJobs plugin, Player player, String promptKey, Menu back, java.util.function.Predicate<String> onText) {
        dev.nexus.menus.ChatPrompt.ask(plugin, plugin.messages(), player, promptKey, back, onText);
    }

    /** See {@link dev.nexus.menus.ChatPrompt#askValue}. */
    static void askValue(NexusJobs plugin, Player player, String promptKey, Menu back, java.util.function.Function<String, Boolean> save) {
        dev.nexus.menus.ChatPrompt.askValue(plugin, plugin.messages(), player, promptKey, back, save);
    }
}
