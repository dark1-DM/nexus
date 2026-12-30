package dev.nexus.jobs.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.progress.ProgressType;
import dev.nexus.jobs.Job;
import dev.nexus.jobs.JobCatalog;
import dev.nexus.jobs.JobEditor;
import dev.nexus.jobs.NexusJobs;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.IconPickerMenu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.progress.ProgressSource;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.logging.Logger;

/**
 * Admin: edits one job. The buttons change name, icon, permission, max level, income bonus and salary (typed in
 * chat) or delete the job (confirmed). The content lists the job's actions as written in jobs.yml: left-click sets
 * the money, right-click the XP, shift-left the targets, shift-right deletes it (confirmed). Saved at once.
 */
public final class JobEditorMenu extends PaginatedMenu {

    private final NexusJobs plugin;
    private final MenuTemplate template;
    private final String jobId;

    public JobEditorMenu(NexusJobs plugin, String jobId) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("job-editor")), jobId);
    }

    private JobEditorMenu(NexusJobs plugin, MenuTemplate template, String jobId) {
        super(plugin, template.title(Placeholders.create().parsed("job", name(plugin, jobId))), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.jobId = jobId;
        template.configure(this);
        permission(JobEditor.PERMISSION);
    }

    private static String name(NexusJobs plugin, String id) {
        Job j = plugin.catalog().get(id);
        return j == null ? id : j.name();
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        List<Map<String, Object>> actions = plugin.editor().actions(jobId);
        Logger quiet = Logger.getAnonymousLogger();
        quiet.setUseParentHandlers(false);
        for (int i = 0; i < actions.size(); i++) {
            Map<String, Object> a = actions.get(i);
            int index = i;
            ProgressSource parsed = ProgressSource.parse(a, JobCatalog.VALUE_KEYS, JobCatalog.EXTRA_TYPES, quiet, "editor");
            Object targets = a.get("targets");
            String targetText = targets == null ? plugin.messages().file().getString("menu.any-target", "anything")
                    : targets instanceof Collection<?> c ? String.join(" ", c.stream().map(String::valueOf).toList()) : String.valueOf(targets);
            if (targetText.length() > 48) {
                targetText = targetText.substring(0, 47) + "…";
            }
            String type = String.valueOf(a.get("type")).toUpperCase(Locale.ROOT);
            Placeholders ph = Placeholders.create().add("index", i + 1)
                    .add("type", plugin.messages().file().getString("menu.types." + type, type)).add("targets", targetText)
                    .add("money", String.valueOf(a.getOrDefault("money", 0))).add("xp", String.valueOf(a.getOrDefault("xp", 0)))
                    .parsed("status", parsed == null ? plugin.messages().file().getString("editor.invalid-action", "") : "");
            var item = template.item("action-item", ph);
            if (parsed != null) {
                item = ItemBuilder.retype(item, JobMenu.icon(parsed));
            }
            out.add(MenuItem.of(item, MenuItem.clicks(c -> editAction(c, index), ClickType.RIGHT, ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT)));
        }
        return out;
    }

    private void editAction(MenuClick click, int index) {
        Player p = click.player();
        if (click.isShift() && click.isRight()) {
            ConfirmMenu.builder(plugin).question(plugin.messages().file().getString("editor.action-delete-question", "Delete?"))
                    .onConfirm(pl -> {
                        plugin.messages().send(pl, plugin.editor().removeAction(jobId, index) ? "editor.saved" : "editor.bad-value");
                        open(pl);
                    }).onCancel(this::open).open(p);
        } else if (click.isShift()) {
            EditorMenu.askValue(plugin, p, "editor.prompt-targets", this, t -> plugin.editor().setActionTargets(jobId, index, t));
        } else {
            String key = click.isRight() ? "xp" : "money";
            EditorMenu.askValue(plugin, p, "editor.prompt-" + key, this, t -> {
                try {
                    return plugin.editor().setActionValue(jobId, index, key, Double.parseDouble(t.trim()));
                } catch (NumberFormatException e) {
                    return false;
                }
            });
        }
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        Job job = plugin.catalog().get(jobId);
        if (job == null) {
            return;
        }
        var msgs = plugin.messages().file();
        Placeholders ph = plugin.jobs().placeholders(job, 1)
                .add("permission", job.permission().isEmpty() ? "-" : job.permission())
                .add("income_bonus", job.incomeBonus())
                .add("salary", job.salary() == null ? msgs.getString("menu.no-salary", "none") : job.salary().text());
        JobEditor ed = plugin.editor();
        Map<String, Consumer<MenuClick>> actions = Map.of(
                "rename", c -> EditorMenu.askValue(plugin, c.player(), "editor.prompt-name", this, t -> ed.setName(jobId, t.trim())),
                "icon", c -> IconPickerMenu.create(plugin, null, job.icon(), ph, (pl, m) -> {
                    plugin.messages().send(pl, ed.setIcon(jobId, m) ? "editor.saved" : "editor.bad-value");
                    open(pl);
                }).parent(this).open(c.player()),
                "permission", c -> EditorMenu.askValue(plugin, c.player(), "editor.prompt-permission", this,
                        t -> ed.setPermission(jobId, t.trim())),
                "max-level", c -> EditorMenu.askValue(plugin, c.player(), "editor.prompt-max-level", this, t -> {
                    try {
                        return ed.setMaxLevel(jobId, Integer.parseInt(t.trim()));
                    } catch (NumberFormatException e) {
                        return false;
                    }
                }),
                "income", c -> EditorMenu.askValue(plugin, c.player(), "editor.prompt-income", this, t -> {
                    try {
                        return ed.setIncomeBonus(jobId, Double.parseDouble(t.trim()));
                    } catch (NumberFormatException e) {
                        return false;
                    }
                }),
                "salary", c -> EditorMenu.askValue(plugin, c.player(), "editor.prompt-salary", this, t -> ed.setSalary(jobId, t)),
                "add-action", c -> EditorMenu.askValue(plugin, c.player(), "editor.prompt-action", this, t -> ed.addAction(jobId, t)),
                "delete", c -> ConfirmMenu.builder(plugin).question(msgs.getString("editor.delete-question", "Delete <job>?"))
                        .placeholders(Placeholders.create().parsed("job", job.name()))
                        .onConfirm(pl -> {
                            if (ed.delete(jobId)) {
                                plugin.messages().send(pl, "editor.deleted", Placeholders.of("job", jobId));
                            }
                            new EditorMenu(plugin, pl).open(pl);
                        }).onCancel(this::open).open(c.player()));
        template.apply(this, ph, actions);
    }

    /** Action types the editor accepts (for tab completion and help). */
    public static List<String> types() {
        List<String> out = new ArrayList<>();
        for (ProgressType t : ProgressType.values()) {
            out.add(t.name());
        }
        out.addAll(JobCatalog.EXTRA_TYPES);
        return out;
    }
}
