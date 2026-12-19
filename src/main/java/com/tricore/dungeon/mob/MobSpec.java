package com.tricore.dungeon.mob;

import org.bukkit.entity.EntityType;

/**
 * A fully-resolved, ready-to-spawn dungeon-mob blueprint ({@code dungeon-combat} spec Part 1): a {@link DungeonMobType}
 * with its HP and damage already scaled for a specific difficulty + party size (via {@link MobScaling#resolve}), plus
 * the attribute/presentation fields the {@link DungeonMobFactory} applies verbatim. Pure data — no Bukkit spawning.
 * The scaled {@link #hp}/{@link #damage} are the authoritative values a spawned mob and the {@code mobinfo} readout
 * both use.
 *
 * @param type            the catalog entry this was resolved from
 * @param hp              scaled max health
 * @param damage          scaled attack damage
 * @param armor           ARMOR attribute (applied only when {@link #armorKit} is {@link MobArmorKit#NONE})
 * @param armorToughness  ARMOR_TOUGHNESS attribute (always applied)
 * @param speedMult       MOVEMENT_SPEED multiplier
 * @param knockbackResist KNOCKBACK_RESISTANCE (0..1)
 * @param sizeScale       SCALE attribute
 * @param armorKit        visible-armour realisation
 * @param ability         authored special mechanic
 * @param mobClass        NORMAL / ELITE / MINIBOSS
 */
public record MobSpec(
        DungeonMobType type,
        double hp,
        double damage,
        double armor,
        double armorToughness,
        double speedMult,
        double knockbackResist,
        double sizeScale,
        MobArmorKit armorKit,
        MobAbility ability,
        MobClass mobClass) {

    public EntityType entity() {
        return type.entity();
    }

    public String name() {
        return type.displayName();
    }

    public boolean elite() {
        return mobClass == MobClass.ELITE;
    }

    public boolean miniboss() {
        return mobClass == MobClass.MINIBOSS;
    }
}
