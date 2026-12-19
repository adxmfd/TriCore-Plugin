package com.tricore.util;

/**
 * A shared main-thread flag that is raised while TriCore is <em>programmatically</em> breaking blocks
 * (the VeinMiner enchantment). TriCore's own block-break observers — the Watchdog nuker check and the
 * X-ray alert — consult it and ignore those synthetic breaks, so vein-mining a big vein in one tick can
 * never flag the miner as a cheater or spam an X-ray alert.
 *
 * <p>All block breaking happens on the main thread, so a plain boolean is sufficient (no synchronisation).
 */
public final class BreakGuard {

    private boolean active;

    public boolean active() {
        return active;
    }

    public void begin() {
        active = true;
    }

    public void end() {
        active = false;
    }
}
