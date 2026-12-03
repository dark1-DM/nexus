package dev.nexus.jobs.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.progress.ProgressSource;
import dev.nexus.jobs.Job;
import dev.nexus.jobs.JobActions;
import dev.nexus.jobs.JobService;
import dev.nexus.jobs.NexusJobs;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One job: what it pays for (at the player's level, with their income bonus), its perks and upcoming level rewards,
 * and a join or leave button.
 */
public final class JobMenu extends PaginatedMenu {

    private final NexusJobs plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private final String jobId;

    public JobMenu(NexusJobs plugin, Player viewer, Job job) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("job")), viewer, job);
    }

    private JobMenu(NexusJobs plugin, MenuTemplate template, Player viewer, Job job) {
        super(plugin, template.title(Placeholders.create().parsed("job", job.name())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.jobId = job.id();
        template.configure(this);
    }

    private Job job() {
        return plugin.catalog().get(jobId);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        Job job = job();
        if (job == null) {
            return List.of();
        }
        List<MenuItem> out = new ArrayList<>();
        int level = plugin.jobs().level(viewer.getUniqueId(), job);
        double factor = job.incomeMultiplier(level) * plugin.settingsFile().getDouble("payments.money-multiplier", 1)
                * plugin.jobs().boost(viewer);
        double xpFactor = job.xpMultiplier(level) * plugin.settingsFile().getDouble("payments.xp-multiplier", 1)
                * plugin.jobs().boost(viewer);
        for (ProgressSource src : job.actions()) {
            Placeholders ph = actionPlaceholders(plugin, src, src.value("money") * factor, src.value("xp") * xpFactor);
            var item = template.item("action-item", ph);
            out.add(MenuItem.display(ItemBuilder.retype(item, icon(src))));
        }
        List<String> rewardLines = new ArrayList<>();
        for (int lv = level + 1; lv <= job.maxLevel() && lv <= level + 50 && rewardLines.size() < 12; lv++) {
            for (String line : job.rewards().display(lv)) {
                rewardLines.add(plugin.messages().file().getString("menu.reward-line", "<line>").replace("<line>",
                        "<gray>Lv " + lv + ": </gray>" + line));
            }
        }
        if (!rewardLines.isEmpty()) {
            var b = template.itemBuilder("level-rewards-item", plugin.jobs().placeholders(job, level));
            var item = b.build();
            var meta = item.getItemMeta();
            List<Component> lore = new ArrayList<>();
            for (String l : rewardLines) {
                lore.add(plugin.messages().format(l, null, viewer));
            }
            meta.lore(lore);
            item.setItemMeta(meta);
            out.add(MenuItem.display(item));
        }
        return out;
    }

    /** Placeholders for one action: <type> <targets> <money> <xp>. */
    static Placeholders actionPlaceholders(NexusJobs plugin, ProgressSource src, double money, double xp) {
        var msgs = plugin.messages().file();
        String targets = src.keys().matchesAnything() ? msgs.getString("menu.any-target", "anything") : src.keys().toString();
        if (targets.length() > 48) {
            targets = targets.substring(0, 47) + "…";
        }
        return Placeholders.create().add("type", msgs.getString("menu.types." + src.type(), src.type()))
                .add("targets", targets).add("money", plugin.nexus().economy().format(money)).add("xp", JobService.format(xp));
    }

    static org.bukkit.Material icon(ProgressSource src) {
        return switch (src.type()) {
            case "BLOCK_BREAK" -> org.bukkit.Material.IRON_PICKAXE;
            case "BLOCK_PLACE" -> org.bukkit.Material.BRICKS;
            case "HARVEST" -> org.bukkit.Material.WHEAT;
            case "MOB_KILL", "PLAYER_KILL", "DAMAGE_DEALT" -> org.bukkit.Material.IRON_SWORD;
            case "CRAFT" -> org.bukkit.Material.CRAFTING_TABLE;
            case "FISH" -> org.bukkit.Material.FISHING_ROD;
            case "SMELT" -> org.bukkit.Material.FURNACE;
            case "ENCHANT" -> org.bukkit.Material.ENCHANTING_TABLE;
            case "BREED" -> org.bukkit.Material.WHEAT_SEEDS;
            case "TAME" -> org.bukkit.Material.BONE;
            case "CONSUME" -> org.bukkit.Material.BREAD;
            case "PROJECTILE_HIT" -> org.bukkit.Material.BOW;
            case "DAMAGE_TAKEN" -> org.bukkit.Material.SHIELD;
            case "EXPLORE" -> org.bukkit.Material.COMPASS;
            default -> org.bukkit.Material.PAPER;
        };
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        Job job = job();
        if (job == null) {
            return;
        }
        Placeholders ph = JobsMenu.jobPlaceholders(plugin, viewer, job);
        int level = plugin.jobs().level(viewer.getUniqueId(), job);
        List<String> perks = new ArrayList<>();
        for (Job.Perk p : job.perks()) {
            String name = p.effect().getKey().getKey().replace('_', ' ');
            name = Character.toUpperCase(name.charAt(0)) + name.substring(1) + " " + roman(p.amplifier() + 1);
            perks.add(plugin.messages().file().getString("menu.perk-line", "<level>: <effect>")
                    .replace("<level>", String.valueOf(p.level())).replace("<effect>", (level >= p.level() ? "" : "<dark_gray>") + name));
        }
        if (perks.isEmpty()) {
            perks.add(plugin.messages().file().getString("menu.no-perks", "none"));
        }
        template.apply(this, ph, Map.of("leaderboard", c -> new TopMenu(plugin, viewer, jobId).parent(this).open(viewer)));
        for (int slot : template.slots('I')) {
            var item = ItemBuilder.retype(template.item("info-item", ph), job.icon());
            var meta = item.getItemMeta();
            List<Component> lore = new ArrayList<>();
            for (String line : template.section().getStringList("info-item.lore")) {
                if (line.trim().equals("<perks>")) {
                    perks.forEach(p -> lore.add(plugin.messages().format(p, ph, viewer)));
                } else {
                    lore.add(plugin.messages().format(line, ph, viewer));
                }
            }
            meta.lore(lore);
            item.setItemMeta(meta);
            set(slot, MenuItem.display(item));
        }
        boolean joined = plugin.jobs().isIn(viewer.getUniqueId(), job);
        for (int slot : template.slots('J')) {
            set(slot, MenuItem.of(template.item(joined ? "leave-item" : "join-item", ph), c -> {
                if (joined) {
                    confirmLeave(job);
                } else {
                    JobsMenu.confirmJoin(plugin, viewer, job, this);
                }
            }));
        }
    }

    private void confirmLeave(Job job) {
        ConfirmMenu.builder(plugin).question(plugin.messages().file().getString("leave.question", "Leave <job>?"))
                .placeholders(Placeholders.create().parsed("job", job.name()))
                .infoItem(ItemBuilder.of(job.icon()).name(job.name()).build())
                .onConfirm(p -> {
                    JobActions.leave(plugin, p, job);
                    open(p);
                })
                .onCancel(this::open)
                .open(viewer);
    }

    private static String roman(int n) {
        String[] r = {"I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};
        return n >= 1 && n <= 10 ? r[n - 1] : String.valueOf(n).toUpperCase(Locale.ROOT);
    }
}
