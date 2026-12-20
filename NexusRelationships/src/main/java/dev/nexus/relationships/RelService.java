package dev.nexus.relationships;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.reward.RewardBundle;
import dev.nexus.core.teleport.TeleportRequest;
import dev.nexus.core.teleport.TeleportResult;
import dev.nexus.friends.FriendService;
import dev.nexus.homes.Home;
import dev.nexus.homes.HomeService;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Partners. Consent is the whole design: only friends can propose, the other side has to accept, and either side can end it alone at any
 * time. Perks are small, need the couple to really be together, are capped per day, wait for a minimum age of the relationship and are
 * skipped when both accounts connect from one address.
 */
public final class RelService {

    public enum Result { OK, ACCEPTED, SELF, NOT_FRIENDS, BLOCKED, YOU_PAIRED, THEY_PAIRED, DIVORCE_COOLDOWN, THEY_DIVORCE_COOLDOWN, RECENT_DECLINE, TOO_MANY_SENT,
        TOO_MANY_TO_THEM, ALREADY_PROPOSED, NOT_ONLINE, NOT_FOUND, NO_HOMES, NO_HOME, NO_PARTNER, PARTNER_OFFLINE, PARTNER_FORBIDS, COOLDOWN, DISABLED, TOO_FAR, FAILED }

    public static final String DIVORCE_KEY = "relationships:divorce";
    public static final String TP_KEY = "relationships:tp";
    public static final String KISS_KEY = "relationships:kiss";

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final RelStore store;
    private final ConfigFile config;
    private final MessageBundle messages;
    private final LongSupplier clock;
    private volatile RelSettings settings;
    private final Map<UUID, Link> links = new ConcurrentHashMap<>();
    private final Map<String, Integer> together = new ConcurrentHashMap<>();

    public RelService(Plugin plugin, NexusAPI nexus, RelStore store, ConfigFile config, MessageBundle messages, RelSettings settings, LongSupplier clock) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.config = config;
        this.messages = messages;
        this.settings = settings;
        this.clock = clock;
    }

    public RelStore store() {
        return store;
    }

    public RelSettings settings() {
        return settings;
    }

    public void update(RelSettings s) {
        this.settings = s;
    }

    private FriendService friends() {
        var reg = plugin.getServer().getServicesManager().getRegistration(FriendService.class);
        return reg == null ? null : reg.getProvider();
    }

    private HomeService homes() {
        return HomesBridge.find(plugin);
    }

    // ---- cache ----

    public CompletableFuture<Void> load(UUID id) {
        return store.linkOf(id).thenAccept(o -> {
            if (o.isPresent()) {
                links.put(id, o.get());
            } else {
                links.remove(id);
            }
        });
    }

    public void unload(UUID id) {
        Link l = links.remove(id);
        if (l != null) {
            together.remove(l.id());
        }
    }

    /** The partner of an online player (from the cache); use {@link #partnerOfAsync} for anybody else. */
    public Optional<UUID> partnerOf(UUID id) {
        Link l = links.get(id);
        return l == null ? Optional.empty() : Optional.of(l.other(id));
    }

    public Optional<Link> linkOf(UUID id) {
        return Optional.ofNullable(links.get(id));
    }

    public CompletableFuture<Optional<UUID>> partnerOfAsync(UUID id) {
        return store.linkOf(id).thenApply(o -> o.map(l -> l.other(id)));
    }

    // ---- proposals ----

    public CompletableFuture<Result> propose(Player from, UUID target, String targetName) {
        UUID me = from.getUniqueId();
        if (target.equals(me)) {
            return done(Result.SELF);
        }
        FriendService friends = friends();
        if (friends == null || !friends.areFriends(me, target)) {
            return done(Result.NOT_FRIENDS);
        }
        if (friends.blocked(me, target) || friends.blocked(target, me)) {
            return done(Result.BLOCKED);
        }
        Player online = plugin.getServer().getPlayer(target);
        if (online == null) {
            return done(Result.NOT_ONLINE);
        }
        if (links.containsKey(me)) {
            return done(Result.YOU_PAIRED);
        }
        if (links.containsKey(target)) {
            return done(Result.THEY_PAIRED);
        }
        if (nexus.cooldowns().remaining(me, DIVORCE_KEY) > 0) {
            return done(Result.DIVORCE_COOLDOWN);
        }
        if (nexus.cooldowns().remaining(target, DIVORCE_KEY) > 0) {
            return done(Result.THEY_DIVORCE_COOLDOWN);
        }
        if (nexus.cooldowns().remaining(me, declineKey(target)) > 0) {
            return done(Result.RECENT_DECLINE);
        }
        long notBefore = clock.getAsLong() - settings.proposalHours() * 3_600_000L;
        return store.proposal(me, target, notBefore).thenCompose(existing -> {
            if (existing.isPresent()) {
                return done(Result.ALREADY_PROPOSED);
            }
            return store.countFrom(me, notBefore).thenCompose(sent -> {
                if (sent >= settings.maxPendingFrom()) {
                    return done(Result.TOO_MANY_SENT);
                }
                return store.countTo(target, notBefore).thenCompose(received -> {
                    if (received >= settings.maxPendingTo()) {
                        return done(Result.TOO_MANY_TO_THEM);
                    }
                    return store.addProposal(new RelStore.Proposal(me, from.getName(), target, targetName, clock.getAsLong())).thenApply(n -> {
                        sync(() -> {
                            Player t = plugin.getServer().getPlayer(target);
                            if (t != null) {
                                messages.send(t, "info.proposal-received", Placeholders.of("player", from.getName()));
                            }
                        });
                        return Result.OK;
                    });
                });
            });
        });
    }

    private static String declineKey(UUID target) {
        return "relationships:decline:" + target;
    }

    public CompletableFuture<Result> accept(Player who, UUID fromId, String fromName) {
        UUID me = who.getUniqueId();
        long notBefore = clock.getAsLong() - settings.proposalHours() * 3_600_000L;
        return store.proposal(fromId, me, notBefore).thenCompose(o -> {
            if (o.isEmpty()) {
                return done(Result.NOT_FOUND);
            }
            if (nexus.cooldowns().remaining(me, DIVORCE_KEY) > 0) {
                return done(Result.DIVORCE_COOLDOWN);
            }
            if (nexus.cooldowns().remaining(fromId, DIVORCE_KEY) > 0) {
                return done(Result.THEY_DIVORCE_COOLDOWN);
            }
            return store.create(fromId, o.get().fromName(), me, who.getName(), clock.getAsLong()).thenApply(link -> {
                if (link == null) {
                    return Result.YOU_PAIRED;
                }
                links.put(me, link);
                links.put(fromId, link);
                sync(() -> {
                    Player other = plugin.getServer().getPlayer(fromId);
                    if (other != null) {
                        messages.send(other, "info.partnered", Placeholders.of("player", who.getName()));
                        nexus.sounds().play(other, "success");
                    }
                    messages.broadcast("info.announce", Placeholders.of("a", o.get().fromName(), "b", who.getName()));
                });
                return Result.ACCEPTED;
            });
        });
    }

    public CompletableFuture<Boolean> deny(Player who, UUID fromId) {
        return store.deleteProposal(fromId, who.getUniqueId()).thenApply(n -> {
            if (n > 0 && settings.redeclineHours() > 0) {
                nexus.cooldowns().setPersistent(fromId, declineKey(who.getUniqueId()), settings.redeclineHours() * 3_600_000L);
            }
            return n > 0;
        });
    }

    // ---- ending ----

    /** Ends the relationship. Either partner may do it alone, at any time. */
    public CompletableFuture<Result> divorce(Player p) {
        UUID me = p.getUniqueId();
        return store.remove(me).thenApply(o -> {
            if (o.isEmpty()) {
                return Result.NO_PARTNER;
            }
            Link l = o.get();
            UUID other = l.other(me);
            links.remove(me);
            links.remove(other);
            together.remove(l.id());
            long cooldown = settings.divorceCooldownDays() * 86_400_000L;
            if (cooldown > 0) {
                nexus.cooldowns().setPersistent(me, DIVORCE_KEY, cooldown);
                nexus.cooldowns().setPersistent(other, DIVORCE_KEY, cooldown);
            }
            sync(() -> {
                unshare(l);
                Player o2 = plugin.getServer().getPlayer(other);
                if (o2 != null) {
                    messages.send(o2, "info.ended", Placeholders.of("player", p.getName()));
                }
            });
            return Result.OK;
        });
    }

    private void unshare(Link l) {
        HomeService homes = homes();
        if (homes != null && l.homeOwner() != null && l.homeName() != null) {
            UUID guest = l.other(l.homeOwner());
            homes.share(l.homeOwner(), l.homeName(), guest, false);
        }
    }

    // ---- shared home ----

    public CompletableFuture<Result> setHome(Player p, String homeName) {
        Link l = links.get(p.getUniqueId());
        if (l == null) {
            return done(Result.NO_PARTNER);
        }
        HomeService homes = homes();
        if (homes == null) {
            return done(Result.NO_HOMES);
        }
        Optional<Home> home = homes.home(p.getUniqueId(), homeName);
        if (home.isEmpty()) {
            return done(Result.NO_HOME);
        }
        unshare(l);
        UUID partner = l.other(p.getUniqueId());
        return homes.share(p.getUniqueId(), home.get().name(), partner, true).thenCompose(ok -> store.setHome(l.id(), p.getUniqueId(), home.get().name())).thenApply(n -> {
            Link updated = l.withHome(p.getUniqueId(), home.get().name());
            links.put(l.a(), updated);
            links.put(l.b(), updated);
            return n > 0 ? Result.OK : Result.FAILED;
        });
    }

    public CompletableFuture<Result> goHome(Player p) {
        Link l = links.get(p.getUniqueId());
        if (l == null) {
            return done(Result.NO_PARTNER);
        }
        HomeService homes = homes();
        if (homes == null) {
            return done(Result.NO_HOMES);
        }
        if (l.homeOwner() == null) {
            return done(Result.NO_HOME);
        }
        Optional<Home> home = l.homeOwner().equals(p.getUniqueId()) ? homes.home(p.getUniqueId(), l.homeName())
                : homes.sharedHome(p.getUniqueId(), l.otherName(p.getUniqueId()), l.homeName());
        if (home.isEmpty()) {
            return done(Result.NO_HOME);
        }
        return homes.teleport(p, home.get()).thenApply(r -> r == TeleportResult.SUCCESS ? Result.OK : Result.FAILED);
    }

    // ---- teleport and kiss ----

    public CompletableFuture<Result> teleportToPartner(Player p) {
        Link l = links.get(p.getUniqueId());
        if (l == null) {
            return done(Result.NO_PARTNER);
        }
        if (!settings.tpEnabled()) {
            return done(Result.DISABLED);
        }
        Player partner = plugin.getServer().getPlayer(l.other(p.getUniqueId()));
        if (partner == null) {
            return done(Result.PARTNER_OFFLINE);
        }
        if (nexus.cooldowns().remaining(p.getUniqueId(), TP_KEY) > 0 && !p.hasPermission("nexusrelationships.bypass.cooldown")) {
            return done(Result.COOLDOWN);
        }
        return store.tpAllowed(partner.getUniqueId()).thenCompose(allowed -> {
            if (!allowed) {
                return done(Result.PARTNER_FORBIDS);
            }
            CompletableFuture<Result> out = new CompletableFuture<>();
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                Player target = plugin.getServer().getPlayer(partner.getUniqueId());
                if (target == null || !p.isOnline()) {
                    out.complete(Result.PARTNER_OFFLINE);
                    return;
                }
                TeleportRequest d = nexus.teleports().defaults();
                TeleportRequest request = new TeleportRequest(p.hasPermission("nexusrelationships.bypass.delay") ? 0 : d.delaySeconds(), d.cancelOnMove(), d.cancelOnDamage(), d.checkSafe(),
                        d.bypassPermission(), "partner");
                nexus.teleports().teleport(p, target.getLocation(), request).thenAccept(r -> {
                    if (r == TeleportResult.SUCCESS && settings.tpCooldownSeconds() > 0) {
                        nexus.cooldowns().set(p.getUniqueId(), TP_KEY, settings.tpCooldownSeconds() * 1000L);
                    }
                    out.complete(r == TeleportResult.SUCCESS ? Result.OK : Result.FAILED);
                });
            });
            return out;
        });
    }

    public CompletableFuture<Boolean> toggleTeleport(Player p) {
        return store.tpAllowed(p.getUniqueId()).thenCompose(now -> store.setTpAllowed(p.getUniqueId(), !now).thenApply(n -> !now));
    }

    public Result kiss(Player p) {
        Link l = links.get(p.getUniqueId());
        if (l == null) {
            return Result.NO_PARTNER;
        }
        Player partner = plugin.getServer().getPlayer(l.other(p.getUniqueId()));
        if (partner == null) {
            return Result.PARTNER_OFFLINE;
        }
        if (!partner.getWorld().equals(p.getWorld()) || partner.getLocation().distance(p.getLocation()) > 5) {
            return Result.TOO_FAR;
        }
        if (nexus.cooldowns().remaining(p.getUniqueId(), KISS_KEY) > 0) {
            return Result.COOLDOWN;
        }
        nexus.cooldowns().set(p.getUniqueId(), KISS_KEY, settings.kissCooldownSeconds() * 1000L);
        for (Player who : new Player[]{p, partner}) {
            who.getWorld().spawnParticle(Particle.HEART, who.getLocation().add(0, 2, 0), 6, 0.4, 0.2, 0.4);
        }
        messages.send(partner, "info.kissed", Placeholders.of("player", p.getName()));
        return Result.OK;
    }

    // ---- perks ----

    /** Called once a minute: couples that stay together long enough get the reward, at most {@code daily-cap} times a day. */
    public void perkTick() {
        if (!settings.perksEnabled()) {
            return;
        }
        long now = clock.getAsLong();
        for (Link l : new java.util.HashSet<>(links.values())) {
            Player a = plugin.getServer().getPlayer(l.a());
            Player b = plugin.getServer().getPlayer(l.b());
            if (a == null || b == null || !a.getWorld().equals(b.getWorld()) || a.getLocation().distance(b.getLocation()) > settings.perkRadius()) {
                continue;
            }
            if (now - l.since() < settings.perkMinAgeHours() * 3_600_000L) {
                continue;
            }
            if (settings.blockSameAddress() && sameAddress(a, b)) {
                continue;
            }
            int minutes = together.merge(l.id(), 1, Integer::sum);
            if (minutes < settings.perkMinutes()) {
                continue;
            }
            together.put(l.id(), 0);
            long day = now / 86_400_000L;
            store.payPerk(l.id(), day, settings.perkDailyCap()).thenAccept(paid -> {
                if (paid) {
                    sync(() -> payPerk(l));
                }
            });
        }
    }

    private void payPerk(Link l) {
        RewardBundle bundle = RewardBundle.parse(config.getSection("perks.reward"), plugin.getLogger());
        for (UUID id : new UUID[]{l.a(), l.b()}) {
            Player p = plugin.getServer().getPlayer(id);
            if (p != null) {
                if (!bundle.isEmpty()) {
                    bundle.give(nexus, p, RewardBundle.Overflow.DROP, Placeholders.of("partner", l.otherName(id)));
                }
                messages.send(p, "info.perk", Placeholders.of("player", l.otherName(id)));
            }
        }
    }

    private static boolean sameAddress(Player a, Player b) {
        var x = a.getAddress();
        var y = b.getAddress();
        return x != null && y != null && x.getAddress().equals(y.getAddress());
    }

    // ---- helpers ----

    private static <T> CompletableFuture<T> done(T value) {
        return CompletableFuture.completedFuture(value);
    }

    private void sync(Runnable r) {
        plugin.getServer().getScheduler().runTask(plugin, r);
    }
}
