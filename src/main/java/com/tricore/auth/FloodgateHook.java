package com.tricore.auth;

import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.UUID;

/**
 * Thin, optional bridge to the Floodgate API used to identify Bedrock players connecting through
 * Geyser. Floodgate is a soft-dependency, so the plugin must load and run whether or not it is
 * installed. To guarantee that, this class never references any {@code org.geysermc.*} type outside
 * a method that has already confirmed Floodgate is present ({@link #isEnabled()} is checked first),
 * which stops the JVM from trying to link the missing class when the API jar is absent.
 */
public final class FloodgateHook {

    private final boolean enabled;

    public FloodgateHook(JavaPlugin plugin) {
        // Mere presence of the plugin is enough; individual API calls are still guarded per-call.
        this.enabled = Bukkit.getPluginManager().getPlugin("floodgate") != null;
        if (enabled) {
            plugin.getLogger().info("Floodgate detected — Bedrock players will be recognised.");
        }
    }

    /** @return {@code true} if the Floodgate plugin is installed on this server. */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * @return {@code true} if {@code uuid} belongs to a Bedrock player connected via Floodgate.
     *         Always {@code false} when Floodgate is not installed. Any linkage or runtime error is
     *         swallowed and treated as "not a Bedrock player" so a broken/mismatched API never
     *         blocks logins.
     */
    public boolean isBedrock(UUID uuid) {
        if (!enabled) return false;
        try {
            // The ONLY reference to FloodgateApi, reached only when the plugin is present.
            return org.geysermc.floodgate.api.FloodgateApi.getInstance().isFloodgatePlayer(uuid);
        } catch (Throwable t) {
            // Catches NoClassDefFoundError too, in case the jar is present but incompatible.
            return false;
        }
    }
}
