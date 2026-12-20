package dev.nexus.alliances;

import dev.nexus.alliances.event.RelationChangedEvent;
import org.bukkit.Bukkit;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * Diplomacy between organisations: alliances (both sides agree), war (one side declares) and truces (both agree, timed).
 * State lives in memory and is saved to the database on every change. All changes run on the main thread.
 */
public final class AllianceService {

    /** Settings from config.yml. */
    public record Settings(int maxAllies, long requestMillis, long truceMillis, long minWarMillis, boolean protectAllies) {
    }

    private final AllianceStore store;
    private volatile Settings settings;
    private final Map<String, OrgProvider> providers = new ConcurrentHashMap<>();
    private final Map<String, AllianceStore.Link> links = new ConcurrentHashMap<>();
    private final List<AllianceStore.Request> requests = new java.util.concurrent.CopyOnWriteArrayList<>();
    private volatile BiConsumer<Org, String> notifier = (org, key) -> { };

    public AllianceService(AllianceStore store, Settings settings) {
        this.store = store;
        this.settings = settings;
    }

    public void update(Settings settings) {
        this.settings = settings;
    }

    public Settings settings() {
        return settings;
    }

    /** Called with (organisation, message key + "|" + other organisation name) so the plugin can tell its online members. */
    public void notifier(BiConsumer<Org, String> notifier) {
        this.notifier = notifier;
    }

    public void load() throws SQLException {
        links.clear();
        for (AllianceStore.Link l : store.links()) {
            links.put(pair(l.a(), l.b()), l);
        }
        requests.clear();
        requests.addAll(store.requests());
    }

    // ------------------------------------------------------------------ providers

    public void registerProvider(OrgProvider provider) {
        providers.put(provider.kind(), provider);
    }

    public void unregisterProvider(String kind) {
        providers.remove(kind);
    }

    public Collection<OrgProvider> providers() {
        return List.copyOf(providers.values());
    }

    public Org resolve(String key) {
        if (key == null) {
            return null;
        }
        int i = key.indexOf(':');
        if (i < 0) {
            return null;
        }
        OrgProvider p = providers.get(key.substring(0, i));
        return p == null ? null : p.byId(key.substring(i + 1));
    }

    public List<Org> allOrgs() {
        List<Org> out = new ArrayList<>();
        for (OrgProvider p : providers.values()) {
            out.addAll(p.all());
        }
        return out;
    }

    /** Organisations the player may decide for (one per provider at most). */
    public List<Org> managedBy(UUID player) {
        List<Org> out = new ArrayList<>();
        for (OrgProvider p : providers.values()) {
            Org o = p.ofPlayer(player);
            if (o != null && p.canManage(player, o)) {
                out.add(o);
            }
        }
        return out;
    }

    public List<Org> orgsOf(UUID player) {
        List<Org> out = new ArrayList<>();
        for (OrgProvider p : providers.values()) {
            Org o = p.ofPlayer(player);
            if (o != null) {
                out.add(o);
            }
        }
        return out;
    }

    private boolean canManage(UUID actor, Org org) {
        OrgProvider p = providers.get(org.kind());
        return p != null && p.canManage(actor, org);
    }

    // ------------------------------------------------------------------ queries

    private static String pair(String a, String b) {
        return a.compareTo(b) <= 0 ? a + "|" + b : b + "|" + a;
    }

    public Relation relation(Org a, Org b) {
        if (a == null || b == null || a.key().equals(b.key())) {
            return Relation.NEUTRAL;
        }
        AllianceStore.Link l = links.get(pair(a.key(), b.key()));
        if (l == null) {
            return Relation.NEUTRAL;
        }
        if (l.relation() == Relation.TRUCE && l.until() <= System.currentTimeMillis()) {
            expire(l);
            return Relation.NEUTRAL;
        }
        return l.relation();
    }

    public long relationSince(Org a, Org b) {
        AllianceStore.Link l = links.get(pair(a.key(), b.key()));
        return l == null ? 0 : l.since();
    }

    public long relationUntil(Org a, Org b) {
        AllianceStore.Link l = links.get(pair(a.key(), b.key()));
        return l == null ? 0 : l.until();
    }

    /** Organisations related to {@code org} in the given way. */
    public List<Org> related(Org org, Relation relation) {
        List<Org> out = new ArrayList<>();
        for (AllianceStore.Link l : List.copyOf(links.values())) {
            String other = l.a().equals(org.key()) ? l.b() : l.b().equals(org.key()) ? l.a() : null;
            if (other == null) {
                continue;
            }
            Org o = resolve(other);
            if (o != null && relation(org, o) == relation) {
                out.add(o);
            }
        }
        return out;
    }

    public List<AllianceStore.Request> incoming(Org org) {
        purgeExpired();
        return requests.stream().filter(r -> r.to().equals(org.key())).toList();
    }

    public List<AllianceStore.Request> outgoing(Org org) {
        purgeExpired();
        return requests.stream().filter(r -> r.from().equals(org.key())).toList();
    }

    private boolean pending(String from, String to, String type) {
        return requests.stream().anyMatch(r -> r.from().equals(from) && r.to().equals(to) && r.type().equals(type));
    }

    /** Relation between two players: the first relation found between any of their organisations, war beating alliance. */
    public Relation between(UUID p1, UUID p2) {
        Relation best = Relation.NEUTRAL;
        for (Org a : orgsOf(p1)) {
            for (Org b : orgsOf(p2)) {
                Relation r = relation(a, b);
                if (r == Relation.WAR) {
                    return r;
                }
                if (r != Relation.NEUTRAL) {
                    best = r;
                }
            }
        }
        return best;
    }

    public boolean allied(UUID p1, UUID p2) {
        return between(p1, p2) == Relation.ALLIED;
    }

    public boolean atWar(UUID p1, UUID p2) {
        return between(p1, p2) == Relation.WAR;
    }

    // ------------------------------------------------------------------ actions

    private Result guard(UUID actor, Org org, Org other) {
        if (org == null || other == null) {
            return Result.UNKNOWN;
        }
        if (org.key().equals(other.key())) {
            return Result.SAME_ORG;
        }
        if (!canManage(actor, org)) {
            return Result.NO_PERMISSION;
        }
        return null;
    }

    /** Asks {@code other} for an alliance. When {@code other} already asked us, the alliance is made at once. */
    public synchronized Result propose(UUID actor, Org org, Org other) {
        Result bad = guard(actor, org, other);
        if (bad != null) {
            return bad;
        }
        Relation r = relation(org, other);
        if (r == Relation.ALLIED) {
            return Result.ALREADY_ALLIED;
        }
        if (r != Relation.NEUTRAL) {
            return r == Relation.WAR ? Result.ALREADY_AT_WAR : Result.UNDER_TRUCE;
        }
        if (pending(other.key(), org.key(), "ALLIANCE")) {
            return accept(actor, org, other);
        }
        if (pending(org.key(), other.key(), "ALLIANCE")) {
            return Result.ALREADY_SENT;
        }
        if (related(org, Relation.ALLIED).size() >= settings.maxAllies() || related(other, Relation.ALLIED).size() >= settings.maxAllies()) {
            return Result.TOO_MANY_ALLIES;
        }
        AllianceStore.Request req = new AllianceStore.Request(org.key(), other.key(), "ALLIANCE", System.currentTimeMillis());
        requests.add(req);
        store.saveRequest(req);
        notifier.accept(other, "notice.alliance-request|" + org.name());
        return Result.REQUEST_SENT;
    }

    public synchronized Result accept(UUID actor, Org org, Org from) {
        Result bad = guard(actor, org, from);
        if (bad != null) {
            return bad;
        }
        purgeExpired();
        if (!pending(from.key(), org.key(), "ALLIANCE")) {
            return Result.NO_REQUEST;
        }
        if (relation(org, from) != Relation.NEUTRAL) {
            removeRequest(from.key(), org.key(), "ALLIANCE");
            return Result.NOT_NEUTRAL;
        }
        if (related(org, Relation.ALLIED).size() >= settings.maxAllies() || related(from, Relation.ALLIED).size() >= settings.maxAllies()) {
            return Result.TOO_MANY_ALLIES;
        }
        removeRequest(from.key(), org.key(), "ALLIANCE");
        removeRequest(org.key(), from.key(), "ALLIANCE");
        change(org, from, Relation.ALLIED, 0);
        notifier.accept(from, "notice.allied|" + org.name());
        return Result.ALLIED;
    }

    public synchronized Result deny(UUID actor, Org org, Org from) {
        Result bad = guard(actor, org, from);
        if (bad != null) {
            return bad;
        }
        boolean any = pending(from.key(), org.key(), "ALLIANCE") || pending(from.key(), org.key(), "TRUCE");
        if (!any) {
            return Result.NO_REQUEST;
        }
        removeRequest(from.key(), org.key(), "ALLIANCE");
        removeRequest(from.key(), org.key(), "TRUCE");
        return Result.DENIED;
    }

    /** Takes back a request this organisation sent. */
    public synchronized Result withdraw(UUID actor, Org org, Org to) {
        Result bad = guard(actor, org, to);
        if (bad != null) {
            return bad;
        }
        boolean any = pending(org.key(), to.key(), "ALLIANCE") || pending(org.key(), to.key(), "TRUCE");
        if (!any) {
            return Result.NO_REQUEST;
        }
        removeRequest(org.key(), to.key(), "ALLIANCE");
        removeRequest(org.key(), to.key(), "TRUCE");
        return Result.DENIED;
    }

    public synchronized Result breakAlliance(UUID actor, Org org, Org other) {
        Result bad = guard(actor, org, other);
        if (bad != null) {
            return bad;
        }
        if (relation(org, other) != Relation.ALLIED) {
            return Result.NOT_ALLIED;
        }
        change(org, other, Relation.NEUTRAL, 0);
        notifier.accept(other, "notice.alliance-ended|" + org.name());
        return Result.ALLIANCE_ENDED;
    }

    public synchronized Result declareWar(UUID actor, Org org, Org other) {
        Result bad = guard(actor, org, other);
        if (bad != null) {
            return bad;
        }
        switch (relation(org, other)) {
            case ALLIED -> {
                return Result.ALREADY_ALLIED;
            }
            case WAR -> {
                return Result.ALREADY_AT_WAR;
            }
            case TRUCE -> {
                return Result.UNDER_TRUCE;
            }
            default -> {
            }
        }
        removeRequest(org.key(), other.key(), "ALLIANCE");
        removeRequest(other.key(), org.key(), "ALLIANCE");
        change(org, other, Relation.WAR, 0);
        notifier.accept(other, "notice.war|" + org.name());
        return Result.WAR_DECLARED;
    }

    /** Offers a truce; when the other side already offered one it is signed at once. */
    public synchronized Result offerTruce(UUID actor, Org org, Org other) {
        Result bad = guard(actor, org, other);
        if (bad != null) {
            return bad;
        }
        if (relation(org, other) != Relation.WAR) {
            return Result.NOT_AT_WAR;
        }
        if (System.currentTimeMillis() - relationSince(org, other) < settings.minWarMillis()) {
            return Result.WAR_COOLDOWN;
        }
        if (pending(other.key(), org.key(), "TRUCE")) {
            return acceptTruce(actor, org, other);
        }
        if (pending(org.key(), other.key(), "TRUCE")) {
            return Result.ALREADY_SENT;
        }
        AllianceStore.Request req = new AllianceStore.Request(org.key(), other.key(), "TRUCE", System.currentTimeMillis());
        requests.add(req);
        store.saveRequest(req);
        notifier.accept(other, "notice.truce-offer|" + org.name());
        return Result.TRUCE_OFFERED;
    }

    public synchronized Result acceptTruce(UUID actor, Org org, Org from) {
        Result bad = guard(actor, org, from);
        if (bad != null) {
            return bad;
        }
        purgeExpired();
        if (!pending(from.key(), org.key(), "TRUCE")) {
            return Result.NO_REQUEST;
        }
        if (relation(org, from) != Relation.WAR) {
            removeRequest(from.key(), org.key(), "TRUCE");
            return Result.NOT_AT_WAR;
        }
        removeRequest(from.key(), org.key(), "TRUCE");
        removeRequest(org.key(), from.key(), "TRUCE");
        change(org, from, Relation.TRUCE, System.currentTimeMillis() + settings.truceMillis());
        notifier.accept(from, "notice.truce|" + org.name());
        return Result.TRUCE_SIGNED;
    }

    /** An organisation was disbanded: forget every relation and request it had. */
    public synchronized void orgRemoved(Org org) {
        String key = org.key();
        for (AllianceStore.Link l : List.copyOf(links.values())) {
            if (l.a().equals(key) || l.b().equals(key)) {
                links.remove(pair(l.a(), l.b()));
            }
        }
        requests.removeIf(r -> r.from().equals(key) || r.to().equals(key));
        store.forget(key);
    }

    /** Ends truces that ran out and drops old requests. Called once a minute. */
    public synchronized void tick() {
        long now = System.currentTimeMillis();
        for (AllianceStore.Link l : List.copyOf(links.values())) {
            if (l.relation() == Relation.TRUCE && l.until() <= now) {
                expire(l);
            }
        }
        purgeExpired();
    }

    // ------------------------------------------------------------------ internals

    private void expire(AllianceStore.Link l) {
        links.remove(pair(l.a(), l.b()));
        store.saveLink(new AllianceStore.Link(l.a(), l.b(), Relation.NEUTRAL, System.currentTimeMillis(), 0));
        Org a = resolve(l.a());
        Org b = resolve(l.b());
        if (a != null && b != null) {
            fire(a, b, Relation.TRUCE, Relation.NEUTRAL);
            notifier.accept(a, "notice.truce-over|" + b.name());
            notifier.accept(b, "notice.truce-over|" + a.name());
        }
    }

    private void change(Org a, Org b, Relation to, long until) {
        Relation before = relation(a, b);
        String ka = a.key().compareTo(b.key()) <= 0 ? a.key() : b.key();
        String kb = ka.equals(a.key()) ? b.key() : a.key();
        AllianceStore.Link link = new AllianceStore.Link(ka, kb, to, System.currentTimeMillis(), until);
        if (to == Relation.NEUTRAL) {
            links.remove(pair(ka, kb));
        } else {
            links.put(pair(ka, kb), link);
        }
        store.saveLink(link);
        fire(a, b, before, to);
    }

    private void fire(Org a, Org b, Relation before, Relation after) {
        if (Bukkit.getServer() != null) {
            Bukkit.getPluginManager().callEvent(new RelationChangedEvent(a, b, before, after));
        }
    }

    private void removeRequest(String from, String to, String type) {
        if (requests.removeIf(r -> r.from().equals(from) && r.to().equals(to) && r.type().equals(type))) {
            store.deleteRequest(from, to, type);
        }
    }

    private void purgeExpired() {
        long limit = System.currentTimeMillis() - settings.requestMillis();
        for (AllianceStore.Request r : List.copyOf(requests)) {
            if (r.created() < limit) {
                removeRequest(r.from(), r.to(), r.type());
            }
        }
    }

    public Map<String, Integer> summary(Org org) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Relation r : new Relation[]{Relation.ALLIED, Relation.WAR, Relation.TRUCE}) {
            out.put(r.name(), related(org, r).size());
        }
        return out;
    }
}
