package dev.nexus.friends;

import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.social.BlockList;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/** Friends, requests and the block list of the network. Caches the lists of online players. */
public final class FriendService implements BlockList {

    public enum Result { OK, SELF, ALREADY_FRIENDS, ALREADY_REQUESTED, YOU_BLOCKED, BLOCKED, LIMIT_YOU, LIMIT_THEM, TOO_MANY_PENDING, NOT_FOUND, REQUESTS_OFF, ACCEPTED }

    private final Plugin plugin;
    private final FriendsStore store;
    private final MessageBundle messages;
    private final LongSupplier clock;
    private volatile FriendsSettings settings;
    private final Map<UUID, Set<UUID>> friends = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> blocks = new ConcurrentHashMap<>();
    private final Set<UUID> requestsOff = ConcurrentHashMap.newKeySet();

    public FriendService(Plugin plugin, FriendsStore store, MessageBundle messages, FriendsSettings settings, LongSupplier clock) {
        this.plugin = plugin;
        this.store = store;
        this.messages = messages;
        this.settings = settings;
        this.clock = clock;
    }

    public FriendsStore store() {
        return store;
    }

    public FriendsSettings settings() {
        return settings;
    }

    public void update(FriendsSettings s) {
        this.settings = s;
    }

    // ---- cache ----

    public CompletableFuture<Void> load(UUID id) {
        CompletableFuture<Void> a = store.friends(id).thenAccept(list -> {
            Set<UUID> s = ConcurrentHashMap.newKeySet();
            list.forEach(e -> s.add(e.id()));
            friends.put(id, s);
        });
        CompletableFuture<Void> b = store.blocks(id).thenAccept(list -> {
            Set<UUID> s = ConcurrentHashMap.newKeySet();
            list.forEach(e -> s.add(e.id()));
            blocks.put(id, s);
        });
        return CompletableFuture.allOf(a, b);
    }

    public void unload(UUID id) {
        friends.remove(id);
        blocks.remove(id);
        requestsOff.remove(id);
    }

    public boolean areFriends(UUID a, UUID b) {
        Set<UUID> s = friends.get(a);
        return s != null && s.contains(b);
    }

    public Set<UUID> friendsOf(UUID id) {
        return Set.copyOf(friends.getOrDefault(id, Set.of()));
    }

    public void setRequestsOff(UUID id, boolean off) {
        if (off) {
            requestsOff.add(id);
        } else {
            requestsOff.remove(id);
        }
    }

    public boolean requestsOff(UUID id) {
        return requestsOff.contains(id);
    }

    // ---- BlockList ----

    @Override
    public boolean blocked(UUID owner, UUID other) {
        Set<UUID> s = blocks.get(owner);
        return s != null && s.contains(other);
    }

    @Override
    public CompletableFuture<Boolean> blockedAsync(UUID owner, UUID other) {
        Set<UUID> s = blocks.get(owner);
        if (s != null) {
            return CompletableFuture.completedFuture(s.contains(other));
        }
        return store.isBlocked(owner, other);
    }

    @Override
    public CompletableFuture<Void> block(UUID owner, UUID other, String otherName) {
        if (owner.equals(other)) {
            return CompletableFuture.completedFuture(null);
        }
        Set<UUID> s = blocks.get(owner);
        if (s != null) {
            s.add(other);
        }
        Set<UUID> f = friends.get(owner);
        if (f != null) {
            f.remove(other);
        }
        Set<UUID> theirs = friends.get(other);
        if (theirs != null) {
            theirs.remove(owner);
        }
        return store.addBlock(owner, other, otherName, clock.getAsLong());
    }

    @Override
    public CompletableFuture<Void> unblock(UUID owner, UUID other) {
        Set<UUID> s = blocks.get(owner);
        if (s != null) {
            s.remove(other);
        }
        return store.removeBlock(owner, other).thenAccept(n -> { });
    }

    // ---- requests ----

    /** Sends a request, or accepts at once when the other player already asked you. Completes with the outcome. */
    public CompletableFuture<Result> request(Player from, UUID target, String targetName) {
        UUID me = from.getUniqueId();
        if (me.equals(target)) {
            return CompletableFuture.completedFuture(Result.SELF);
        }
        if (areFriends(me, target)) {
            return CompletableFuture.completedFuture(Result.ALREADY_FRIENDS);
        }
        if (blocked(me, target)) {
            return CompletableFuture.completedFuture(Result.YOU_BLOCKED);
        }
        FriendsSettings s = settings;
        return store.isBlocked(target, me).thenCompose(theyBlock -> {
            if (theyBlock) {
                return CompletableFuture.completedFuture(Result.BLOCKED);
            }
            return store.hasRequest(target, me).thenCompose(theyAsked -> {
                if (theyAsked) {
                    return accept(from, target, targetName);
                }
                return store.hasRequest(me, target).thenCompose(already -> {
                    if (already) {
                        return CompletableFuture.completedFuture(Result.ALREADY_REQUESTED);
                    }
                    return store.friends(me).thenCompose(mine -> {
                        if (mine.size() >= s.maxFriends()) {
                            return CompletableFuture.completedFuture(Result.LIMIT_YOU);
                        }
                        Player online = plugin.getServer().getPlayer(target);
                        if (online != null && requestsOff(target)) {
                            return CompletableFuture.completedFuture(Result.REQUESTS_OFF);
                        }
                        long notBefore = clock.getAsLong() - s.requestExpireDays() * 86_400_000L;
                        return store.requestsTo(target, notBefore).thenCompose(pending -> {
                            if (pending.size() >= s.maxPendingIncoming()) {
                                return CompletableFuture.completedFuture(Result.TOO_MANY_PENDING);
                            }
                            return store.addRequest(me, from.getName(), target, clock.getAsLong()).thenApply(n -> {
                                runMain(() -> {
                                    Player t = plugin.getServer().getPlayer(target);
                                    if (t != null) {
                                        messages.send(t, "info.request-received", Placeholders.of("player", from.getName()));
                                    }
                                });
                                return Result.OK;
                            });
                        });
                    });
                });
            });
        });
    }

    /** {@code who} accepts the request {@code senderId} sent. */
    public CompletableFuture<Result> accept(Player who, UUID senderId, String senderName) {
        UUID me = who.getUniqueId();
        FriendsSettings s = settings;
        return store.hasRequest(senderId, me).thenCompose(has -> {
            if (!has) {
                return CompletableFuture.completedFuture(Result.NOT_FOUND);
            }
            return store.friends(me).thenCompose(mine -> {
                if (mine.size() >= s.maxFriends()) {
                    return CompletableFuture.completedFuture(Result.LIMIT_YOU);
                }
                return store.friends(senderId).thenCompose(theirs -> {
                    if (theirs.size() >= s.maxFriends()) {
                        return CompletableFuture.completedFuture(Result.LIMIT_THEM);
                    }
                    return store.addFriendship(me, who.getName(), senderId, senderName, clock.getAsLong()).thenApply(v -> {
                        runMain(() -> {
                            friends.computeIfAbsent(me, k -> ConcurrentHashMap.newKeySet()).add(senderId);
                            if (plugin.getServer().getPlayer(senderId) != null) {
                                friends.computeIfAbsent(senderId, k -> ConcurrentHashMap.newKeySet()).add(me);
                                messages.send(plugin.getServer().getPlayer(senderId), "info.now-friends", Placeholders.of("player", who.getName()));
                            }
                        });
                        return Result.ACCEPTED;
                    });
                });
            });
        });
    }

    public CompletableFuture<Boolean> deny(UUID who, UUID senderId) {
        return store.deleteRequest(senderId, who).thenApply(n -> n > 0);
    }

    public CompletableFuture<Void> remove(UUID me, UUID other) {
        Set<UUID> mine = friends.get(me);
        if (mine != null) {
            mine.remove(other);
        }
        Set<UUID> theirs = friends.get(other);
        if (theirs != null) {
            theirs.remove(me);
        }
        return store.removeFriendship(me, other).thenAccept(n -> { });
    }

    private void runMain(Runnable r) {
        if (!plugin.isEnabled() || plugin.getServer().isPrimaryThread()) {
            r.run();
        } else {
            plugin.getServer().getScheduler().runTask(plugin, r);
        }
    }
}
