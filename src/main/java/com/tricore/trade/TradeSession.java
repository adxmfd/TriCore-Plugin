package com.tricore.trade;

import org.bukkit.inventory.Inventory;

import java.util.UUID;

/**
 * Pure state for one open trade between two players: the two per-player windows, each side's confirm
 * flag, and a lifecycle {@link State}. No Bukkit scheduling here — {@link TradeManager} drives it, all on
 * the main thread. {@code settled} is the idempotency guard that makes cancel/execute run exactly once.
 */
public final class TradeSession {

    public enum State { OPEN, EXECUTING, DONE, CANCELLED }

    private final UUID a;
    private final UUID b;
    private Inventory windowA;
    private Inventory windowB;
    private boolean confirmedA;
    private boolean confirmedB;
    private State state = State.OPEN;
    private boolean settled;

    public TradeSession(UUID a, UUID b) {
        this.a = a;
        this.b = b;
    }

    public UUID a() { return a; }
    public UUID b() { return b; }
    public UUID other(UUID u) { return u.equals(a) ? b : a; }
    public boolean has(UUID u) { return u.equals(a) || u.equals(b); }

    public void windowA(Inventory inv) { this.windowA = inv; }
    public Inventory windowA() { return windowA; }
    public void windowB(Inventory inv) { this.windowB = inv; }
    public Inventory windowB() { return windowB; }
    public Inventory windowOf(UUID u) { return u.equals(a) ? windowA : windowB; }

    public boolean confirmed(UUID u) { return u.equals(a) ? confirmedA : confirmedB; }
    public void confirmed(UUID u, boolean v) { if (u.equals(a)) confirmedA = v; else confirmedB = v; }
    public boolean bothConfirmed() { return confirmedA && confirmedB; }
    public void clearConfirms() { confirmedA = false; confirmedB = false; }

    public State state() { return state; }
    public void state(State s) { this.state = s; }
    public boolean settled() { return settled; }
    public void settled(boolean s) { this.settled = s; }
}
