package com.tricore.rpg.ability;

import com.tricore.rpg.combat.WatchdogBridge;
import com.tricore.rpg.feedback.CombatFeedback;
import com.tricore.rpg.style.WeaponStyle;
import com.tricore.rpg.style.WeaponTier;
import com.tricore.rpg.vfx.AbilityVfxService;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

/**
 * The invocation context handed to an {@link Ability} for one activation. Bundles the acting player + the item
 * that carries the ability with the shared services (cooldowns, anti-cheat bridge, config, feedback) and the small
 * helpers an ability needs — the cooldown gate and the <em>guarded synthetic burst</em> that opens the Watchdog
 * window, marks the damage ability-dealt, deals it, then clears the guard + window.
 *
 * <p><b>Redesign (2026-09-19):</b> identity is the {@code ability_id} (a Tome grafts it onto a plain vanilla item)
 * — there is no custom-weapon archetype/id here anymore.
 */
public final class AbilityContext {

    private final JavaPlugin plugin;
    private final Player player;
    private final ItemStack item;
    private final String abilityId;
    private final WeaponStyle style;
    private final WeaponTier tier;
    private final AbilityCooldownService cooldowns;
    private final WatchdogBridge watchdog;
    private final CombatFeedback feedback;
    private final AbilityVfxService vfx;

    public AbilityContext(JavaPlugin plugin, Player player, ItemStack item, String abilityId, WeaponStyle style,
                          WeaponTier tier, AbilityCooldownService cooldowns, WatchdogBridge watchdog,
                          CombatFeedback feedback, AbilityVfxService vfx) {
        this.plugin = plugin;
        this.player = player;
        this.item = item;
        this.abilityId = abilityId;
        this.style = style;
        this.tier = tier == null ? WeaponTier.NETHERITE : tier;
        this.cooldowns = cooldowns;
        this.watchdog = watchdog;
        this.feedback = feedback;
        this.vfx = vfx;
    }

    public Player player() { return player; }
    public ItemStack item() { return item; }
    public String abilityId() { return abilityId; }

    /** The Weapon Style on the item this ability is running from, or null if the item has no style (plain vanilla). */
    public WeaponStyle style() { return style; }

    /** The item's post-Netherite {@link WeaponTier} (never null — a plain/untiered item reads as Netherite). */
    public WeaponTier tier() { return tier; }

    /** True if the item is at least {@code t} — the gate every Tome's individual tier improvement (R4 §4.1) uses. */
    public boolean atLeast(WeaponTier t) { return t != null && tier.ordinal() >= t.ordinal(); }

    /** Refund {@code millis} of {@code abilityKey}'s cooldown (tier improvements that reward tempo — e.g. an execute). */
    public void refund(String abilityKey, long millis) {
        cooldowns.reduce(player.getUniqueId(), abilityKey, millis);
    }

    /** The centralized VFX/audio service (REDESIGN §R2.6 §10) — abilities draw all spectacle through this. */
    public AbilityVfxService vfx() { return vfx; }

    /**
     * The player's horizontal facing as a unit vector, robust when looking straight up/down: a vertical look
     * ({@code setY(0)} → zero vector) would make {@code normalize()} return NaN, so this falls back to the body yaw.
     * Cone/line abilities use this to lay out their footprint on the ground plane.
     */
    public Vector horizontalLook() {
        Vector look = player.getEyeLocation().getDirection().setY(0);
        if (look.lengthSquared() < 1.0e-6) {
            double yaw = Math.toRadians(player.getLocation().getYaw());
            return new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
        }
        return look.normalize();
    }

    // ---- config (dungeon.rpg.* with code defaults, so it works on a config the plugin never wrote) ----

    public double cfgDouble(String suffix, double def) {
        return plugin.getConfig().getDouble("dungeon.rpg." + suffix, def);
    }

    public long cfgLong(String suffix, long def) {
        return plugin.getConfig().getLong("dungeon.rpg." + suffix, def);
    }

    public int cfgInt(String suffix, int def) {
        return plugin.getConfig().getInt("dungeon.rpg." + suffix, def);
    }

    // ---- cooldown gate ----

    /** True if {@code abilityKey} is off cooldown (and starts a fresh {@code cooldownMillis} cooldown). */
    public boolean tryUse(String abilityKey, long cooldownMillis) {
        return cooldowns.tryUse(player.getUniqueId(), abilityKey, cooldownMillis);
    }

    /**
     * Mirror the cooldown on the client item so it visibly greys out (best-effort; purely cosmetic).
     *
     * <p><b>Never</b> applied to a "use-primary" weapon (bow / crossbow / trident / shield): a client item-use
     * cooldown on those materials blocks the vanilla draw / load / throw / raise for the whole ability cooldown,
     * which would stop the player using the weapon normally after firing an ability. The ability itself stays gated
     * by its own server-side cooldown ({@link #tryUse}); the player may keep using the base weapon freely.
     */
    public void mirrorItemCooldown(long cooldownMillis) {
        Material type = item.getType();
        if (isUsePrimary(type)) return; // keep the bow/crossbow/trident/shield usable — gate only the ability
        // R8: with two tome slots (and/or a baked mechanic) greying the whole material would falsely tell the player
        // the weapon is on cooldown while the OTHER ability is ready. Skip the cosmetic greying for multi-ability
        // items; each ability's own server-side cooldown (tryUse) stays authoritative.
        if (itemHasMultipleAbilities()) return;
        try {
            player.setCooldown(type, (int) Math.max(0, cooldownMillis / 50)); // ms → ticks
        } catch (Throwable ignored) {
            // setCooldown can reject some materials; the server-side cooldown is authoritative regardless.
        }
    }

    /** True for weapons whose primary action is a right-click "use" that a client item-cooldown would freeze. */
    private static boolean isUsePrimary(Material m) {
        return m == Material.BOW || m == Material.CROSSBOW || m == Material.TRIDENT || m == Material.SHIELD;
    }

    /** True if the item carries more than one dispatchable ability (two tome slots and/or a baked mechanic). */
    private boolean itemHasMultipleAbilities() {
        if (item == null) return false;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return false;
        var pdc = meta.getPersistentDataContainer();
        int n = 0;
        if (pdc.has(new NamespacedKey(plugin, "ability_id"), PersistentDataType.STRING)) n++;
        if (pdc.has(new NamespacedKey(plugin, "ability_id_2"), PersistentDataType.STRING)) n++;
        if (pdc.has(new NamespacedKey(plugin, "baked_ability_id"), PersistentDataType.STRING)) n++;
        return n > 1;
    }

    // ---- anti-cheat seams ----

    public void launchGrace() {
        watchdog.launchGrace(player);
    }

    /**
     * Runs {@code body} as a sanctioned synthetic burst: opens the Watchdog ability window for {@code windowMs}
     * and marks the player as dealing synthetic damage (so {@code RpgDamageListener} leaves the amounts alone),
     * runs the body (which deals damage via {@link #hit}), then clears BOTH the guard and the window immediately —
     * essential so a lingering window never exempts the player's real (vanilla) PvP attacks.
     */
    public void abilityBurst(long windowMs, Runnable body) {
        watchdog.openWindow(player, windowMs);
        watchdog.beginSynthetic(player.getUniqueId(), abilityId); // record which ability, for indicator colouring
        try {
            body.run();
        } finally {
            watchdog.endSynthetic(player.getUniqueId());
            watchdog.closeWindow(player);
        }
    }

    /** Deal an exact, ability-authored amount to {@code target} as the player. Call only inside {@link #abilityBurst}. */
    public void hit(LivingEntity target, double amount) {
        target.damage(amount, player);
    }

    // ---- presentation feedback (presentation.md §2) ----

    /** Ability fired: action-bar label + sound + particle burst. */
    public void activated(String abilityName, Sound sound, Particle particle) {
        feedback.activated(player, abilityName, sound, particle);
    }

    /** A lightweight sound-only cue (for high-rate actions where a flash would spam). */
    public void cue(Sound sound, float pitch) {
        feedback.cue(player, sound, pitch);
    }

    /** Ability blocked by cooldown: shows the remaining time (read from the cooldown service) + a denied note. */
    public void onCooldown(String abilityName, String abilityKey) {
        feedback.onCooldown(player, abilityName, cooldowns.remainingMillis(player.getUniqueId(), abilityKey));
    }

    /** Ability did nothing for another reason (no target / PvE-only vs a player). */
    public void denied(String message) {
        feedback.denied(player, message);
    }
}
