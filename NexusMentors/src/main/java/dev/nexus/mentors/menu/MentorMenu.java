package dev.nexus.mentors.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.mentors.MentorService;
import dev.nexus.mentors.MentorStore;
import dev.nexus.mentors.NexusMentors;
import dev.nexus.mentors.Pair;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** The place to start: ask for a mentor, apply as one, see the queue and your pairs. */
public final class MentorMenu extends Menu {

    private final NexusMentors plugin;
    private final MenuTemplate template;

    public MentorMenu(NexusMentors plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("main")));
    }

    private MentorMenu(NexusMentors plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void render() {
        Player p = viewer();
        MentorService s = plugin.service();
        MentorStore.Profile profile = s.profile(p.getUniqueId()).orElse(null);
        Pair mine = s.pairOfMentee(p.getUniqueId()).orElse(null);
        List<Pair> mentees = s.pairsOfMentor(p.getUniqueId());
        String role = mine != null ? "mentee" : profile != null && profile.state().equals("ACTIVE") ? "mentor" : profile != null ? profile.state().toLowerCase() : "none";
        Placeholders ph = Placeholders.of("role", plugin.messages().text("role." + role, role, p), "mentor", mine == null ? "-" : mine.mentorName(), "count", mentees.size())
                .add("max", s.settings().maxMentees()).add("accepting", profile == null ? "-" : plugin.messages().text(profile.accepting() ? "state.yes" : "state.no", "", p));
        Map<String, Consumer<MenuClick>> a = new HashMap<>();
        a.put("request", c -> {
            s.request(p).thenAccept(r -> main(() -> plugin.messages().send(p, "result." + MentorService.name(r))));
            p.closeInventory();
        });
        a.put("apply", c -> {
            s.apply(p).thenAccept(r -> main(() -> plugin.messages().send(p, "result." + MentorService.name(r))));
            p.closeInventory();
        });
        a.put("browse", c -> new BrowserMenu(plugin).open(p));
        a.put("queue", c -> new QueueMenu(plugin).open(p));
        a.put("toggle", c -> s.toggleAccepting(p).thenAccept(now -> main(() -> {
            plugin.messages().send(p, now ? "info.accepting-on" : "info.accepting-off");
            refresh();
        })));
        a.put("stop", c -> {
            Pair target = mine != null ? mine : mentees.size() == 1 ? mentees.get(0) : null;
            if (target == null) {
                plugin.messages().send(p, mentees.isEmpty() ? "result.not-paired" : "result.many-mentees");
                return;
            }
            ConfirmMenu.builder(plugin).question(plugin.messages().text("confirm.stop", "End the mentoring?", p)).parent(this).onConfirm(who ->
                    s.stop(who, mine != null ? null : target.mentee()).thenAccept(r -> main(() -> {
                        plugin.messages().send(who, r == MentorService.Result.OK ? "info.you-ended" : "result." + MentorService.name(r));
                        who.closeInventory();
                    }))).open(p);
        });
        a.put("report", c -> {
            p.closeInventory();
            plugin.nexus().chatInput().request(p, plugin.messages().text("report.prompt", "Write what happened.", p)).thenAccept(input -> main(() -> {
                if (input.isPresent()) {
                    s.report(p, input.get()).thenAccept(r -> main(() -> plugin.messages().send(p, r == MentorService.Result.OK ? "info.reported" : "result." + MentorService.name(r))));
                }
            }));
        });
        template.apply(this, ph, a);
    }

    private void main(Runnable r) {
        plugin.getServer().getScheduler().runTask(plugin, r);
    }
}
