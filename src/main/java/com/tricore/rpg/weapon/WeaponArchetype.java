package com.tricore.rpg.weapon;

import java.util.Locale;

/**
 * The fixed vocabulary of weapon archetypes (canon: {@code docs/dungeons/canon/items.md} §A). An archetype is
 * the behaviour lock a weapon's {@code WEAPON_ARCHETYPE} PDC tag names; {@link WeaponInteractionListener}
 * dispatches a right-click to the archetype's {@link WeaponHandler}.
 *
 * <p>All 22 archetypes are enumerated so the vocabulary is stable and complete, even though Phase 2 only ships
 * handlers for {@code shortbow}, {@code longsword}, and {@code greatsword} (the dispatcher + cooldown +
 * sanctioned-window proof). The remaining handlers land with their classes in Phases 9–11.
 *
 * <p>{@link Kind} groups archetypes for cross-cutting rules — e.g. {@code MELEE} weapons get a normalised base
 * swing ({@code RpgDamageListener}), {@code RANGED} fire projectiles, {@code CASTER}s run server-side effects.
 */
public enum WeaponArchetype {

    // Warrior — Rage
    LONGSWORD(Kind.MELEE),
    GREATSWORD(Kind.MELEE),
    DAGGER(Kind.MELEE),
    BATTLEAXE(Kind.MELEE),
    SPEAR(Kind.MELEE),

    // Archer — Focus
    SHORTBOW(Kind.RANGED),
    BOW(Kind.RANGED),
    LONGBOW(Kind.RANGED),
    GREATBOW(Kind.RANGED),
    CROSSBOW(Kind.RANGED),
    QUIVER(Kind.UTILITY),

    // Tank — Fortify
    WARHAMMER(Kind.MELEE),
    TOWER_SHIELD(Kind.UTILITY),
    FLAIL(Kind.MELEE),
    HEAVY_AXE(Kind.MELEE),

    // Healer — Divine
    HEALING_STAFF(Kind.CASTER),
    SCEPTER(Kind.CASTER),
    HOLY_TOME(Kind.CASTER),

    // Mage — Mana
    WAND(Kind.CASTER),
    STAFF(Kind.CASTER),
    SPELLBOOK(Kind.CASTER),
    ORB(Kind.CASTER);

    /** Broad behaviour family, used for cross-cutting combat rules. */
    public enum Kind { MELEE, RANGED, CASTER, UTILITY }

    private final Kind kind;

    WeaponArchetype(Kind kind) {
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    public boolean isMelee() {
        return kind == Kind.MELEE;
    }

    /** The canon id form ({@code lowercase}, e.g. {@code "longsword"}) — matches the PDC value the factory stamps. */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Resolve a stored PDC archetype id (case-insensitive), or null if unknown/absent. */
    public static WeaponArchetype fromId(String id) {
        if (id == null) return null;
        try {
            return WeaponArchetype.valueOf(id.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
