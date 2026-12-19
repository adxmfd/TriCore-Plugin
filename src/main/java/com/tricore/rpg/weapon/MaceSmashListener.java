package com.tricore.rpg.weapon;

import com.tricore.item.CustomItemFactory;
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
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * The contextual dispatch path for <b>MACE</b> Tomes (REDESIGN §R3) — proof the dispatcher isn't right-click/bow-only:
 * a Tome whose trigger is {@link Ability.Trigger#MACE_SMASH} fires when the held mace lands a genuine vanilla
 * <b>smash attack</b> (detected by {@link DamageType#MACE_SMASH} on the damage source), riding the Mace's native
 * falling-smash mechanic rather than a bolted-on activation. The event is <b>not</b> cancelled — the vanilla smash and
 * its Density/Breach/Wind Burst enchants still land in full; the Tome adds its own (PvE-only) effect on top.
 */
public final class MaceSmashListener implements Listener {

    private final JavaPlugin plugin;
    private final CustomItemFactory factory;
    private final AbilityRegistry abilities;
    private final AbilityCooldownService cooldowns;
    private final WatchdogBridge watchdog;
    private final CombatFeedback feedback;
    private final WeaponStyleService styles;
    private final AbilityVfxService vfx;

    public MaceSmashListener(JavaPlugin plugin, CustomItemFactory factory, AbilityRegistry abilities,
                             AbilityCooldownService cooldowns, WatchdogBridge watchdog, CombatFeedback feedback,
                             WeaponStyleService styles, AbilityVfxService vfx) {
        this.plugin = plugin;
        this.factory = factory;
        this.abilities = abilities;
        this.cooldowns = cooldowns;
        this.watchdog = watchdog;
        this.feedback = feedback;
        this.styles = styles;
        this.vfx = vfx;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSmash(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player player)) return;
        DamageSource source = event.getDamageSource();
        if (source == null || !DamageType.MACE_SMASH.equals(source.getDamageType())) return; // only a real smash

        ItemStack mace = player.getInventory().getItemInMainHand();
        if (VanillaWeaponCategory.of(mace.getType()) != VanillaWeaponCategory.MACE) return;
        Ability ability = null; // R8: scan both tome slots (+ baked) for the mace-smash ability
        for (String id : factory.dispatchAbilityIds(mace)) {
            Ability a = abilities.get(id);
            if (a != null && a.trigger() == Ability.Trigger.MACE_SMASH) { ability = a; break; }
        }
        if (ability == null) return;
        if (!rpgActiveInWorld(player.getWorld().getName())) return;

        WeaponStyle style = styles.styleOf(mace);
        if (!ability.supportsStyle(style)) return; // incompatible mace style — leave the smash fully vanilla

        WeaponTier tier = WeaponTier.fromPdc(factory.itemTier(mace)); // R4: per-tier improvement
        AbilityContext ctx = new AbilityContext(plugin, player, mace, ability.id(), style, tier, cooldowns, watchdog, feedback, vfx);
        try {
            ability.run(ctx);
        } catch (Throwable t) {
            plugin.getLogger().warning("[RPG] mace smash ability error (" + ability.id() + "): " + t);
        }
    }

    private boolean rpgActiveInWorld(String worldName) {
        if (plugin.getConfig().getBoolean("dungeon.rpg.overworld-pve", true)) return true;
        return worldName.equalsIgnoreCase(plugin.getConfig().getString("dungeon.world", "dungeon"));
    }
}
