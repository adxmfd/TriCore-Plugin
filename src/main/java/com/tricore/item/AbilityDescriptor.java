package com.tricore.item;

import java.util.List;

/**
 * The structured description of one item ability, for the rendered lore (presentation.md §1). A weapon supplies
 * these as data; {@link LoreRenderer} turns each into a header (`Ability: Name  ACTIVATION`), the description
 * lines, an optional resource-cost line, and a cooldown line. All numbers in {@code descriptionLines} are the
 * item's <b>actual configured values</b> (Minecraft-scale) — the descriptor is built from the same
 * {@code dungeon.rpg.*} dials the combat code reads, so lore and behaviour never drift.
 *
 * @param name             the ability's display name (TriCore's own — never a copied name)
 * @param activation       how it's triggered (RIGHT CLICK, SNEAK RIGHT CLICK, …)
 * @param descriptionLines MiniMessage lines; embed configured values in the value colour
 * @param resourceLabel    e.g. {@code "Mana Cost"} / {@code "Rage Cost"}; null if the ability costs no resource
 * @param resourceCost     the cost amount (null when {@code resourceLabel} is null)
 * @param cooldownMillis   the cooldown; null/0 renders no cooldown line
 */
public record AbilityDescriptor(
        String name,
        Activation activation,
        List<String> descriptionLines,
        String resourceLabel,
        Double resourceCost,
        Long cooldownMillis
) {

    /** The trigger label shown in yellow bold at the end of an ability header. */
    public enum Activation {
        RIGHT_CLICK("RIGHT CLICK"),
        SNEAK_RIGHT_CLICK("SNEAK RIGHT CLICK"),
        LEFT_CLICK("LEFT CLICK"),
        SNEAK_LEFT_CLICK("SNEAK LEFT CLICK"),
        HOLD_RIGHT_CLICK("HOLD RIGHT CLICK"),
        FULL_DRAW("FULL DRAW"),          // bow tomes: fire on a fully-charged release
        ON_SMASH("ON SMASH"),            // mace tomes: fire on a falling smash attack
        WHILE_BLOCKING("WHILE BLOCKING"),// shield tomes
        ON_THROW("ON THROW"),            // trident tomes
        CROSSBOW_SHOOT("CROSSBOW SHOT"); // crossbow tomes: fire on a released bolt (R5)

        private final String label;

        Activation(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** A cooldown-only ability with no resource cost (the common Phase-2 case). */
    public static AbilityDescriptor of(String name, Activation activation, long cooldownMillis, String... descriptionLines) {
        return new AbilityDescriptor(name, activation, List.of(descriptionLines), null, null, cooldownMillis);
    }
}
