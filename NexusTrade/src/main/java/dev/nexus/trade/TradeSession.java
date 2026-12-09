package dev.nexus.trade;

import java.util.UUID;

/** A running trade between two players. Everything here is touched on the main thread only. */
public final class TradeSession {

    public enum State { OPEN, COMPLETING, DONE, CANCELLED }

    private final long id;
    private final TradeSide a;
    private final TradeSide b;
    private State state = State.OPEN;
    private int version;
    private int countdown; // seconds left, 0 = not counting
    private int countdownVersion;
    private final long startedAt = System.currentTimeMillis();
    private long lastActivity = System.currentTimeMillis();

    TradeSession(long id, TradeSide a, TradeSide b) {
        this.id = id;
        this.a = a;
        this.b = b;
    }

    public long id() {
        return id;
    }

    public TradeSide a() {
        return a;
    }

    public TradeSide b() {
        return b;
    }

    public State state() {
        return state;
    }

    void state(State state) {
        this.state = state;
    }

    public boolean isOpen() {
        return state == State.OPEN;
    }

    public TradeSide side(UUID player) {
        return a.id().equals(player) ? a : b.id().equals(player) ? b : null;
    }

    public TradeSide other(UUID player) {
        return a.id().equals(player) ? b : a;
    }

    public int countdown() {
        return countdown;
    }

    void countdown(int seconds) {
        this.countdown = seconds;
        this.countdownVersion = version;
    }

    int countdownVersion() {
        return countdownVersion;
    }

    public int version() {
        return version;
    }

    public long startedAt() {
        return startedAt;
    }

    public long lastActivity() {
        return lastActivity;
    }

    /** Something in the offers changed: both players must accept again. */
    void changed() {
        version++;
        a.ready(false);
        b.ready(false);
        countdown = 0;
        lastActivity = System.currentTimeMillis();
    }

    void touch() {
        lastActivity = System.currentTimeMillis();
    }

    public boolean bothReady() {
        return a.ready() && b.ready();
    }
}
