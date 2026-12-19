package com.tricore.rpg.combat;

import com.tricore.item.ItemKeys;
import com.tricore.rpg.ability.Ability;
import com.tricore.rpg.ability.AbilityRegistry;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * Normalises <b>RPG ability projectiles</b> to their canon per-shot damage at {@link EventPriority#HIGH}, so the
 * number is final before HealthIndicator / Watchdog read it at {@code MONITOR}, and enforces PvE-only ability
 * arrows.
 *
 * <p><b>Redesign (2026-09-19):</b> there is no more custom-melee base-swing normalisation — a tome'd item is a
 * <i>vanilla</i> weapon whose base swing is already Minecraft-scale, so left-clicks are pure vanilla (and work in
 * PvP untouched). Only tome-launched arrows (tagged with {@code ability_id} PDC — e.g. Volley's extra arrows) are
 * handled here: their damage is set from config, and a <b>PvE-only</b> ability's arrow is made inert vs players.
 */
public final class RpgDamageListener implements Listener {

    private final JavaPlugin plugin;
    private final ItemKeys keys;
    private final AbilityRegistry abilities;

    public RpgDamageListener(JavaPlugin plugin, ItemKeys keys, AbilityRegistry abilities) {
        this.plugin = plugin;
        this.keys = keys;
        this.abilities = abilities;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!rpgActiveInWorld(event.getEntity().getWorld().getName())) return;
        Entity damager = event.getDamager();
        if (!(damager instanceof Projectile proj)) return;

        String abilityId = proj.getPersistentDataContainer().get(keys.abilityId, PersistentDataType.STRING);
        if (abilityId == null) return; // not an RPG ability arrow — leave vanilla arrows alone (they work in PvP)

        Ability ability = abilities.get(abilityId);
        // A PvE-only ability's arrow (e.g. Volley's extras) is inert vs players (spine §5 — the effect never
        // touches a player; the player's own vanilla base shot is unaffected).
        if (ability != null && ability.pveOnly() && event.getEntity() instanceof Player) {
            event.setCancelled(true);
            return;
        }
        // Volley Masterwork "Mark" (R4): a marked arrow tags a struck mob with Glowing (party utility — NO damage amp).
        if (event.getEntity() instanceof LivingEntity mob
                && proj.getPersistentDataContainer().has(keys.data("volley_mark"), PersistentDataType.BYTE)) {
            mob.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 60, 0, false, true));
        }
        // Venom (R5): a tagged RPG ability arrow (venom_ticks INTEGER) stacks Poison on a struck mob — the shared
        // on-hit DoT primitive the Archer venom Tomes ride. PvE-only (this runs only after the pveOnly player-cancel
        // above, so it never touches players); amplifier stacks up to 3, duration refreshes per hit.
        if (event.getEntity() instanceof LivingEntity venomMob) {
            Integer venomTicks = proj.getPersistentDataContainer().get(keys.data("venom_ticks"), PersistentDataType.INTEGER);
            if (venomTicks != null && venomTicks > 0) {
                PotionEffect cur = venomMob.getPotionEffect(PotionEffectType.POISON);
                int amp = cur == null ? 0 : Math.min(cur.getAmplifier() + 1, 3);
                venomMob.addPotionEffect(new PotionEffect(PotionEffectType.POISON, venomTicks, amp, false, true));
            }
        }
        // Authoritative on-hit damage: a per-arrow "arrow_damage" DOUBLE override (set by abilities whose tier scales
        // the shot, e.g. Siege Bolt Tempered) wins; otherwise the ability's configured arrow-damage. Always clamped to
        // the spine §3 hard per-hit ceiling (≤18) so a misconfigured value can't exceed it.
        Double dmgOverride = proj.getPersistentDataContainer().get(keys.data("arrow_damage"), PersistentDataType.DOUBLE);
        double base = dmgOverride != null ? dmgOverride
                : plugin.getConfig().getDouble("dungeon.rpg." + abilityId + ".arrow-damage", 6.0);
        event.setDamage(Math.min(18.0, base));
    }

    private boolean rpgActiveInWorld(String worldName) {
        if (plugin.getConfig().getBoolean("dungeon.rpg.overworld-pve", true)) return true;
        return worldName.equalsIgnoreCase(plugin.getConfig().getString("dungeon.world", "dungeon"));
    }
}
