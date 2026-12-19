package com.tricore.item;

import com.tricore.item.stat.StatBlock;

import java.util.List;

/**
 * The structured presentation data every custom item declares, from which {@link LoreRenderer} produces the
 * canon SkyBlock-convention lore (presentation.md §1): a stat block, an ordered list of named abilities,
 * optional flavor, and a type label for the footer. Lore is never hand-written — a new item that supplies this
 * record automatically follows the standard.
 *
 * @param stats      the stat block (may be {@link StatBlock#empty()} for inert items)
 * @param abilities  named abilities in display order (empty for inert items)
 * @param flavor     optional italic flavor line (MiniMessage), or null
 * @param typeLabel  the footer item-type word(s), e.g. {@code "LONGSWORD"}, {@code "MATERIAL"}, {@code "KEY"}
 * @param dungeon    true to insert the {@code DUNGEON} qualifier into the footer (dungeon-sourced items)
 */
public record ItemPresentation(
        StatBlock stats,
        List<AbilityDescriptor> abilities,
        String flavor,
        String typeLabel,
        boolean dungeon
) {

    /** Inert item: no stats/abilities, just the type footer (materials/keys/templates/utilities). */
    public static ItemPresentation inert(String typeLabel, boolean dungeon) {
        return new ItemPresentation(StatBlock.empty(), List.of(), null, typeLabel, dungeon);
    }

    /** A weapon/gear presentation with a stat block + abilities. */
    public static ItemPresentation of(StatBlock stats, List<AbilityDescriptor> abilities, String flavor,
                                      String typeLabel, boolean dungeon) {
        return new ItemPresentation(stats == null ? StatBlock.empty() : stats,
                abilities == null ? List.of() : abilities, flavor, typeLabel, dungeon);
    }
}
