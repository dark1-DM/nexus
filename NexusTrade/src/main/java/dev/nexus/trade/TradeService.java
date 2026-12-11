package dev.nexus.trade;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.economy.EconomyResult;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.InventoryUtil;
import dev.nexus.trade.event.TradeCompleteEvent;
import dev.nexus.trade.event.TradeStartEvent;
import dev.nexus.trade.menu.TradeMenus;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Trade requests and live trade sessions. All state lives on the main thread; the only database work is writing the
 * trade log after a trade finished. Nothing is taken from anyone until the very last step, so cancelling a trade at any
 * moment (closing the menu, quitting, dying, a crash) can never lose an item or money.
 */
public final class TradeService implements Listener {

    private static final String NS = "trade";
    private static final String COOLDOWN = "nexustrade.request";

    /** A pending request to trade. */
    public record Request(UUID from, String fromName, UUID to, long expiresAt) {
    }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final TradeRepository repo;
    private TradeSettings settings;
    private MessageBundle messages;

    private final Map<UUID, TradeSession> sessions = new LinkedHashMap<>();
    private final Map<UUID, Map<UUID, Request>> incoming = new LinkedHashMap<>();
    private final Map<UUID, Request> outgoing = new LinkedHashMap<>();
    private final Set<UUID> requestsOff = new HashSet<>();
    private long nextSession = 1;
    private int completed;

    public TradeService(Plugin plugin, NexusAPI nexus, TradeRepository repo, TradeSettings settings, MessageBundle messages) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.repo = repo;
        this.settings = settings;
        this.messages = messages;
    }

    public void update(TradeSettings settings, MessageBundle messages) {
        this.settings = settings;
        this.messages = messages;
    }

    public TradeSettings settings() {
        return settings;
    }

    public TradeRepository repository() {
        return repo;
    }

    public int completedCount() {
        return completed;
    }

    public int activeSessions() {
        return (int) sessions.values().stream().distinct().count();
    }

    public TradeSession sessionOf(UUID player) {
        return sessions.get(player);
    }

    public boolean isTrading(UUID player) {
        return sessions.containsKey(player);
    }

    // ------------------------------------------------------------------ preferences

    public boolean requestsDisabled(UUID player) {
        return requestsOff.contains(player);
    }

    /** Turns "receive trade requests" on or off (kept in NexusCore player data). */
    public void setRequestsDisabled(UUID player, boolean disabled) {
        if (disabled) {
            requestsOff.add(player);
            Map<UUID, Request> pending = incoming.remove(player);
            if (pending != null) {
                pending.values().forEach(r -> outgoing.remove(r.from()));
            }
        } else {
            requestsOff.remove(player);
        }
        nexus.players().setData(player, NS, "requests-off", disabled ? "true" : "false");
    }

    void setRequestsDisabledQuietly(UUID player) {
        requestsOff.add(player);
    }

    // ------------------------------------------------------------------ requests

    public Map<UUID, Request> incomingFor(UUID player) {
        Map<UUID, Request> map = incoming.get(player);
        if (map == null) {
            return Map.of();
        }
        long now = System.currentTimeMillis();
        map.values().removeIf(r -> r.expiresAt() <= now);
        return map;
    }

    private TradeResult checkPair(Player from, Player to) {
        if (!settings.disabledWorlds().isEmpty()
                && (settings.disabledWorlds().contains(from.getWorld().getName().toLowerCase(Locale.ROOT))
                || settings.disabledWorlds().contains(to.getWorld().getName().toLowerCase(Locale.ROOT)))) {
            return TradeResult.WORLD_DISABLED;
        }
        if (settings.maxDistance() > 0 && !nexus.permissions().has(from, "nexustrade.bypass.distance") && tooFar(from, to)) {
            return TradeResult.TOO_FAR;
        }
        return TradeResult.OK;
    }

    private boolean tooFar(Player a, Player b) {
        Location la = a.getLocation();
        Location lb = b.getLocation();
        return la.getWorld() != lb.getWorld() || la.distanceSquared(lb) > settings.maxDistance() * settings.maxDistance();
    }

    /** Asks {@code to} to trade. When {@code to} already asked {@code from}, the trade starts at once. */
    public TradeResult request(Player from, Player to) {
        if (!nexus.permissions().has(from, "nexustrade.use")) {
            return TradeResult.NO_PERMISSION;
        }
        if (from.getUniqueId().equals(to.getUniqueId())) {
            return TradeResult.SELF;
        }
        if (!to.isOnline() || !nexus.permissions().has(to, "nexustrade.use")) {
            return TradeResult.OFFLINE;
        }
        if (requestsOff.contains(to.getUniqueId())) {
            return TradeResult.TARGET_OFF;
        }
        dev.nexus.core.social.BlockList network = plugin.getServer().getServicesManager().load(dev.nexus.core.social.BlockList.class);
        if (network != null && (network.blocked(to.getUniqueId(), from.getUniqueId()) || network.blocked(from.getUniqueId(), to.getUniqueId()))) {
            return TradeResult.TARGET_OFF;
        }
        if (sessions.containsKey(from.getUniqueId())) {
            return TradeResult.ALREADY_TRADING;
        }
        if (sessions.containsKey(to.getUniqueId())) {
            return TradeResult.TARGET_TRADING;
        }
        TradeResult pair = checkPair(from, to);
        if (pair != TradeResult.OK) {
            return pair;
        }
        Request back = incomingFor(from.getUniqueId()).get(to.getUniqueId());
        if (back != null) {
            return accept(from, to.getUniqueId());
        }
        Request existing = outgoing.get(from.getUniqueId());
        if (existing != null && existing.expiresAt() > System.currentTimeMillis()) {
            return TradeResult.ALREADY_REQUESTED;
        }
        long remaining = nexus.cooldowns().remaining(from.getUniqueId(), COOLDOWN);
        if (remaining > 0 && !nexus.permissions().has(from, "nexustrade.bypass.cooldown")) {
            return TradeResult.ON_COOLDOWN;
        }
        if (settings.requestCooldownSeconds() > 0) {
            nexus.cooldowns().set(from.getUniqueId(), COOLDOWN, settings.requestCooldownSeconds() * 1000L);
        }
        long expires = System.currentTimeMillis() + settings.requestExpireSeconds() * 1000L;
        Request request = new Request(from.getUniqueId(), from.getName(), to.getUniqueId(), expires);
        incoming.computeIfAbsent(to.getUniqueId(), k -> new LinkedHashMap<>()).put(from.getUniqueId(), request);
        outgoing.put(from.getUniqueId(), request);
        messages.send(from, "trade.request-sent", Placeholders.of("player", to.getName(), "seconds", settings.requestExpireSeconds()));
        messages.send(to, "trade.request-received", Placeholders.of("player", from.getName(), "seconds", settings.requestExpireSeconds()));
        nexus.sounds().play(to, "notification");
        TradeMenus.refreshAll(plugin);
        return TradeResult.OK;
    }

    /** Accepts the request of {@code fromOrNull} (the newest one when null). */
    public TradeResult accept(Player target, UUID fromOrNull) {
        Map<UUID, Request> pending = incomingFor(target.getUniqueId());
        Request request = fromOrNull != null ? pending.get(fromOrNull)
                : pending.values().stream().reduce((first, second) -> second).orElse(null);
        if (request == null) {
            return TradeResult.NO_REQUEST;
        }
        Player from = plugin.getServer().getPlayer(request.from());
        removeRequest(request);
        if (from == null || !from.isOnline()) {
            return TradeResult.OFFLINE;
        }
        if (sessions.containsKey(from.getUniqueId())) {
            return TradeResult.TARGET_TRADING;
        }
        if (sessions.containsKey(target.getUniqueId())) {
            return TradeResult.ALREADY_TRADING;
        }
        TradeResult pair = checkPair(from, target);
        if (pair != TradeResult.OK) {
            return pair;
        }
        return start(from, target);
    }

    public TradeResult deny(Player target, UUID fromOrNull) {
        Map<UUID, Request> pending = incomingFor(target.getUniqueId());
        Request request = fromOrNull != null ? pending.get(fromOrNull)
                : pending.values().stream().reduce((first, second) -> second).orElse(null);
        if (request == null) {
            return TradeResult.NO_REQUEST;
        }
        removeRequest(request);
        messages.send(target, "trade.request-denied-self", Placeholders.of("player", request.fromName()));
        Player from = plugin.getServer().getPlayer(request.from());
        if (from != null) {
            messages.send(from, "trade.request-denied", Placeholders.of("player", target.getName()));
        }
        TradeMenus.refreshAll(plugin);
        return TradeResult.OK;
    }

    /** Withdraws the request this player sent. */
    public TradeResult withdrawRequest(Player from) {
        Request request = outgoing.get(from.getUniqueId());
        if (request == null) {
            return TradeResult.NO_REQUEST;
        }
        removeRequest(request);
        messages.send(from, "trade.request-withdrawn");
        TradeMenus.refreshAll(plugin);
        return TradeResult.OK;
    }

    private void removeRequest(Request request) {
        Map<UUID, Request> map = incoming.get(request.to());
        if (map != null) {
            map.remove(request.from());
            if (map.isEmpty()) {
                incoming.remove(request.to());
            }
        }
        outgoing.remove(request.from(), request);
    }

    // ------------------------------------------------------------------ sessions

    private TradeResult start(Player a, Player b) {
        TradeStartEvent event = new TradeStartEvent(a, b);
        plugin.getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return TradeResult.CANCELLED_BY_PLUGIN;
        }
        TradeSession session = new TradeSession(nextSession++, new TradeSide(a.getUniqueId(), a.getName()), new TradeSide(b.getUniqueId(), b.getName()));
        sessions.put(a.getUniqueId(), session);
        sessions.put(b.getUniqueId(), session);
        messages.send(a, "trade.started", Placeholders.of("player", b.getName()));
        messages.send(b, "trade.started", Placeholders.of("player", a.getName()));
        nexus.sounds().play(a, "success");
        nexus.sounds().play(b, "success");
        TradeMenus.open(plugin, session, a);
        TradeMenus.open(plugin, session, b);
        return TradeResult.OK;
    }

    /** Cancels the running trade of a player (staff or the player). */
    public TradeResult cancel(Player player, String reasonKey) {
        TradeSession session = sessions.get(player.getUniqueId());
        if (session == null) {
            return TradeResult.NOT_TRADING;
        }
        cancel(session, reasonKey, player.getName());
        return TradeResult.OK;
    }

    /** Ends a session without handing anything over. Nothing was taken before, so there is nothing to give back. */
    public void cancel(TradeSession session, String reasonKey, String who) {
        if (session.state() == TradeSession.State.DONE || session.state() == TradeSession.State.CANCELLED) {
            return;
        }
        session.state(TradeSession.State.CANCELLED);
        sessions.remove(session.a().id(), session);
        sessions.remove(session.b().id(), session);
        for (TradeSide side : List.of(session.a(), session.b())) {
            Player online = plugin.getServer().getPlayer(side.id());
            if (online != null) {
                messages.send(online, reasonKey, Placeholders.of("player", who, "other", session.other(side.id()).name()));
                nexus.sounds().play(online, "error");
                TradeMenus.closeFor(online, session);
            }
        }
    }

    /** The menu of a player was closed. Closing it ends the trade, except while they type an amount. */
    public void menuClosed(Player player, TradeSession session) {
        TradeSide side = session.side(player.getUniqueId());
        if (session.isOpen() && side != null && !side.typing()) {
            cancel(session, "trade.cancelled-closed", player.getName());
        }
    }

    // ------------------------------------------------------------------ offers

    private boolean mayChange(TradeSession session) {
        return session != null && session.isOpen();
    }

    /** Puts (part of) the stack in the player's inventory slot on offer. {@code oneMore}: add one more of that stack instead of all of it. */
    public TradeResult offerItem(Player player, int slot, boolean oneMore) {
        TradeSession session = sessions.get(player.getUniqueId());
        if (!mayChange(session)) {
            return TradeResult.NOT_TRADING;
        }
        ItemStack stack = slot >= 0 && slot < 36 ? player.getInventory().getItem(slot) : null;
        if (stack == null || stack.getType().isAir()) {
            return TradeResult.NO_ITEM;
        }
        if (settings.blockedMaterials().contains(stack.getType())) {
            return TradeResult.BLOCKED_ITEM;
        }
        TradeSide side = session.side(player.getUniqueId());
        ItemStack attached = side.items().get(slot);
        if (attached == null && side.items().size() >= settings.maxItems()) {
            return TradeResult.TOO_MANY_ITEMS;
        }
        ItemStack next = stack.clone();
        if (oneMore) {
            next.setAmount(attached == null || !attached.isSimilar(stack) ? 1 : Math.min(stack.getAmount(), attached.getAmount() + 1));
        }
        if (attached != null && attached.isSimilar(next) && attached.getAmount() == next.getAmount()) {
            return TradeResult.OK; // nothing changes
        }
        side.items().put(slot, next);
        session.changed();
        TradeMenus.refresh(plugin, session);
        return TradeResult.OK;
    }

    /** Takes an offered item off the table again ({@code one}: just one of the stack). */
    public TradeResult withdrawItem(Player player, int slot, boolean one) {
        TradeSession session = sessions.get(player.getUniqueId());
        if (!mayChange(session)) {
            return TradeResult.NOT_TRADING;
        }
        TradeSide side = session.side(player.getUniqueId());
        ItemStack offered = side.items().get(slot);
        if (offered == null) {
            return TradeResult.NO_ITEM;
        }
        if (one && offered.getAmount() > 1) {
            offered.setAmount(offered.getAmount() - 1);
        } else {
            side.items().remove(slot);
        }
        session.changed();
        TradeMenus.refresh(plugin, session);
        return TradeResult.OK;
    }

    public TradeResult setMoney(Player player, double amount) {
        TradeSession session = sessions.get(player.getUniqueId());
        if (!mayChange(session)) {
            return TradeResult.NOT_TRADING;
        }
        if (amount > 0 && (!settings.allowMoney() || !nexus.permissions().has(player, "nexustrade.money"))) {
            return TradeResult.NO_PERMISSION;
        }
        if (Double.isNaN(amount) || Double.isInfinite(amount) || amount < 0 || (settings.maxMoney() > 0 && amount > settings.maxMoney())) {
            return TradeResult.BAD_MONEY;
        }
        amount = Math.floor(amount * 100) / 100.0;
        if (amount > 0) {
            if (!nexus.economy().isAvailable()) {
                return TradeResult.NO_ECONOMY;
            }
            if (!nexus.economy().has(player, amount)) {
                return TradeResult.CANNOT_AFFORD;
            }
        }
        TradeSide side = session.side(player.getUniqueId());
        if (side.money() == amount) {
            return TradeResult.OK;
        }
        side.money(amount);
        session.changed();
        TradeMenus.refresh(plugin, session);
        return TradeResult.OK;
    }

    /** Accept or take back the accept. When both accepted, the countdown starts. */
    public TradeResult toggleReady(Player player) {
        TradeSession session = sessions.get(player.getUniqueId());
        if (!mayChange(session)) {
            return TradeResult.NOT_TRADING;
        }
        TradeSide side = session.side(player.getUniqueId());
        validate(session);
        if (!session.isOpen()) {
            return TradeResult.NOT_TRADING;
        }
        if (side.ready()) {
            side.ready(false);
            session.countdown(0);
            session.touch();
        } else {
            if (session.a().isEmpty() && session.b().isEmpty()) {
                return TradeResult.NOTHING_OFFERED;
            }
            side.ready(true);
            session.touch();
            if (session.bothReady()) {
                session.countdown(settings.countdownSeconds());
            }
        }
        TradeMenus.refresh(plugin, session);
        return TradeResult.OK;
    }

    /** Drops offers the player no longer has (moved, dropped or used items, money spent). Both sides must accept again after that. */
    void validate(TradeSession session) {
        boolean changed = false;
        for (TradeSide side : List.of(session.a(), session.b())) {
            Player online = plugin.getServer().getPlayer(side.id());
            if (online == null) {
                continue;
            }
            var it = side.items().entrySet().iterator();
            while (it.hasNext()) {
                var entry = it.next();
                if (!InventoryUtil.holdsSlots(online.getInventory(), Map.of(entry.getKey(), entry.getValue()))) {
                    it.remove();
                    changed = true;
                }
            }
            if (side.money() > 0 && (!nexus.economy().isAvailable() || !nexus.economy().has(online, side.money()))) {
                side.money(0);
                changed = true;
            }
        }
        if (changed) {
            session.changed();
            for (TradeSide side : List.of(session.a(), session.b())) {
                Player online = plugin.getServer().getPlayer(side.id());
                if (online != null) {
                    messages.send(online, "trade.offer-changed");
                }
            }
            TradeMenus.refresh(plugin, session);
        }
    }

    // ------------------------------------------------------------------ the one-second tick

    /** Run once a second: expiry, distance, timeouts, offer validation and the countdown. */
    public void tick() {
        long now = System.currentTimeMillis();
        List<Request> expired = new ArrayList<>();
        for (Map<UUID, Request> map : incoming.values()) {
            map.values().stream().filter(r -> r.expiresAt() <= now).forEach(expired::add);
        }
        for (Request request : expired) {
            removeRequest(request);
            Player from = plugin.getServer().getPlayer(request.from());
            if (from != null) {
                Player to = plugin.getServer().getPlayer(request.to());
                messages.send(from, "trade.request-expired", Placeholders.of("player", to == null ? "?" : to.getName()));
            }
        }
        if (!expired.isEmpty()) {
            TradeMenus.refreshAll(plugin);
        }
        for (TradeSession session : new LinkedHashSet<>(sessions.values())) {
            if (!session.isOpen()) {
                continue;
            }
            Player pa = plugin.getServer().getPlayer(session.a().id());
            Player pb = plugin.getServer().getPlayer(session.b().id());
            if (pa == null || pb == null) {
                cancel(session, "trade.cancelled-quit", pa == null ? session.a().name() : session.b().name());
                continue;
            }
            if (settings.maxDistance() > 0 && !nexus.permissions().has(pa, "nexustrade.bypass.distance") && tooFar(pa, pb)) {
                cancel(session, "trade.cancelled-far", pa.getName());
                continue;
            }
            if (now - session.lastActivity() > settings.sessionTimeoutSeconds() * 1000L) {
                cancel(session, "trade.cancelled-timeout", pa.getName());
                continue;
            }
            validate(session);
            if (session.isOpen() && session.bothReady() && session.countdown() > 0) {
                int left = session.countdown() - 1;
                session.countdown(left);
                if (left <= 0) {
                    complete(session);
                } else {
                    TradeMenus.refresh(plugin, session);
                }
            }
        }
    }

    // ------------------------------------------------------------------ completing

    private double taxOf(double money) {
        return Math.floor(money * settings.taxPercent()) / 100.0;
    }

    private double feeFor(Player player) {
        return nexus.permissions().has(player, "nexustrade.bypass.fee") ? 0 : settings.fee();
    }

    private void fail(TradeSession session, String key) {
        session.state(TradeSession.State.OPEN); // let cancel() run its normal path
        cancel(session, key, session.a().name());
    }

    private static String summary(Map<Integer, ItemStack> items) {
        if (items.isEmpty()) {
            return "-";
        }
        List<String> parts = new ArrayList<>();
        for (ItemStack stack : items.values()) {
            parts.add(stack.getAmount() + "x " + stack.getType().name());
        }
        return String.join(", ", parts);
    }

    private void giveBack(Player player, Map<Integer, ItemStack> items) {
        for (ItemStack stack : items.values()) {
            int left = InventoryUtil.give(player.getInventory(), stack, stack.getAmount());
            if (left > 0) {
                ItemStack rest = stack.clone();
                rest.setAmount(left);
                player.getWorld().dropItemNaturally(player.getLocation(), rest);
            }
        }
    }

    private void refund(Player player, double amount) {
        if (amount > 0 && !nexus.economy().deposit(player, amount).success()) {
            plugin.getLogger().severe("Could not refund " + amount + " to " + player.getName() + " after a failed trade.");
        }
    }

    /**
     * Hands everything over in one go, on the main thread: money is withdrawn first, then the items are taken, then the
     * money is paid out and the items are given. Any failure on the way undoes the steps already done and cancels the trade.
     */
    void complete(TradeSession session) {
        if (!session.isOpen()) {
            return;
        }
        if (!session.bothReady() || session.countdownVersion() != session.version()) {
            return; // the offers changed after the countdown started
        }
        Player pa = plugin.getServer().getPlayer(session.a().id());
        Player pb = plugin.getServer().getPlayer(session.b().id());
        if (pa == null || pb == null) {
            cancel(session, "trade.cancelled-quit", pa == null ? session.a().name() : session.b().name());
            return;
        }
        session.state(TradeSession.State.COMPLETING);
        TradeSide sa = session.a();
        TradeSide sb = session.b();
        var eco = nexus.economy();
        double totalA = sa.money() + feeFor(pa);
        double totalB = sb.money() + feeFor(pb);
        try {
            if (!InventoryUtil.holdsSlots(pa.getInventory(), sa.items()) || !InventoryUtil.holdsSlots(pb.getInventory(), sb.items())) {
                fail(session, "trade.fail-items");
                return;
            }
            if ((totalA > 0 || totalB > 0) && !eco.isAvailable()) {
                fail(session, "trade.fail-money");
                return;
            }
            if ((totalA > 0 && !eco.has(pa, totalA)) || (totalB > 0 && !eco.has(pb, totalB))) {
                fail(session, "trade.fail-money");
                return;
            }
            if (totalA > 0 && !eco.withdraw(pa, totalA).success()) {
                fail(session, "trade.fail-money");
                return;
            }
            if (totalB > 0 && !eco.withdraw(pb, totalB).success()) {
                refund(pa, totalA);
                fail(session, "trade.fail-money");
                return;
            }
            if (!InventoryUtil.takeSlots(pa.getInventory(), sa.items())) {
                refund(pa, totalA);
                refund(pb, totalB);
                fail(session, "trade.fail-items");
                return;
            }
            if (!InventoryUtil.takeSlots(pb.getInventory(), sb.items())) {
                giveBack(pa, sa.items());
                refund(pa, totalA);
                refund(pb, totalB);
                fail(session, "trade.fail-items");
                return;
            }
            List<ItemStack> toA = new ArrayList<>();
            sb.items().values().forEach(s -> toA.add(s.clone()));
            List<ItemStack> toB = new ArrayList<>();
            sa.items().values().forEach(s -> toB.add(s.clone()));
            if (!InventoryUtil.fitsAll(pa.getInventory(), toA) || !InventoryUtil.fitsAll(pb.getInventory(), toB)) {
                giveBack(pa, sa.items());
                giveBack(pb, sb.items());
                refund(pa, totalA);
                refund(pb, totalB);
                fail(session, "trade.fail-space");
                return;
            }
            double netToB = sa.money() - taxOf(sa.money());
            double netToA = sb.money() - taxOf(sb.money());
            boolean paidB = false;
            if (netToB > 0) {
                EconomyResult r = eco.deposit(pb, netToB);
                if (!r.success()) {
                    undo(pa, pb, sa, sb, totalA, totalB, false, netToB);
                    fail(session, "trade.fail-money");
                    return;
                }
                paidB = true;
            }
            if (netToA > 0 && !eco.deposit(pa, netToA).success()) {
                undo(pa, pb, sa, sb, totalA, totalB, paidB, netToB);
                fail(session, "trade.fail-money");
                return;
            }
            giveBack(pa, sb.items());
            giveBack(pb, sa.items());
            finish(session, pa, pb, netToA, netToB);
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "Trade " + session.id() + " failed unexpectedly", e);
            fail(session, "trade.fail-error");
        }
    }

    private void undo(Player pa, Player pb, TradeSide sa, TradeSide sb, double totalA, double totalB, boolean paidB, double netToB) {
        if (paidB && !nexus.economy().withdraw(pb, netToB).success()) {
            plugin.getLogger().severe("Could not take back " + netToB + " from " + pb.getName() + " while undoing a trade; check the economy.");
        }
        giveBack(pa, sa.items());
        giveBack(pb, sb.items());
        refund(pa, totalA);
        refund(pb, totalB);
    }

    private void finish(TradeSession session, Player pa, Player pb, double netToA, double netToB) {
        session.state(TradeSession.State.DONE);
        sessions.remove(session.a().id(), session);
        sessions.remove(session.b().id(), session);
        completed++;
        TradeSide sa = session.a();
        TradeSide sb = session.b();
        String giveA = describe(sa);
        String giveB = describe(sb);
        messages.send(pa, "trade.completed", Placeholders.of("player", pb.getName(), "gave", giveA, "got", giveB));
        messages.send(pb, "trade.completed", Placeholders.of("player", pa.getName(), "gave", giveB, "got", giveA));
        nexus.sounds().play(pa, "success");
        nexus.sounds().play(pb, "success");
        TradeMenus.closeFor(pa, session);
        TradeMenus.closeFor(pb, session);
        TradeRepository.Entry entry = new TradeRepository.Entry(0, System.currentTimeMillis(), sa.id(), sa.name(), sb.id(), sb.name(),
                sa.money(), sb.money(), summary(sa.items()), summary(sb.items()));
        repo.insert(entry).exceptionally(e -> {
            plugin.getLogger().log(Level.WARNING, "Could not write the trade log", e);
            return 0;
        });
        nexus.audit().record(pa, plugin, "trade.complete", sb.name(),
                "gave " + summary(sa.items()) + " + " + sa.money() + ", got " + summary(sb.items()) + " + " + sb.money());
        plugin.getServer().getPluginManager().callEvent(new TradeCompleteEvent(session));
    }

    private String describe(TradeSide side) {
        List<String> parts = new ArrayList<>();
        if (!side.items().isEmpty()) {
            parts.add(summary(side.items()));
        }
        if (side.money() > 0) {
            parts.add(nexus.economy().format(side.money()));
        }
        return parts.isEmpty() ? "-" : String.join(", ", parts);
    }

    // ------------------------------------------------------------------ housekeeping

    public void purgeHistory() {
        if (settings.retentionDays() > 0) {
            repo.purgeOlderThan(System.currentTimeMillis() - settings.retentionDays() * 86_400_000L);
        }
    }

    /** Cancels every trade (plugin disable or reload). Nothing was taken, so nothing needs undoing. */
    public void cancelAll(String reasonKey) {
        for (TradeSession session : new LinkedHashSet<>(sessions.values())) {
            cancel(session, reasonKey, "-");
        }
        incoming.clear();
        outgoing.clear();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        TradeSession session = sessions.get(player.getUniqueId());
        if (session != null) {
            cancel(session, "trade.cancelled-quit", player.getName());
        }
        Map<UUID, Request> mine = incoming.remove(player.getUniqueId());
        if (mine != null) {
            mine.values().forEach(r -> outgoing.remove(r.from(), r));
        }
        Request sent = outgoing.remove(player.getUniqueId());
        if (sent != null) {
            removeRequest(sent);
        }
        requestsOff.remove(player.getUniqueId());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        TradeSession session = sessions.get(event.getEntity().getUniqueId());
        if (session != null) {
            cancel(session, "trade.cancelled-death", event.getEntity().getName());
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        nexus.players().getData(id, NS, "requests-off").thenAccept(value -> {
            if (value.isPresent() && value.get().equals("true")) {
                plugin.getServer().getScheduler().runTask(plugin, () -> requestsOff.add(id));
            }
        });
    }
}
