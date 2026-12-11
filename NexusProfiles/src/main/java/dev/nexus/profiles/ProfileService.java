package dev.nexus.profiles;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.player.PlayerRecord;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Bio, privacy and showcase of players, and the {@link ProfileView} a viewer may see. */
public final class ProfileService {

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final ProfileStore store;
    private final SocialHooks hooks;
    private volatile ProfileSettings settings;

    public ProfileService(Plugin plugin, NexusAPI nexus, ProfileStore store, ProfileSettings settings) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.hooks = new SocialHooks(plugin);
        this.settings = settings;
    }

    public ProfileSettings settings() {
        return settings;
    }

    public void update(ProfileSettings s) {
        this.settings = s;
    }

    private CompletableFuture<ProfileStore.Row> row(UUID id) {
        return store.get(id).thenApply(o -> o.orElse(new ProfileStore.Row("", settings.defaultPrivacy(), List.of())));
    }

    public CompletableFuture<ProfileStore.Row> rowOf(UUID id) {
        return row(id);
    }

    // ---- writing ----

    public CompletableFuture<String> setBio(UUID id, String text) {
        String clean = Bio.clean(text, settings.bioMax());
        return row(id).thenCompose(r -> store.save(id, new ProfileStore.Row(clean, r.privacy(), r.showcase())).thenApply(x -> clean));
    }

    public CompletableFuture<Void> setPrivacy(UUID id, Privacy privacy) {
        return row(id).thenCompose(r -> store.save(id, new ProfileStore.Row(r.bio(), privacy, r.showcase())));
    }

    /** Adds a copy of the item (one piece) to the showcase. Completes with false when the showcase is full. */
    public CompletableFuture<Boolean> addShowcase(UUID id, ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return CompletableFuture.completedFuture(false);
        }
        String encoded = Base64.getEncoder().encodeToString(item.asOne().serializeAsBytes());
        return row(id).thenCompose(r -> {
            if (r.showcase().size() >= settings.showcaseSlots()) {
                return CompletableFuture.completedFuture(false);
            }
            List<String> list = new ArrayList<>(r.showcase());
            list.add(encoded);
            return store.save(id, new ProfileStore.Row(r.bio(), r.privacy(), list)).thenApply(x -> true);
        });
    }

    /** Removes the item in slot {@code index} (1-based). */
    public CompletableFuture<Boolean> removeShowcase(UUID id, int index) {
        return row(id).thenCompose(r -> {
            if (index < 1 || index > r.showcase().size()) {
                return CompletableFuture.completedFuture(false);
            }
            List<String> list = new ArrayList<>(r.showcase());
            list.remove(index - 1);
            return store.save(id, new ProfileStore.Row(r.bio(), r.privacy(), list)).thenApply(x -> true);
        });
    }

    public CompletableFuture<Void> clearShowcase(UUID id) {
        return row(id).thenCompose(r -> store.save(id, new ProfileStore.Row(r.bio(), r.privacy(), List.of())));
    }

    // ---- reading ----

    private List<ItemStack> decode(List<String> encoded) {
        List<ItemStack> out = new ArrayList<>();
        for (String s : encoded) {
            try {
                out.add(ItemStack.deserializeBytes(Base64.getDecoder().decode(s)));
            } catch (RuntimeException e) {
                plugin.getLogger().warning("A showcase item could not be read and is skipped.");
            }
        }
        return out;
    }

    /** The profile of {@code targetId} as {@code viewer} may see it. The future completes off the main thread. */
    public CompletableFuture<ProfileView> view(Player viewer, UUID targetId, String targetName) {
        boolean self = viewer.getUniqueId().equals(targetId);
        boolean staff = viewer.hasPermission("nexusprofiles.bypass");
        if (!self && !staff && hooks.blocked(targetId, viewer.getUniqueId())) {
            return CompletableFuture.completedFuture(ProfileView.denied(targetId, targetName, "blocked"));
        }
        return row(targetId).thenCompose(r -> {
            CompletableFuture<Boolean> friendCheck = self || staff || r.privacy() != Privacy.FRIENDS
                    ? CompletableFuture.completedFuture(false) : hooks.friends(viewer.getUniqueId(), targetId);
            return friendCheck.thenCompose(isFriend -> {
                if (!self && !staff) {
                    if (r.privacy() == Privacy.PRIVATE) {
                        return CompletableFuture.completedFuture(ProfileView.denied(targetId, targetName, "private"));
                    }
                    if (r.privacy() == Privacy.FRIENDS && !isFriend) {
                        return CompletableFuture.completedFuture(ProfileView.denied(targetId, targetName, "friends-only"));
                    }
                }
                CompletableFuture<java.util.Optional<PlayerRecord>> record = nexus.players().lookup(targetId);
                CompletableFuture<SocialHooks.Achievements> ach = hooks.achievements(targetId);
                CompletableFuture<Integer> friends = hooks.friendCount(targetId);
                CompletableFuture<Boolean> already = self || !hooks.friendsInstalled() ? CompletableFuture.completedFuture(true)
                        : r.privacy() == Privacy.FRIENDS ? CompletableFuture.completedFuture(isFriend) : hooks.friends(viewer.getUniqueId(), targetId);
                return CompletableFuture.allOf(record, ach, friends, already).thenApply(x -> {
                    PlayerRecord rec = record.join().orElse(null);
                    var a = ach.join();
                    Player online = plugin.getServer().getPlayer(targetId);
                    return new ProfileView(targetId, rec != null ? rec.name() : targetName, true, "", r.bio(), r.privacy(), a.title(), a.badge(),
                            a.done(), a.total(), friends.join(), rec == null ? 0 : rec.playtimeSeconds(), rec == null ? 0 : rec.firstJoin(),
                            rec == null ? 0 : rec.lastSeen(), online != null, rec != null && rec.bedrock(), decode(r.showcase()), !already.join());
                });
            });
        });
    }
}
