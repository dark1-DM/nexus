package dev.nexus.mentors;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.progress.ProgressType;
import dev.nexus.core.reward.RewardBundle;
import dev.nexus.friends.FriendService;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Mentors, new players and the pairs between them. Safety first: a mentor needs playtime (and, if configured, a staff approval), new players
 * are the only ones who can ask, accounts on one address cannot be paired, everything said in the pair chat goes through the server (and is
 * logged and can be read by staff), a report is one command away, and rewards are paid once per new player and capped per mentor and day.
 */
public final class MentorService {

    public enum Result { OK, PENDING, TOO_NEW, ALREADY, NOT_MENTOR, NOT_NEWBIE, IS_MENTOR, QUEUED, FULL_QUEUE, NOT_QUEUED, MENTEE_TAKEN, MENTOR_FULL, BEFORE, SAME_ADDRESS,
        NOT_PAIRED, NOT_ACCEPTING, OFFLINE, BLOCKED, TOO_LONG, EMPTY, SELF, NOT_FOUND, FAILED }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final MentorStore store;
    private final ConfigFile config;
    private final MessageBundle messages;
    private final LongSupplier clock;
    private volatile MentorSettings settings;
    private final Map<UUID, MentorStore.Profile> profiles = new ConcurrentHashMap<>();
    private final Map<UUID, Pair> byMentee = new ConcurrentHashMap<>();
    private final Map<UUID, List<Pair>> byMentor = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Integer>> counters = new ConcurrentHashMap<>();
    private final Set<String> dirty = ConcurrentHashMap.newKeySet();

    public MentorService(Plugin plugin, NexusAPI nexus, MentorStore store, ConfigFile config, MessageBundle messages, MentorSettings settings, LongSupplier clock) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.config = config;
        this.messages = messages;
        this.settings = settings;
        this.clock = clock;
    }

    public MentorStore store() {
        return store;
    }

    public MentorSettings settings() {
        return settings;
    }

    public void update(MentorSettings s) {
        this.settings = s;
    }

    private FriendService friends() {
        var reg = plugin.getServer().getServicesManager().getRegistration(FriendService.class);
        return reg == null ? null : reg.getProvider();
    }

    private long playtime(Player p) {
        return nexus.players().get(p).map(n -> n.playtimeSeconds()).orElse(0L);
    }

    // ---- cache ----

    public CompletableFuture<Void> load(Player p) {
        UUID id = p.getUniqueId();
        CompletableFuture<Void> a = store.profile(id).thenAccept(o -> o.ifPresentOrElse(pr -> profiles.put(id, pr), () -> profiles.remove(id)));
        CompletableFuture<Void> b = store.activePairsOf(id).thenCompose(list -> {
            byMentee.remove(id);
            byMentor.remove(id);
            List<CompletableFuture<?>> loads = new ArrayList<>();
            for (Pair pr : list) {
                if (pr.mentee().equals(id)) {
                    byMentee.put(id, pr);
                    loads.add(store.counters(pr.id()).thenAccept(m -> counters.put(pr.id(), new ConcurrentHashMap<>(m))));
                } else {
                    byMentor.computeIfAbsent(id, k -> new java.util.concurrent.CopyOnWriteArrayList<>()).add(pr);
                }
            }
            return CompletableFuture.allOf(loads.toArray(new CompletableFuture[0]));
        });
        return CompletableFuture.allOf(a, b).thenCompose(v -> payOwed(p));
    }

    public void unload(UUID id) {
        Pair mine = byMentee.remove(id);
        if (mine != null) {
            flush(mine.id());
            counters.remove(mine.id());
        }
        byMentor.remove(id);
        profiles.remove(id);
    }

    public Optional<Pair> pairOfMentee(UUID id) {
        return Optional.ofNullable(byMentee.get(id));
    }

    public List<Pair> pairsOfMentor(UUID id) {
        return byMentor.getOrDefault(id, List.of());
    }

    public Optional<MentorStore.Profile> profile(UUID id) {
        return Optional.ofNullable(profiles.get(id));
    }

    public boolean isActiveMentor(UUID id) {
        MentorStore.Profile p = profiles.get(id);
        return p != null && p.state().equals("ACTIVE");
    }

    // ---- becoming a mentor ----

    public CompletableFuture<Result> apply(Player p) {
        if (profiles.containsKey(p.getUniqueId()) && !profiles.get(p.getUniqueId()).state().equals("REVOKED")) {
            return done(Result.ALREADY);
        }
        if (profiles.containsKey(p.getUniqueId())) {
            return done(Result.NOT_MENTOR); // revoked by staff
        }
        if (byMentee.containsKey(p.getUniqueId())) {
            return done(Result.NOT_NEWBIE);
        }
        if (playtime(p) < settings.mentorMinHours() * 3600L) {
            return done(Result.TOO_NEW);
        }
        String state = settings.autoApprove() ? "ACTIVE" : "PENDING";
        MentorStore.Profile pr = new MentorStore.Profile(p.getUniqueId(), p.getName(), state, clock.getAsLong(), true);
        return store.saveProfile(pr).thenApply(v -> {
            profiles.put(p.getUniqueId(), pr);
            if (state.equals("PENDING")) {
                sync(() -> notifyStaff("staff.application", Placeholders.of("player", p.getName())));
            }
            return state.equals("ACTIVE") ? Result.OK : Result.PENDING;
        });
    }

    /** Staff: approve (state ACTIVE) or revoke (REVOKED) the mentor profile of any player. Revoking also ends their pairs. */
    public CompletableFuture<Result> setMentorState(UUID id, String name, boolean approve) {
        return store.profile(id).thenCompose(o -> {
            if (o.isEmpty() && !approve) {
                return done(Result.NOT_FOUND);
            }
            String state = approve ? "ACTIVE" : "REVOKED";
            CompletableFuture<?> write = o.isPresent() ? store.setState(id, state) : store.saveProfile(new MentorStore.Profile(id, name, state, clock.getAsLong(), true));
            return write.thenCompose(x -> approve ? done(null) : store.activePairsOf(id).thenCompose(list -> {
                List<CompletableFuture<?>> ends = new ArrayList<>();
                for (Pair pr : list) {
                    if (pr.mentor().equals(id)) {
                        ends.add(endPair(pr, "REVOKED"));
                    }
                }
                return CompletableFuture.allOf(ends.toArray(new CompletableFuture[0]));
            })).thenApply(x -> {
                MentorStore.Profile cached = profiles.get(id);
                if (cached != null) {
                    profiles.put(id, new MentorStore.Profile(id, cached.name(), state, cached.since(), cached.accepting()));
                }
                return Result.OK;
            });
        });
    }

    public CompletableFuture<Boolean> toggleAccepting(Player p) {
        MentorStore.Profile pr = profiles.get(p.getUniqueId());
        if (pr == null || !pr.state().equals("ACTIVE")) {
            return done(false);
        }
        boolean now = !pr.accepting();
        return store.setAccepting(p.getUniqueId(), now).thenApply(n -> {
            profiles.put(p.getUniqueId(), new MentorStore.Profile(pr.player(), pr.name(), pr.state(), pr.since(), now));
            return now;
        });
    }

    // ---- asking and matching ----

    public CompletableFuture<Result> request(Player p) {
        UUID id = p.getUniqueId();
        if (isActiveMentor(id) || profiles.containsKey(id)) {
            return done(Result.IS_MENTOR);
        }
        if (byMentee.containsKey(id)) {
            return done(Result.ALREADY);
        }
        if (playtime(p) >= settings.newbieMaxHours() * 3600L) {
            return done(Result.NOT_NEWBIE);
        }
        return store.enqueue(id, p.getName(), clock.getAsLong(), settings.maxQueue()).thenCompose(n -> {
            if (n < 0) {
                return done(Result.FULL_QUEUE);
            }
            sync(() -> {
                for (Player m : plugin.getServer().getOnlinePlayers()) {
                    if (isActiveMentor(m.getUniqueId()) && profiles.get(m.getUniqueId()).accepting()) {
                        messages.send(m, "info.new-request", Placeholders.of("player", p.getName()));
                    }
                }
            });
            if (settings.autoMatch()) {
                return autoMatch(p);
            }
            return done(Result.QUEUED);
        });
    }

    private CompletableFuture<Result> autoMatch(Player mentee) {
        for (Player m : plugin.getServer().getOnlinePlayers()) {
            MentorStore.Profile pr = profiles.get(m.getUniqueId());
            if (pr != null && pr.state().equals("ACTIVE") && pr.accepting() && pairsOfMentor(m.getUniqueId()).size() < settings.maxMentees()
                    && !sameAddress(m, mentee)) {
                return accept(m, mentee.getUniqueId());
            }
        }
        return done(Result.QUEUED);
    }

    public CompletableFuture<Result> cancelRequest(Player p) {
        return store.dequeue(p.getUniqueId()).thenApply(n -> n > 0 ? Result.OK : Result.NOT_QUEUED);
    }

    public CompletableFuture<Result> accept(Player mentor, UUID menteeId) {
        MentorStore.Profile pr = profiles.get(mentor.getUniqueId());
        if (pr == null || !pr.state().equals("ACTIVE")) {
            return done(Result.NOT_MENTOR);
        }
        if (!pr.accepting()) {
            return done(Result.NOT_ACCEPTING);
        }
        if (menteeId.equals(mentor.getUniqueId())) {
            return done(Result.SELF);
        }
        Player mentee = plugin.getServer().getPlayer(menteeId);
        if (mentee == null) {
            return done(Result.OFFLINE);
        }
        if (settings.blockSameAddress() && sameAddress(mentor, mentee)) {
            return done(Result.SAME_ADDRESS);
        }
        FriendService friends = friends();
        if (friends != null && (friends.blocked(menteeId, mentor.getUniqueId()) || friends.blocked(mentor.getUniqueId(), menteeId))) {
            return done(Result.BLOCKED);
        }
        long notBefore = clock.getAsLong() - settings.requestExpireHours() * 3_600_000L;
        return store.request(menteeId, notBefore).thenCompose(req -> {
            if (req.isEmpty()) {
                return done(Result.NOT_QUEUED);
            }
            return store.match(mentor.getUniqueId(), mentor.getName(), menteeId, mentee.getName(), clock.getAsLong(), playtime(mentee), settings.maxMentees(), true).thenApply(m -> {
                switch (m.result()) {
                    case OK -> {
                        byMentee.put(menteeId, m.pair());
                        byMentor.computeIfAbsent(mentor.getUniqueId(), k -> new java.util.concurrent.CopyOnWriteArrayList<>()).add(m.pair());
                        counters.put(m.pair().id(), new ConcurrentHashMap<>());
                        sync(() -> {
                            messages.send(mentee, "info.matched-mentee", Placeholders.of("player", mentor.getName()));
                            messages.send(mentor, "info.matched-mentor", Placeholders.of("player", mentee.getName()));
                        });
                        return Result.OK;
                    }
                    case MENTEE_TAKEN -> {
                        return Result.MENTEE_TAKEN;
                    }
                    case MENTOR_FULL -> {
                        return Result.MENTOR_FULL;
                    }
                    case BEFORE -> {
                        return Result.BEFORE;
                    }
                    default -> {
                        return Result.NOT_QUEUED;
                    }
                }
            });
        });
    }

    // ---- ending ----

    private CompletableFuture<Integer> endPair(Pair pair, String reason) {
        return store.end(pair.id(), reason, clock.getAsLong()).thenApply(n -> {
            byMentee.remove(pair.mentee(), pair);
            List<Pair> list = byMentor.get(pair.mentor());
            if (list != null) {
                list.removeIf(x -> x.id().equals(pair.id()));
            }
            flush(pair.id());
            counters.remove(pair.id());
            return n;
        });
    }

    /** A mentee ends their mentoring, or a mentor ends one of theirs (the named mentee, or the only one). */
    public CompletableFuture<Result> stop(Player p, UUID menteeId) {
        Pair pair = byMentee.get(p.getUniqueId());
        if (pair == null) {
            List<Pair> mine = pairsOfMentor(p.getUniqueId());
            pair = mine.stream().filter(x -> menteeId == null ? mine.size() == 1 : x.mentee().equals(menteeId)).findFirst().orElse(null);
        }
        if (pair == null) {
            return done(Result.NOT_PAIRED);
        }
        Pair finalPair = pair;
        return endPair(pair, "STOPPED").thenApply(n -> {
            UUID other = finalPair.mentee().equals(p.getUniqueId()) ? finalPair.mentor() : finalPair.mentee();
            sync(() -> {
                Player o = plugin.getServer().getPlayer(other);
                if (o != null) {
                    messages.send(o, "info.ended", Placeholders.of("player", p.getName()));
                }
            });
            return n > 0 ? Result.OK : Result.NOT_PAIRED;
        });
    }

    // ---- chat and reports ----

    /** Sends a line to the people in the pair of the sender. Plain text only, logged, visible to staff with the spy permission. */
    public Result chat(Player from, String text) {
        String clean = clean(text);
        if (clean.isEmpty()) {
            return Result.EMPTY;
        }
        if (clean.length() > settings.chatMax()) {
            return Result.TOO_LONG;
        }
        List<Player> to = new ArrayList<>();
        Pair as = byMentee.get(from.getUniqueId());
        if (as != null) {
            Player m = plugin.getServer().getPlayer(as.mentor());
            if (m != null) {
                to.add(m);
            }
        } else {
            for (Pair pr : pairsOfMentor(from.getUniqueId())) {
                Player m = plugin.getServer().getPlayer(pr.mentee());
                if (m != null) {
                    to.add(m);
                }
            }
            if (pairsOfMentor(from.getUniqueId()).isEmpty()) {
                return Result.NOT_PAIRED;
            }
        }
        if (to.isEmpty()) {
            return Result.OFFLINE;
        }
        FriendService friends = friends();
        Component line = messages.get("chat.line", Placeholders.of("player", from.getName())).append(Component.text(clean));
        from.sendMessage(line);
        for (Player t : to) {
            if (friends != null && friends.blocked(t.getUniqueId(), from.getUniqueId())) {
                continue;
            }
            t.sendMessage(line);
        }
        if (settings.logChat()) {
            plugin.getLogger().info("[mentor-chat] " + from.getName() + " -> " + String.join(",", to.stream().map(Player::getName).toList()) + ": " + clean);
        }
        Component spy = messages.get("chat.spy", Placeholders.of("from", from.getName(), "to", String.join(",", to.stream().map(Player::getName).toList()))).append(Component.text(clean));
        for (Player s : plugin.getServer().getOnlinePlayers()) {
            if (s.hasPermission("nexusmentors.spy") && !s.equals(from) && !to.contains(s)) {
                s.sendMessage(spy);
            }
        }
        return Result.OK;
    }

    static String clean(String text) {
        StringBuilder sb = new StringBuilder();
        for (char c : text.toCharArray()) {
            if (c >= 32 && c != 127 && c != '§') {
                sb.append(c);
            }
        }
        return sb.toString().trim();
    }

    public CompletableFuture<Result> report(Player p, String text) {
        String clean = clean(text);
        if (clean.isEmpty()) {
            return done(Result.EMPTY);
        }
        return store.report(p.getUniqueId(), p.getName(), clean, clock.getAsLong()).thenApply(n -> {
            sync(() -> notifyStaff("staff.report", Placeholders.of("player", p.getName())));
            plugin.getLogger().warning("[mentor-report] " + p.getName() + ": " + clean);
            return Result.OK;
        });
    }

    private void notifyStaff(String key, Placeholders ph) {
        for (Player s : plugin.getServer().getOnlinePlayers()) {
            if (s.hasPermission("nexusmentors.staff")) {
                messages.send(s, key, ph);
            }
        }
    }

    // ---- milestones ----

    /** The mentee did something that may count towards a progress milestone. */
    public void progress(Player mentee, ProgressType type, String key, int amount) {
        Pair pair = byMentee.get(mentee.getUniqueId());
        if (pair == null || amount <= 0) {
            return;
        }
        for (MentorSettings.Milestone m : settings.milestones()) {
            if (m.progress() != type || !(m.key().equals("*") || m.key().equalsIgnoreCase(key))) {
                continue;
            }
            Map<String, Integer> mine = counters.computeIfAbsent(pair.id(), k -> new ConcurrentHashMap<>());
            int now = mine.merge(m.id(), amount, Integer::sum);
            dirty.add(pair.id());
            if (now >= m.amount()) {
                mine.put(m.id(), m.amount());
                reach(pair, m);
            }
        }
    }

    /** Once a minute: playtime milestones, graduation, counters to disk. */
    public void tick() {
        long now = clock.getAsLong();
        store.purgeQueue(now - settings.requestExpireHours() * 3_600_000L);
        for (Pair pair : new ArrayList<>(byMentee.values())) {
            Player mentee = plugin.getServer().getPlayer(pair.mentee());
            if (mentee == null) {
                continue;
            }
            long total = playtime(mentee);
            long together = Math.max(0, total - pair.basePlaytime()) / 60;
            for (MentorSettings.Milestone m : settings.milestones()) {
                if (m.type().equals("playtime-minutes") && together >= m.amount()) {
                    reach(pair, m);
                }
            }
            if (total >= settings.graduateHours() * 3600L) {
                for (MentorSettings.Milestone m : settings.milestones()) {
                    if (m.type().equals("graduate")) {
                        reach(pair, m);
                    }
                }
                endPair(pair, "GRADUATED").thenRun(() -> sync(() -> {
                    messages.send(mentee, "info.graduated", Placeholders.of("player", pair.mentorName()));
                    Player mentor = plugin.getServer().getPlayer(pair.mentor());
                    if (mentor != null) {
                        messages.send(mentor, "info.graduated-mentor", Placeholders.of("player", pair.menteeName()));
                    }
                }));
            }
        }
        for (String id : new ArrayList<>(dirty)) {
            flush(id);
        }
    }

    private void flush(String pairId) {
        if (!dirty.remove(pairId)) {
            return;
        }
        Map<String, Integer> m = counters.get(pairId);
        if (m != null) {
            m.forEach((k, v) -> store.saveCounter(pairId, k, v));
        }
    }

    private void reach(Pair pair, MentorSettings.Milestone m) {
        long now = clock.getAsLong();
        long dayStart = now - now % 86_400_000L;
        store.reach(pair, m.id(), now, dayStart, settings.mentorDailyCap()).thenAccept(r -> {
            if (r == MentorStore.Reached.ALREADY) {
                return;
            }
            sync(() -> {
                Player mentee = plugin.getServer().getPlayer(pair.mentee());
                Placeholders ph = Placeholders.of("milestone", m.name(), "mentee", pair.menteeName(), "mentor", pair.mentorName());
                if (mentee != null) {
                    give(mentee, m.id(), "mentee", ph);
                    messages.send(mentee, "info.milestone-mentee", ph);
                }
                Player mentor = plugin.getServer().getPlayer(pair.mentor());
                if (mentor != null && r == MentorStore.Reached.NEW_PAID) {
                    payOwed(mentor);
                }
            });
        });
    }

    /** Pays the mentor every milestone of their mentees that is waiting for them. */
    public CompletableFuture<Void> payOwed(Player mentor) {
        if (!isActiveMentor(mentor.getUniqueId())) {
            return done(null);
        }
        return store.claimOwed(mentor.getUniqueId()).thenAccept(list -> sync(() -> {
            for (MentorStore.Owed o : list) {
                if (!mentor.isOnline()) {
                    return;
                }
                MentorSettings.Milestone m = settings.milestones().stream().filter(x -> x.id().equals(o.milestone())).findFirst().orElse(null);
                Placeholders ph = Placeholders.of("milestone", m == null ? o.milestone() : m.name(), "mentee", o.menteeName());
                give(mentor, o.milestone(), "mentor", ph);
                messages.send(mentor, "info.milestone-mentor", ph);
            }
        }));
    }

    private void give(Player p, String milestone, String side, Placeholders ph) {
        RewardBundle bundle = RewardBundle.parse(config.getSection("milestones." + milestone + "." + side), plugin.getLogger());
        if (!bundle.isEmpty()) {
            bundle.give(nexus, p, RewardBundle.Overflow.DROP, ph);
        }
    }

    private static boolean sameAddress(Player a, Player b) {
        var x = a.getAddress();
        var y = b.getAddress();
        return x != null && y != null && x.getAddress().equals(y.getAddress());
    }

    private static <T> CompletableFuture<T> done(T v) {
        return CompletableFuture.completedFuture(v);
    }

    private void sync(Runnable r) {
        plugin.getServer().getScheduler().runTask(plugin, r);
    }

    public static String name(Result r) {
        return r.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    public Map<String, Integer> countersOf(String pairId) {
        return new HashMap<>(counters.getOrDefault(pairId, Map.of()));
    }
}
