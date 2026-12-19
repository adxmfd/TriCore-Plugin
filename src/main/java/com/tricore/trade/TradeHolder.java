package com.tricore.trade;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.Set;
import java.util.UUID;

/**
 * Real, editable inventory holder for one side of a trade window. Unlike a {@link com.tricore.gui.Menu}
 * (whose clicks {@code GuiListener} cancels wholesale) this is a genuine inventory whose own-offer slots
 * accept items; {@link TradeListener} does all the fine-grained gating. Carries the shared
 * {@link TradeSession} and which participant is viewing this window.
 */
public final class TradeHolder implements InventoryHolder {

    /** The 16 slots (left half, rows 0-3) the viewer may edit — their own offer. Order matters (parallels {@link #MIRROR_SLOTS}). */
    public static final int[] OWN_OFFER_SLOTS = {0, 1, 2, 3, 9, 10, 11, 12, 18, 19, 20, 21, 27, 28, 29, 30};
    /** The 16 read-only mirror slots (right half) showing clones of the partner's offer. Parallel to {@link #OWN_OFFER_SLOTS}. */
    public static final int[] MIRROR_SLOTS = {5, 6, 7, 8, 14, 15, 16, 17, 23, 24, 25, 26, 32, 33, 34, 35};
    public static final int[] DIVIDER_SLOTS = {4, 13, 22, 31, 40, 49};
    public static final int[] FILLER_SLOTS = {36, 37, 38, 39, 41, 42, 43, 44, 47, 48, 50, 51};
    public static final int CONFIRM = 45, OWN_LAMP = 46, PARTNER_LAMP = 52, CANCEL = 53;

    private static final Set<Integer> OWN_OFFER = Set.of(0, 1, 2, 3, 9, 10, 11, 12, 18, 19, 20, 21, 27, 28, 29, 30);

    private final TradeSession session;
    private final UUID viewer;
    private Inventory inventory;

    public TradeHolder(TradeSession session, UUID viewer) {
        this.session = session;
        this.viewer = viewer;
    }

    public TradeSession session() { return session; }
    public UUID viewer() { return viewer; }
    void inventory(Inventory inv) { this.inventory = inv; }
    @Override public Inventory getInventory() { return inventory; }

    /** True only for the viewer's own editable offer slots (identified by index, never by item type). */
    public static boolean isOwnOffer(int rawSlot) { return OWN_OFFER.contains(rawSlot); }
}
