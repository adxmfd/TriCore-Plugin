package com.tricore.rpg.weapon;

import com.tricore.item.CustomItemFactory;
import com.tricore.item.ItemKeys;
import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityContext;
import com.tricore.rpg.ability.AbilityCooldownService;
import com.tricore.rpg.ability.AbilityRegistry;
import com.tricore.rpg.combat.WatchdogBridge;
import com.tricore.rpg.feedback.CombatFeedback;
import com.tricore.rpg.style.WeaponStyle;
import com.tricore.rpg.style.WeaponStyleService;
import com.tricore.rpg.style.WeaponTier;
import com.tricore.rpg.vfx.AbilityVfxService;
import org.bukkit.Material;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The contextual dispatch path for <b>CROSSBOW</b> Tomes (R5) — proof the dispatcher family extends cleanly to a new
 * ranged weapon. It hooks {@link ProjectileLaunchEvent} (the robust, always-fires path per the 26.2 API recon; a
 * dedicated crossbow-release event does not exist), identifies a crossbow bolt by its firing weapon
 * ({@link AbstractArrow#getWeapon()}, falling back to the shooter's held crossbow), and — if that crossbow carries a
 * {@code CROSSBOW_SHOOT} ability's {@code ability_id} PDC — runs the ability. The event is <b>not</b> cancelled: the
 * vanilla bolt still fires and works in PvP; the Tome adds its own (PvE-only) effect on top.
 *
 * <p><b>No recursion:</b> ability-launched projectiles are tagged with {@code ability_id} PDC, so they are skipped
 * here (only the genuine crossbow bolt, which carries none, is processed). MULTISHOT may fire this several times per
 * shot; the ability's own cooldown gate collapses that to a single activation.
 */
public final class CrossbowAbilityListener implements Listener {

    private final JavaPlugin plugin;
    private final CustomItemFactory factory;
    private final ItemKeys keys;
    private final AbilityRegistry abilities;
    private final AbilityCooldownService cooldowns;
    private final WatchdogBridge watchdog;
    private final CombatFeedback feedback;
    private final WeaponStyleService styles;
    private final AbilityVfxService vfx;
    /** Players currently mid-dispatch — a crossbow Tome that launches its own bolts fires nested ProjectileLaunchEvents
     *  synchronously (before the ability can tag them), so this set is the authoritative re-entrancy guard. */
    private final Set<UUID> dispatching = ConcurrentHashMap.newKeySet();

    public CrossbowAbilityListener(JavaPlugin plugin, CustomItemFactory factory, ItemKeys keys, AbilityRegistry abilities,
                                   AbilityCooldownService cooldowns, WatchdogBridge watchdog, CombatFeedback feedback,
                                   WeaponStyleService styles, AbilityVfxService vfx) {
        this.plugin = plugin;
        this.factory = factory;
        this.keys = keys;
        this.abilities = abilities;
        this.cooldowns = cooldowns;
        this.watchdog = watchdog;
        this.feedback = feedback;
        this.styles = styles;
        this.vfx = vfx;
    }

    @EventHandler(ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent event) {
        if (!(event.getEntity() instanceof AbstractArrow arrow)) return;
        // Cheap early-out for a genuinely pre-tagged projectile (also skips a re-processed ability bolt).
        if (arrow.getPersistentDataContainer().has(keys.abilityId, PersistentDataType.STRING)) return;
        if (!(arrow.getShooter() instanceof Player player)) return;
        // AUTHORITATIVE re-entrancy guard: a crossbow Tome launches its OWN bolts, each firing a nested
        // ProjectileLaunchEvent synchronously BEFORE the ability can tag it — so the tag-skip above can't catch them.
        // Skip any launch while we're already dispatching for this player (the ability itself is spawning the bolt).
        if (dispatching.contains(player.getUniqueId())) return;

        ItemStack crossbow = crossbowFor(player, arrow);
        if (crossbow == null) return;
        if (VanillaWeaponCategory.of(crossbow.getType()) != VanillaWeaponCategory.CROSSBOW) return;
        Ability ability = null; // R8: scan both tome slots (+ baked) for the crossbow-shoot ability
        for (String id : factory.dispatchAbilityIds(crossbow)) {
            Ability a = abilities.get(id);
            if (a != null && a.trigger() == Ability.Trigger.CROSSBOW_SHOOT) { ability = a; break; }
        }
        if (ability == null) return;
        if (!rpgActiveInWorld(player.getWorld().getName())) return;

        WeaponStyle style = styles.styleOf(crossbow);
        if (!ability.supportsStyle(style)) return; // incompatible crossbow style — leave the shot fully vanilla

        WeaponTier tier = WeaponTier.fromPdc(factory.itemTier(crossbow)); // R5: per-tier improvement
        AbilityContext ctx = new AbilityContext(plugin, player, crossbow, ability.id(), style, tier, cooldowns, watchdog, feedback, vfx);
        dispatching.add(player.getUniqueId());
        try {
            ability.run(ctx);
        } catch (Throwable t) {
            plugin.getLogger().warning("[RPG] crossbow ability error (" + ability.id() + "): " + t);
        } finally {
            dispatching.remove(player.getUniqueId());
        }
    }

    /** The crossbow that fired {@code arrow}: prefer the projectile's own firing weapon, else the shooter's held crossbow. */
    private ItemStack crossbowFor(Player player, AbstractArrow arrow) {
        ItemStack weapon = null;
        try {
            weapon = arrow.getWeapon();
        } catch (Throwable ignored) {
            // getWeapon absent on an older API — fall back to the held item below.
        }
        if (weapon != null && weapon.getType() == Material.CROSSBOW) return weapon;
        ItemStack main = player.getInventory().getItemInMainHand();
        if (main != null && main.getType() == Material.CROSSBOW) return main;
        ItemStack off = player.getInventory().getItemInOffHand();
        if (off != null && off.getType() == Material.CROSSBOW) return off;
        return null;
    }

    private boolean rpgActiveInWorld(String worldName) {
        if (plugin.getConfig().getBoolean("dungeon.rpg.overworld-pve", true)) return true;
        return worldName.equalsIgnoreCase(plugin.getConfig().getString("dungeon.world", "dungeon"));
    }
}
