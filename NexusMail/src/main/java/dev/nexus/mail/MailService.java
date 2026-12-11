package dev.nexus.mail;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.economy.EconomyResult;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.InventoryUtil;
import dev.nexus.mail.event.MailReceivedEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * All mail logic. The database is the truth; online players have their inbox cached (loaded when they join and again
 * whenever they open the mailbox) so menus and placeholders never wait for the database. Runs on the main thread.
 *
 * <p>Attachments are taken from the sender's inventory only when the mail is sent, slot by slot and all or nothing,
 * and handed to the recipient with a database flag set first, so every attachment is collected exactly once.</p>
 */
public final class MailService implements Listener {

    private static final String COOLDOWN = "mail-send";

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final MailRepository repo;
    private volatile MessageBundle messages;
    private volatile MailSettings settings;

    private final Map<UUID, List<Mail>> inboxes = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> claiming = new ConcurrentHashMap<>();
    private final Map<UUID, MailDraft> drafts = new ConcurrentHashMap<>();

    /** The player's mail draft (created on first use); kept until it is sent, cleared or the player leaves. */
    public MailDraft draft(UUID player) {
        return drafts.computeIfAbsent(player, k -> new MailDraft());
    }

    public void dropDraft(UUID player) {
        drafts.remove(player);
    }

    public MailService(Plugin plugin, NexusAPI nexus, MailRepository repo, MailSettings settings, MessageBundle messages) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.repo = repo;
        this.settings = settings;
        this.messages = messages;
    }

    public void update(MailSettings settings, MessageBundle messages) {
        this.settings = settings;
        this.messages = messages;
    }

    public MailSettings settings() {
        return settings;
    }

    public MailRepository repository() {
        return repo;
    }

    // ------------------------------------------------------------------ inbox

    /** The cached inbox of an online player, newest first (empty until loaded). */
    public List<Mail> inbox(UUID player) {
        return List.copyOf(inboxes.getOrDefault(player, List.of()));
    }

    public boolean isLoaded(UUID player) {
        return inboxes.containsKey(player);
    }

    public Optional<Mail> find(UUID player, long id) {
        return inboxes.getOrDefault(player, List.of()).stream().filter(m -> m.id() == id).findFirst();
    }

    public int unread(UUID player) {
        return (int) inboxes.getOrDefault(player, List.of()).stream().filter(Mail::unread).count();
    }

    public int unclaimed(UUID player) {
        return (int) inboxes.getOrDefault(player, List.of()).stream().filter(Mail::hasUnclaimed).count();
    }

    /** Largest inbox this player may have: permission {@code nexusmail.limit.<n>} or the default. */
    public int inboxLimit(UUID player) {
        Player online = plugin.getServer().getPlayer(player);
        if (online == null) {
            return settings.defaultInboxLimit();
        }
        int limit = nexus.permissions().getLimit(online, "nexusmail.limit.", "nexusmail-limit", settings.defaultInboxLimit());
        return limit == Integer.MAX_VALUE ? 100_000 : Math.max(1, limit);
    }

    /** Reloads an online player's inbox from the database; {@code after} runs on the main thread when it is done. */
    public CompletableFuture<Void> refresh(UUID player) {
        return onMain(repo.inbox(player)).handle((list, error) -> {
            if (error != null) {
                plugin.getLogger().log(Level.WARNING, "Could not load the mailbox of " + player, error);
                return null;
            }
            if (plugin.getServer().getPlayer(player) != null) {
                inboxes.put(player, new ArrayList<>(list));
            }
            return null;
        });
    }

    // ------------------------------------------------------------------ sending

    /**
     * Sends a mail from a player. {@code items} maps inventory storage slots to the stacks being sent (the amount of
     * each stack is what is taken). Everything is checked first; nothing is taken unless the mail can be stored, and
     * everything is given back when storing fails.
     */
    public CompletableFuture<MailResult> send(Player sender, UUID recipient, String recipientName, String message, double money,
                                              Map<Integer, ItemStack> items) {
        if (!settings.allowSelf() && sender.getUniqueId().equals(recipient)) {
            return done(MailResult.SELF);
        }
        String text = message == null ? "" : message.strip();
        if (text.length() > settings.maxMessageLength()) {
            return done(MailResult.TOO_LONG);
        }
        if (text.isEmpty() && money <= 0 && items.isEmpty()) {
            return done(MailResult.EMPTY);
        }
        if (!items.isEmpty()) {
            if (!settings.allowItems() || !nexus.permissions().has(sender, "nexusmail.attach.items")) {
                return done(MailResult.NO_PERMISSION);
            }
            if (items.size() > settings.maxItems()) {
                return done(MailResult.TOO_MANY_ITEMS);
            }
            for (ItemStack stack : items.values()) {
                if (stack == null || stack.getType().isAir() || stack.getAmount() <= 0 || settings.blockedMaterials().contains(stack.getType())) {
                    return done(MailResult.BLOCKED_ITEM);
                }
            }
        }
        if (money > 0) {
            if (!settings.allowMoney() || !nexus.permissions().has(sender, "nexusmail.attach.money")) {
                return done(MailResult.NO_PERMISSION);
            }
            if (Double.isNaN(money) || Double.isInfinite(money) || (settings.maxMoney() > 0 && money > settings.maxMoney())) {
                return done(MailResult.BAD_MONEY);
            }
        }
        double postage = nexus.permissions().has(sender, "nexusmail.bypass.postage") ? 0
                : settings.postage() + settings.postagePerItem() * items.size();
        money = Math.floor(money * 100) / 100.0;
        double total = money + postage;
        if (total > 0 && !nexus.economy().isAvailable()) {
            return done(MailResult.NO_ECONOMY);
        }
        long remaining = nexus.cooldowns().remaining(sender.getUniqueId(), COOLDOWN);
        if (remaining > 0 && !nexus.permissions().has(sender, "nexusmail.bypass.cooldown")) {
            nexus.coreMessages().send(sender, "general.on-cooldown", Placeholders.of("time", nexus.time().formatMillis(remaining)));
            return done(MailResult.ON_COOLDOWN);
        }
        List<ItemStack> stacks = new ArrayList<>();
        items.values().forEach(s -> stacks.add(s.clone()));
        if (MailRepository.encode(stacks).length() > settings.maxItemBytes()) {
            return done(MailResult.ITEMS_TOO_BIG);
        }
        if (!InventoryUtil.holdsSlots(sender.getInventory(), items)) {
            return done(MailResult.ITEMS_CHANGED);
        }
        if (total > 0 && !nexus.economy().has(sender, total)) {
            return done(MailResult.CANNOT_AFFORD);
        }
        // Everything checks out: take the payment and the items.
        if (total > 0 && !nexus.economy().withdraw(sender, total).success()) {
            return done(MailResult.CANNOT_AFFORD);
        }
        if (!InventoryUtil.takeSlots(sender.getInventory(), items)) {
            refund(sender, total);
            return done(MailResult.ITEMS_CHANGED);
        }
        long now = System.currentTimeMillis();
        long expires = settings.expireDays() > 0 ? now + settings.expireDays() * 86_400_000L : 0;
        Mail mail = new Mail(0, recipient, sender.getUniqueId(), sender.getName(), text, money, stacks, now, expires, 0, false, false);
        final double paidTotal = total;
        final double attached = money;
        dev.nexus.core.social.BlockList network = plugin.getServer().getServicesManager().load(dev.nexus.core.social.BlockList.class);
        CompletableFuture<MailRepository.Inserted> inserting = network == null
                ? repo.insert(mail, true, inboxLimit(recipient))
                : network.blockedAsync(recipient, sender.getUniqueId()).thenCompose(blocked -> blocked
                ? CompletableFuture.completedFuture(new MailRepository.Inserted(MailRepository.InsertResult.BLOCKED, null))
                : repo.insert(mail, true, inboxLimit(recipient)));
        return onMain(inserting).handle((inserted, error) -> {
            if (error != null || inserted == null || inserted.result() != MailRepository.InsertResult.OK) {
                refund(sender, paidTotal);
                giveBack(sender, stacks);
                if (error != null) {
                    plugin.getLogger().log(Level.WARNING, "Could not store a mail from " + sender.getName(), error);
                    return MailResult.FAILED;
                }
                return inserted.result() == MailRepository.InsertResult.BLOCKED ? MailResult.RECIPIENT_BLOCKS_YOU : MailResult.INBOX_FULL;
            }
            if (settings.sendCooldownSeconds() > 0) {
                nexus.cooldowns().set(sender.getUniqueId(), COOLDOWN, settings.sendCooldownSeconds() * 1000L);
            }
            delivered(inserted.mail());
            nexus.audit().record(sender, plugin, "mail.send", recipientName,
                    "money=" + attached + " items=" + stacks.size());
            messages.send(sender, "mail.sent", Placeholders.of("player", recipientName));
            return MailResult.OK;
        });
    }

    /** Sends a mail from the server (no limits, no blocks, nothing taken from anyone). For other plugins and staff. */
    public CompletableFuture<MailResult> sendSystem(UUID recipient, String message, double money, List<ItemStack> items, int expireDays) {
        long now = System.currentTimeMillis();
        long expires = expireDays > 0 ? now + expireDays * 86_400_000L : 0;
        Mail mail = new Mail(0, recipient, null, settings.systemName(), message == null ? "" : message, Math.max(0, money),
                items == null ? List.of() : items, now, expires, 0, false, false);
        return onMain(repo.insert(mail, false, 0)).handle((inserted, error) -> {
            if (error != null || inserted == null) {
                plugin.getLogger().log(Level.WARNING, "Could not store a system mail for " + recipient, error);
                return MailResult.FAILED;
            }
            delivered(inserted.mail());
            return MailResult.OK;
        });
    }

    /** Mail from the server to many players (staff announcements). Online players are told and their inbox reloaded. */
    public CompletableFuture<Integer> sendAll(Iterable<UUID> recipients, String message) {
        long now = System.currentTimeMillis();
        long expires = settings.sendAllExpireDays() > 0 ? now + settings.sendAllExpireDays() * 86_400_000L : 0;
        List<Mail> mails = new ArrayList<>();
        for (UUID id : recipients) {
            mails.add(new Mail(0, id, null, settings.systemName(), message, 0, List.of(), now, expires, 0, false, false));
        }
        return onMain(repo.insertMany(mails)).thenApply(count -> {
            for (Mail m : mails) {
                if (plugin.getServer().getPlayer(m.recipient()) != null) {
                    refresh(m.recipient()).thenRun(() -> notifyNew(m.recipient(), m.senderName()));
                }
            }
            return count;
        });
    }

    private void delivered(Mail mail) {
        List<Mail> cached = inboxes.get(mail.recipient());
        if (cached != null) {
            cached.add(0, mail);
        }
        plugin.getServer().getPluginManager().callEvent(new MailReceivedEvent(mail));
        notifyNew(mail.recipient(), mail.senderName());
    }

    private void notifyNew(UUID recipient, String from) {
        Player online = plugin.getServer().getPlayer(recipient);
        if (online != null) {
            messages.send(online, "mail.received", Placeholders.of("player", from));
            nexus.sounds().play(online, "notification");
        }
    }

    private void refund(Player player, double amount) {
        if (amount > 0 && nexus.economy().isAvailable()) {
            nexus.economy().deposit(player, amount);
        }
    }

    private void giveBack(Player player, List<ItemStack> stacks) {
        for (ItemStack stack : stacks) {
            int left = InventoryUtil.give(player.getInventory(), stack, stack.getAmount());
            if (left > 0) {
                player.getWorld().dropItemNaturally(player.getLocation(), stack.asQuantity(left));
            }
        }
    }

    // ------------------------------------------------------------------ reading, claiming, deleting

    public void markRead(Player player, Mail mail) {
        if (!mail.unread()) {
            return;
        }
        long now = System.currentTimeMillis();
        mail.markRead(now);
        repo.markRead(mail.id(), player.getUniqueId(), now).exceptionally(error -> {
            plugin.getLogger().log(Level.WARNING, "Could not mark mail " + mail.id() + " as read", error);
            return null;
        });
    }

    /** Collects the money and items of a mail. */
    public CompletableFuture<MailResult> claim(Player player, long id) {
        Optional<Mail> found = find(player.getUniqueId(), id);
        if (found.isEmpty()) {
            return done(isLoaded(player.getUniqueId()) ? MailResult.NOT_FOUND : MailResult.NOT_LOADED);
        }
        Mail mail = found.get();
        if (!mail.hasAttachments()) {
            return done(MailResult.NOTHING_TO_CLAIM);
        }
        if (mail.claimed()) {
            return done(MailResult.ALREADY_CLAIMED);
        }
        if (mail.money() > 0 && !nexus.economy().isAvailable()) {
            return done(MailResult.NO_ECONOMY);
        }
        if (!InventoryUtil.fitsAll(player.getInventory(), mail.items())) {
            return done(MailResult.NO_SPACE);
        }
        if (claiming.putIfAbsent(player.getUniqueId(), true) != null) {
            return done(MailResult.FAILED); // another claim of this player is still being stored
        }
        mail.markClaimed(); // blocks a second click in the same tick; undone below when the database says no
        return onMain(repo.claim(mail.id(), player.getUniqueId(), System.currentTimeMillis())).handle((rows, error) -> {
            claiming.remove(player.getUniqueId());
            if (error != null) {
                mail.unclaim();
                plugin.getLogger().log(Level.WARNING, "Could not claim mail " + id, error);
                return MailResult.FAILED;
            }
            if (rows == null || rows == 0) {
                return MailResult.ALREADY_CLAIMED; // taken elsewhere (another server) or deleted
            }
            mail.markRead(Math.max(mail.readAt(), 1));
            if (mail.money() > 0) {
                EconomyResult paid = nexus.economy().deposit(player, mail.money());
                if (!paid.success()) {
                    mail.unclaim();
                    repo.unclaim(mail.id(), player.getUniqueId());
                    return MailResult.FAILED;
                }
            }
            giveBack(player, mail.items());
            messages.send(player, "mail.claimed", Placeholders.create().add("player", mail.senderName())
                    .add("money", mail.money() > 0 ? nexus.economy().format(mail.money()) : "-").add("items", mail.items().size()));
            return MailResult.OK;
        });
    }

    /** Deletes a mail. Mail with attachments that were not collected can't be deleted unless the config allows it. */
    public CompletableFuture<MailResult> delete(Player player, long id) {
        Optional<Mail> found = find(player.getUniqueId(), id);
        if (found.isEmpty()) {
            return done(MailResult.NOT_FOUND);
        }
        Mail mail = found.get();
        if (mail.hasUnclaimed() && !settings.allowDeleteUnclaimed()) {
            return done(MailResult.HAS_UNCLAIMED);
        }
        inboxes.getOrDefault(player.getUniqueId(), new ArrayList<>()).removeIf(m -> m.id() == id);
        return onMain(repo.delete(id, player.getUniqueId())).handle((rows, error) -> {
            if (error != null) {
                refresh(player.getUniqueId());
                return MailResult.FAILED;
            }
            return MailResult.OK;
        });
    }

    /** Deletes every read mail with nothing left to collect. Completes with how many were removed. */
    public CompletableFuture<Integer> clearFinished(Player player) {
        return onMain(repo.deleteFinished(player.getUniqueId())).thenCompose(count -> refresh(player.getUniqueId()).thenApply(v -> count));
    }

    // ------------------------------------------------------------------ block list

    /** With NexusFriends the block applies to chat and trades too; the mail table keeps its own copy. */
    public CompletableFuture<Void> block(UUID owner, UUID blocked, String blockedName) {
        dev.nexus.core.social.BlockList network = plugin.getServer().getServicesManager().load(dev.nexus.core.social.BlockList.class);
        CompletableFuture<Void> shared = network == null ? CompletableFuture.completedFuture(null) : network.block(owner, blocked, blockedName);
        return onMain(shared.thenCompose(v -> repo.block(owner, blocked, blockedName))).thenApply(n -> null);
    }

    public CompletableFuture<Void> unblock(UUID owner, UUID blocked) {
        dev.nexus.core.social.BlockList network = plugin.getServer().getServicesManager().load(dev.nexus.core.social.BlockList.class);
        CompletableFuture<Void> shared = network == null ? CompletableFuture.completedFuture(null) : network.unblock(owner, blocked);
        return onMain(shared.thenCompose(v -> repo.unblock(owner, blocked))).thenApply(n -> null);
    }

    // ------------------------------------------------------------------ upkeep

    /** Removes expired mail now; returns how many were deleted and how many went back to their senders. */
    public CompletableFuture<MailRepository.Purged> purge() {
        return onMain(repo.purgeExpired(System.currentTimeMillis(), settings.returnToSender(),
                settings.expireDays(), settings.systemName())).whenComplete((purged, error) -> {
            if (error != null) {
                plugin.getLogger().log(Level.WARNING, "Mail expiry run failed", error);
            } else if (purged.returned() > 0 || purged.deleted() > 0) {
                for (Player p : plugin.getServer().getOnlinePlayers()) {
                    refresh(p.getUniqueId());
                }
            }
        });
    }

    // ------------------------------------------------------------------ events

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        refresh(player.getUniqueId()).thenRun(() -> {
            int delay = settings.joinNoticeDelayTicks();
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline() && unread(player.getUniqueId()) > 0) {
                    messages.send(player, "mail.join-notice", Placeholders.of("unread", unread(player.getUniqueId()),
                            "unclaimed", unclaimed(player.getUniqueId())));
                }
            }, delay);
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        inboxes.remove(event.getPlayer().getUniqueId());
        claiming.remove(event.getPlayer().getUniqueId());
        drafts.remove(event.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ helpers

    private static CompletableFuture<MailResult> done(MailResult r) {
        return CompletableFuture.completedFuture(r);
    }

    private <T> CompletableFuture<T> onMain(CompletableFuture<T> source) {
        CompletableFuture<T> out = new CompletableFuture<>();
        source.whenComplete((value, error) -> {
            Runnable finish = () -> {
                if (error != null) {
                    out.completeExceptionally(error);
                } else {
                    out.complete(value);
                }
            };
            if (plugin.getServer().isPrimaryThread() || !plugin.isEnabled()) {
                finish.run();
            } else {
                plugin.getServer().getScheduler().runTask(plugin, finish);
            }
        });
        return out;
    }

    /** Totals for statistics: how many mails online players hold (cached). */
    public int cachedMailCount() {
        return inboxes.values().stream().mapToInt(List::size).sum();
    }

    /** Group helper for the "recipient picker": names of online players. */
    public Map<UUID, String> onlineNames() {
        Map<UUID, String> out = new LinkedHashMap<>();
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            out.put(p.getUniqueId(), p.getName());
        }
        return out;
    }
}
