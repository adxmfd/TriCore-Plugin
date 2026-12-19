package com.tricore.monument.config;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;

import java.util.Locale;

/**
 * A configurable sound. Accepts either a namespaced key ({@code minecraft:block.beacon.activate}) or the
 * classic enum-style name ({@code BLOCK_BEACON_ACTIVATE}), which is normalised to a key. Resolving through a
 * {@link Key} avoids the Bukkit {@code Sound} registry churn across Paper versions.
 *
 * @param key    the resolved sound key (may be null if the name was blank/invalid)
 * @param volume playback volume (also controls audible radius)
 * @param pitch  playback pitch
 */
public record SoundSpec(Key key, float volume, float pitch) {

    public static final SoundSpec NONE = new SoundSpec(null, 1f, 1f);

    /** Parses a raw sound name plus volume/pitch. Returns {@link #NONE} (silent) if the name is blank. */
    public static SoundSpec parse(String raw, float volume, float pitch) {
        if (raw == null || raw.isBlank()) return NONE;
        String s = raw.trim();
        Key key = s.contains(":") ? Key.key(s.toLowerCase(Locale.ROOT)) : fromEnumName(s);
        return new SoundSpec(key, volume, pitch);
    }

    /**
     * Resolves an enum-style name (e.g. {@code BLOCK_RESPAWN_ANCHOR_CHARGE}) to its real sound key. A blind
     * {@code '_'->'.'} replace is wrong because path segments can be multi-word ids ({@code respawn_anchor},
     * {@code amethyst_block}, {@code power_select}). We ask the Bukkit {@code Sound} type — which knows the
     * canonical key — via reflection (so this compiles whether {@code Sound} is an enum or a registry
     * interface), falling back to the naive conversion only if that lookup isn't available.
     */
    private static Key fromEnumName(String enumName) {
        String upper = enumName.toUpperCase(Locale.ROOT);
        try {
            java.lang.reflect.Method valueOf = Class.forName("org.bukkit.Sound").getMethod("valueOf", String.class);
            Object sound = valueOf.invoke(null, upper);
            if (sound instanceof org.bukkit.Keyed keyed) {
                org.bukkit.NamespacedKey nk = keyed.getKey();
                return Key.key(nk.getNamespace(), nk.getKey());
            }
        } catch (Throwable ignored) {
            // Sound isn't a simple enum here — fall through to a best-effort conversion.
        }
        return Key.key("minecraft", enumName.toLowerCase(Locale.ROOT).replace('_', '.'));
    }

    public boolean isPresent() {
        return key != null;
    }

    /** Builds the Adventure sound (master category) for playback at a location. */
    public Sound adventure() {
        return Sound.sound(key, Sound.Source.MASTER, volume, pitch);
    }
}
