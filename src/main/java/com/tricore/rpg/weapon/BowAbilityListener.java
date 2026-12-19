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
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * The contextual (non-right-click) dispatch path for <b>BOW</b> tomes — proof the dispatcher isn't sword-only. On a
 * <b>fully-charged</b> release ({@link EntityShootBowEvent#getForce()} ≈ 1.0) of a bow carrying a
 * {@code BOW_FULL_DRAW} ability's {@code ability_id} PDC, it runs the ability. The event is <b>not</b> cancelled —
 * the vanilla arrow still fires and works in PvP; the ability adds its own (PvE-only) effect. Respects the vanilla
 * draw control rather than fighting it.
 */
public final class BowAbilityListener implements Listener {

    private final JavaPlugin plugin;
    private final CustomItemFactory factory;
    private final AbilityRegistry abilities;
    private final AbilityCooldownService cooldowns;
    private final WatchdogBridge watchdog;
    private final CombatFeedback feedback;
    private final WeaponStyleService styles;
    private final AbilityVfxService vfx;

    public BowAbilityListener(JavaPlugin plugin, CustomItemFactory factory, AbilityRegistry abilities,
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

    @EventHandler(ignoreCancelled = true)
    public void onShoot(EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        ItemStack bow = event.getBow();
        if (bow == null) return;

        if (VanillaWeaponCategory.of(bow.getType()) != VanillaWeaponCategory.BOW) return;
        Ability ability = null; // R8: scan both tome slots (+ baked) for the bow's full-draw ability
        for (String id : factory.dispatchAbilityIds(bow)) {
            Ability a = abilities.get(id);
            if (a != null && a.trigger() == Ability.Trigger.BOW_FULL_DRAW) { ability = a; break; }
        }
        if (ability == null) return;
        if (!rpgActiveInWorld(player.getWorld().getName())) return;
        if (event.getForce() < 0.9f) return; // only a fully-drawn release triggers the tome

        WeaponStyle style = styles.styleOf(bow);
        if (!ability.supportsStyle(style)) return; // incompatible bow style — leave the shot fully vanilla

        WeaponTier tier = WeaponTier.fromPdc(factory.itemTier(bow)); // R4: per-tier improvement
        AbilityContext ctx = new AbilityContext(plugin, player, bow, ability.id(), style, tier, cooldowns, watchdog, feedback, vfx);
        try {
            ability.run(ctx);
        } catch (Throwable t) {
            plugin.getLogger().warning("[RPG] bow ability error (" + ability.id() + "): " + t);
        }
    }

    private boolean rpgActiveInWorld(String worldName) {
        if (plugin.getConfig().getBoolean("dungeon.rpg.overworld-pve", true)) return true;
        return worldName.equalsIgnoreCase(plugin.getConfig().getString("dungeon.world", "dungeon"));
    }
}
