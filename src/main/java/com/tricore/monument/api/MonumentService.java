package com.tricore.monument.api;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Set;

/**
 * The public Monument API, registered with Bukkit's {@link org.bukkit.plugin.ServicesManager} so other
 * plugins/modules can grant relics and observe progression without a hard dependency:
 *
 * <pre>{@code
 * RegisteredServiceProvider<MonumentService> rsp =
 *         Bukkit.getServicesManager().getRegistration(MonumentService.class);
 * if (rsp != null) rsp.getProvider().createRelic("dragon");
 * }</pre>
 */
public interface MonumentService {

    // ---- progression ----

    boolean isRelicActivated(String relicId);

    int getActivatedRelicCount();

    /** 0 = dormant … 4 = fully awakened. */
    int getCurrentStage();

    Set<String> getActivatedRelics();

    boolean isCompleted();

    /**
     * @return true if the Blessing tied to {@code relicId} is currently active (its relic is inserted and the
     * blessing is enabled in config). Other TriCore modules can query this to react to Monument progression;
     * the Blessings' own survival effects are applied internally by the Monument's BlessingManager.
     */
    boolean hasBlessing(String relicId);

    // ---- relic items ----

    /** Creates the custom relic item for {@code relicId}, or null if no such relic is configured. */
    @Nullable
    ItemStack createRelic(String relicId);

    boolean isRelic(ItemStack item);

    /** The relic id carried by {@code item}, or null if it isn't a Monument relic. */
    @Nullable
    String getRelicId(ItemStack item);

    /** All configured relic ids. */
    Set<String> getRelicIds();

    // ---- admin/programmatic activation ----

    /**
     * Activates {@code relicId} as though it were inserted (full visuals + persistence). {@code source} may
     * be null for console/automatic activation. Returns true if it became newly activated.
     */
    boolean activateRelic(String relicId, @Nullable Player source);
}
