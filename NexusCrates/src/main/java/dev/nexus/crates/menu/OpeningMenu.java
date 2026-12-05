package dev.nexus.crates.menu;

import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.crates.Animation;
import dev.nexus.crates.Crate;
import dev.nexus.crates.CrateReward;
import dev.nexus.crates.NexusCrates;
import dev.nexus.crates.Opening;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The opening animation. The prize is chosen before the menu opens, so the animation can't change it. Closing the
 * menu early (or logging out) skips to the end and still gives the prize, exactly once.
 * <p>
 * Layout symbol '-' = the strip, left to right. Its middle slot shows the prize at the end.
 */
public final class OpeningMenu extends Menu {

    private final NexusCrates plugin;
    private final MenuTemplate template;
    private final Crate crate;
    private final CrateReward reward;
    private final Opening opening;
    private final UUID viewer;
    private final List<ItemStack> strip = new ArrayList<>();
    private final int steps;
    private int step;
    private boolean done;
    private BukkitTask task;

    public OpeningMenu(NexusCrates plugin, Opening opening, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("opening")), opening, viewer);
    }

    private OpeningMenu(NexusCrates plugin, MenuTemplate template, Opening opening, Player viewer) {
        super(plugin, template.title(plugin.crates().placeholders(opening.crate())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.opening = opening;
        this.crate = opening.crate();
        this.reward = opening.reward();
        this.viewer = viewer.getUniqueId();
        this.steps = Math.max(5, plugin.settingsFile().getInt("opening.steps", 30));
        template.configure(this);
        int width = Math.max(1, template.slots('-').size());
        // strip[i .. i+width-1] is shown at step i; the winner lands in the middle at the last step.
        for (int i = 0; i < steps + width; i++) {
            strip.add(randomIcon());
        }
        strip.set(steps + width / 2, reward.iconCopy());
    }

    private ItemStack randomIcon() {
        // Weighted, so the strip looks like the real odds.
        CrateReward r = crate.pick(ThreadLocalRandom.current());
        return r == null ? reward.iconCopy() : r.iconCopy();
    }

    public boolean isDone() {
        return done;
    }

    @Override
    protected void render() {
        template.apply(this, plugin.crates().placeholders(crate), java.util.Map.of());
        List<Integer> slots = template.slots('-');
        if (crate.animation() == Animation.SHUFFLE) {
            int middle = slots.size() / 2;
            for (int i = 0; i < slots.size(); i++) {
                set(slots.get(i), i == middle ? (step >= steps ? reward.iconCopy() : strip.get(step))
                        : template.item("shuffle-filler", null));
            }
            return;
        }
        if (crate.animation() == Animation.FLASH) {
            int middle = slots.size() / 2;
            for (int i = 0; i < slots.size(); i++) {
                set(slots.get(i), step >= steps ? (i == middle ? reward.iconCopy() : template.item("shuffle-filler", null))
                        : strip.get(step));
            }
            return;
        }
        if (crate.animation() == Animation.CASCADE) {
            int middle = slots.size() / 2;
            int filled = Math.min(slots.size(), (int) Math.ceil((double) step * slots.size() / steps));
            for (int i = 0; i < slots.size(); i++) {
                if (step >= steps) {
                    set(slots.get(i), i == middle ? reward.iconCopy() : template.item("shuffle-filler", null));
                } else if (i < filled) {
                    set(slots.get(i), strip.get(i + step % 7));
                } else {
                    set(slots.get(i), template.item("shuffle-filler", null));
                }
            }
            return;
        }
        for (int i = 0; i < slots.size(); i++) {
            set(slots.get(i), strip.get(Math.min(step, steps) + i));
        }
    }

    @Override
    protected void onOpen(Player player) {
        if (task == null && !done) {
            schedule();
        }
    }

    /** Ticks to wait before the given step: fast at first, slowing down towards the end. */
    private long delay(int i) {
        int max = Math.max(1, plugin.settingsFile().getInt("opening.slowest-tick-delay", 8));
        double t = (double) i / steps;
        return 1 + Math.round(max * t * t * t);
    }

    private void schedule() {
        task = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (done) {
                return;
            }
            step++;
            refresh();
            Player p = plugin.getServer().getPlayer(viewer);
            if (p != null) {
                plugin.nexus().sounds().play(p, plugin.settingsFile().getString("sounds.tick", "click"));
            }
            if (step >= steps) {
                long hold = Math.max(0, plugin.settingsFile().getLong("opening.close-delay-ticks", 30));
                task = plugin.getServer().getScheduler().runTaskLater(plugin, () -> complete(plugin.getServer().getPlayer(viewer), true), hold);
            } else {
                schedule();
            }
        }, delay(step));
    }

    /** Ends the animation and gives the prize (once). */
    public void complete(Player p, boolean close) {
        if (done || p == null) {
            return;
        }
        done = true;
        if (task != null) {
            task.cancel();
        }
        plugin.crates().finish(p, opening);
        if (close && p.getOpenInventory().getTopInventory() != null && p.getOpenInventory().getTopInventory().getHolder() == this) {
            p.closeInventory();
        }
    }

    @Override
    protected void onClose(Player player) {
        complete(player, false);
    }
}
