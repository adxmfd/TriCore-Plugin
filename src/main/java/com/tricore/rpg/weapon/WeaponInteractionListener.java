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
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * The single click-ability dispatcher (REDESIGN-AUTHORITY §4). It reads the held item's {@code ability_id} PDC —
 * grafted onto a plain vanilla item by a Tome — resolves the {@link Ability}, checks the item's vanilla category is
 * compatible and the trigger matches the sneak state, then runs it. <b>This is the pivot from Phase 2:</b> dispatch
 * routes on {@code ability_id}, not a custom-weapon archetype, so a real Diamond/Netherite sword with a Cleave Tome
 * works exactly like the old custom greatsword did.
 *
 * <p>Two entry events, both required: {@link PlayerInteractEvent} (air/block) and {@link PlayerInteractEntityEvent}
 * (a right-click straight at a mob within ~3 blocks routes here instead). Guards: main hand only; both {@code _AIR}
 * and {@code _BLOCK} (Bedrock/Geyser parity); a genuine block interaction is left to vanilla unless sneaking; and
 * the RPG world gate. The event is cancelled so vanilla use is suppressed. Bow tomes are handled by
 * {@link BowAbilityListener}; only RIGHT_CLICK / SNEAK_RIGHT_CLICK abilities dispatch here.
 */
public final class WeaponInteractionListener implements Listener {

    private final JavaPlugin plugin;
    private final CustomItemFactory factory;
    private final AbilityRegistry abilities;
    private final AbilityCooldownService cooldowns;
    private final WatchdogBridge watchdog;
    private final CombatFeedback feedback;
    private final WeaponStyleService styles;
    private final AbilityVfxService vfx;

    public WeaponInteractionListener(JavaPlugin plugin, CustomItemFactory factory, AbilityRegistry abilities,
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

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        EquipmentSlot hand = event.getHand();
        // Main hand handles everything; the OFF hand dispatches ONLY shields (a shield lives in the off hand, so a
        // main-hand-only gate would make shield Tomes never fire). event.getItem() is the item for THIS hand's event,
        // so a main-hand weapon and an off-hand shield each fire from their own event — no cross-fire / double-fire.
        if (hand != EquipmentSlot.HAND && hand != EquipmentSlot.OFF_HAND) return;
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;
        if (hand == EquipmentSlot.OFF_HAND && (event.getItem() == null
                || VanillaWeaponCategory.of(event.getItem().getType()) != VanillaWeaponCategory.SHIELD)) {
            return;
        }

        Player player = event.getPlayer();
        boolean sneaking = player.isSneaking();
        Ability ability = clickAbilityFor(event.getItem(), player, sneaking);
        if (ability == null) return;

        // Don't hijack a real block interaction (chest/lever) unless sneaking (vanilla "use item, not block").
        if (action == Action.RIGHT_CLICK_BLOCK && !sneaking
                && event.getClickedBlock() != null && event.getClickedBlock().getType().isInteractable()) {
            return;
        }

        ItemStack item = event.getItem();
        WeaponStyle style = styles.styleOf(item);
        if (!ability.supportsStyle(style)) {
            event.setCancelled(true);
            denyStyle(player, ability, style);
            return;
        }
        event.setCancelled(true);
        dispatch(ability, player, item, style);
    }

    @EventHandler
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Player player = event.getPlayer();
        ItemStack item = player.getInventory().getItemInMainHand();
        Ability ability = clickAbilityFor(item, player, player.isSneaking());
        if (ability == null) return;

        WeaponStyle style = styles.styleOf(item);
        if (!ability.supportsStyle(style)) {
            event.setCancelled(true);
            denyStyle(player, ability, style);
            return;
        }
        event.setCancelled(true);
        dispatch(ability, player, item, style);
    }

    /** Clear, non-punishing feedback when a Tome's ability is incompatible with the weapon's current style. */
    private void denyStyle(Player player, Ability ability, WeaponStyle style) {
        String styleName = style == null ? "this weapon" : "a " + style.displayName();
        feedback.denied(player, ability.displayName() + " can't be used with " + styleName + ".");
    }

    /**
     * Resolve the click ability to fire from the held item for the given sneak state (R8 two-slot): scan the item's
     * dispatch abilities (baked mechanic, Tome Slot I, Tome Slot II) and return the first whose trigger +
     * sneak-state + vanilla category all match. A weapon may legitimately carry both a RIGHT_CLICK and a
     * SNEAK_RIGHT_CLICK ability (different triggers) — the sneak state picks between them; the apply-time
     * trigger-collision rule guarantees at most one ability matches a given event. Gated on world.
     */
    private Ability clickAbilityFor(ItemStack item, Player player, boolean sneaking) {
        if (item == null || item.getType().isAir()) return null;
        if (!rpgActiveInWorld(player.getWorld().getName())) return null;
        // The item must be a vanilla category (also stops a tome BOOK itself from firing).
        VanillaWeaponCategory cat = VanillaWeaponCategory.of(item.getType());
        if (cat == null) return null;
        for (String id : factory.dispatchAbilityIds(item)) {
            Ability ability = abilities.get(id);
            if (ability == null) continue;
            // Bow/mace/crossbow abilities fire on their own events, not on click.
            if (ability.trigger() != Ability.Trigger.RIGHT_CLICK
                    && ability.trigger() != Ability.Trigger.SNEAK_RIGHT_CLICK) continue;
            if (!ability.categories().contains(cat)) continue;
            if (!matchesTrigger(ability, sneaking)) continue;
            return ability;
        }
        return null;
    }

    private static boolean matchesTrigger(Ability a, boolean sneaking) {
        return switch (a.trigger()) {
            case RIGHT_CLICK -> !sneaking;
            case SNEAK_RIGHT_CLICK -> sneaking;
            default -> false;
        };
    }

    private void dispatch(Ability ability, Player player, ItemStack item, WeaponStyle style) {
        WeaponTier tier = WeaponTier.fromPdc(factory.itemTier(item)); // R4: the ability applies its own per-tier improvement
        AbilityContext ctx = new AbilityContext(plugin, player, item, ability.id(), style, tier, cooldowns, watchdog, feedback, vfx);
        try {
            ability.run(ctx);
        } catch (Throwable t) {
            plugin.getLogger().warning("[RPG] ability error (" + ability.id() + "): " + t);
        }
    }

    /** RPG abilities act in overworld PvE by default (Lock #2); {@code overworld-pve:false} restricts to the dungeon world. */
    private boolean rpgActiveInWorld(String worldName) {
        if (plugin.getConfig().getBoolean("dungeon.rpg.overworld-pve", true)) return true;
        return worldName.equalsIgnoreCase(plugin.getConfig().getString("dungeon.world", "dungeon"));
    }
}
