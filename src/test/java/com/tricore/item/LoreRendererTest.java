package com.tricore.item;

import com.tricore.item.stat.ItemStat;
import com.tricore.item.stat.StatBlock;
import com.tricore.rpg.style.WeaponStyle;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link LoreRenderer} post-redesign: the SkyBlock-convention layout is preserved, but the footer is
 * {@code [DUNGEON ]TYPE} (no rarity word/colour). Renders to plain text to assert structure.
 */
class LoreRendererTest {

    private final LoreRenderer renderer = new LoreRenderer();

    private List<String> render(CustomItemDef def) {
        return renderer.render(def).stream()
                .map(c -> PlainTextComponentSerializer.plainText().serialize(c))
                .toList();
    }

    private static boolean anyLine(List<String> lines, String needle) {
        return lines.stream().anyMatch(l -> l.contains(needle));
    }

    private static CustomItemDef def(String id, Material mat, ItemPresentation p) {
        return new CustomItemDef(id, mat, "Name", "tricore:" + id, null, null, null, null, p, null);
    }

    @Test
    void weaponLoreHasStatBlockAbilityCooldownFlavorAndFooter() {
        StatBlock stats = StatBlock.of().with(ItemStat.DAMAGE, 7.0);
        AbilityDescriptor sunder = AbilityDescriptor.of("Sunder Strike",
                AbilityDescriptor.Activation.RIGHT_CLICK, 6000,
                "<gray>Strike the foe you're facing for <red>16 <gray>damage.");
        ItemPresentation p = ItemPresentation.of(stats, List.of(sunder), "Plain and reliable.", "SWORD", false);
        List<String> lines = render(def("weapon_x", Material.NETHERITE_SWORD, p));

        assertTrue(anyLine(lines, "Damage: +7"), "stat block line");
        assertTrue(lines.stream().anyMatch(l -> l.contains("Ability: Sunder Strike") && l.contains("RIGHT CLICK")),
                "ability header carries name + activation label");
        assertTrue(anyLine(lines, "Strike the foe you're facing for 16 damage."), "ability description with value");
        assertTrue(anyLine(lines, "Cooldown: 6s"), "cooldown line");
        assertTrue(anyLine(lines, "Plain and reliable."), "flavor line");
        assertEquals("SWORD", lines.get(lines.size() - 1), "footer is [DUNGEON ]TYPE — no rarity");
    }

    @Test
    void dungeonFlagInsertsTheDungeonQualifier() {
        ItemPresentation p = ItemPresentation.of(StatBlock.empty(), List.of(), null, "TOME", true);
        assertEquals("DUNGEON TOME", render(def("tome_cleave", Material.ENCHANTED_BOOK, p)).stream()
                .reduce((a, b) -> b).orElse(""));
    }

    @Test
    void footerNeverContainsARarityWord() {
        ItemPresentation p = ItemPresentation.of(StatBlock.of().with(ItemStat.DAMAGE, 5.0), List.of(), null,
                "MATERIAL", true);
        for (String line : render(def("mat_grave_dust", Material.GUNPOWDER, p))) {
            for (String rarity : List.of("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC")) {
                assertFalse(line.contains(rarity), "no rarity word may appear in rendered lore: " + line);
            }
        }
    }

    @Test
    void subSecondCooldownRendersDecimalSeconds() {
        AbilityDescriptor volley = AbilityDescriptor.of("Volley",
                AbilityDescriptor.Activation.FULL_DRAW, 750, "<gray>Loose extra arrows.");
        ItemPresentation p = ItemPresentation.of(StatBlock.empty(), List.of(volley), null, "TOME", true);
        assertTrue(anyLine(render(def("tome_volley", Material.ENCHANTED_BOOK, p)), "Cooldown: 0.75s"));
    }

    @Test
    void inertItemRendersOnlyTheFooter() {
        List<String> lines = render(def("mat_grave_dust", Material.GUNPOWDER,
                ItemPresentation.inert("MATERIAL", true)));
        assertEquals(1, lines.size(), "an inert item is just its footer line");
        assertEquals("DUNGEON MATERIAL", lines.get(0));
    }

    @Test
    void weaponIdentityComposesStyleDescriptiveBlockAbilityAndTierStyleFooter() {
        AbilityDescriptor groundbreaker = AbilityDescriptor.of("Groundbreaker",
                AbilityDescriptor.Activation.SNEAK_RIGHT_CLICK, 12000, "<gray>Slam the ground.");
        List<String> lines = renderer.renderWeaponIdentity(WeaponStyle.GREATSWORD, "NETHERITE", List.of(groundbreaker), List.of())
                .stream().map(c -> PlainTextComponentSerializer.plainText().serialize(c)).toList();
        assertEquals("GREATSWORD", lines.get(0), "prominent style label first");
        assertTrue(anyLine(lines, "Heavy Weapon"), "descriptive style headline");
        assertTrue(anyLine(lines, "Slow attacks • Devastating blows"), "descriptive style subline");
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("Ability: Groundbreaker")), "ability header present");
        assertTrue(anyLine(lines, "Cooldown: 12s"), "cooldown line present");
        assertEquals("NETHERITE • GREATSWORD", lines.get(lines.size() - 1), "footer is TIER • STYLE");
        for (String line : lines) {
            for (String rarity : List.of("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC")) {
                assertFalse(line.contains(rarity), "style identity must never read like a rarity: " + line);
            }
        }
    }

    @Test
    void weaponIdentityIsEmptyWhenTrulyNothingIsManaged() {
        // Standard style, no tome, no enchants, no tier word → nothing to render (caller clears the lore).
        assertTrue(renderer.renderWeaponIdentity(WeaponStyle.STANDARD_SWORD, null, null, List.of()).isEmpty(),
                "a plain vanilla weapon carries no TriCore-managed lore");
    }

    @Test
    void weaponIdentityFooterFallsBackToTierWhenOnlyTomedNoStyle() {
        AbilityDescriptor sunder = AbilityDescriptor.of("Sunder",
                AbilityDescriptor.Activation.RIGHT_CLICK, 6000, "<gray>Crush the foe.");
        List<String> lines = renderer.renderWeaponIdentity(null, "DIAMOND", List.of(sunder), List.of()).stream()
                .map(c -> PlainTextComponentSerializer.plainText().serialize(c)).toList();
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("Ability: Sunder")), "ability present");
        assertEquals("DIAMOND", lines.get(lines.size() - 1), "footer is the tier word when there is no style");
    }

    @Test
    void weaponIdentityRendersTheCompactEnchantBlockFromRealEnchants() {
        // The R3 SkyBlock-inspired compact block — the item's REAL enchants, comma-wrapped with roman levels, NOT a
        // per-enchant line, ordered damage-first, composed between the style block and the TIER • STYLE footer.
        List<LoreRenderer.EnchantLine> ench = List.of(
                new LoreRenderer.EnchantLine("sharpness", 7),
                new LoreRenderer.EnchantLine("unbreaking", 5),
                new LoreRenderer.EnchantLine("looting", 4),
                new LoreRenderer.EnchantLine("fire_aspect", 2),
                new LoreRenderer.EnchantLine("mending", 1));
        List<String> lines = renderer.renderWeaponIdentity(WeaponStyle.KATANA, "MASTERWORK", null, ench).stream()
                .map(c -> PlainTextComponentSerializer.plainText().serialize(c)).toList();

        assertEquals("KATANA", lines.get(0), "style label still first");
        assertTrue(anyLine(lines, "Sharpness VII"), "real level rendered as a roman numeral");
        assertTrue(anyLine(lines, "Fire Aspect II"), "underscored name titled + level");
        assertTrue(anyLine(lines, "Mending I"), "single-level enchant still shows its numeral");
        assertTrue(lines.stream().anyMatch(l -> l.contains(", ")), "enchants are comma-joined, not one per line");
        String joined = String.join("\n", lines);
        assertTrue(joined.indexOf("Sharpness") < joined.indexOf("Mending"), "damage enchants order before durability");
        assertEquals("MASTERWORK • KATANA", lines.get(lines.size() - 1), "footer is TIER • STYLE (R3 tier word)");
    }

    @Test
    void enchantBlockWrapsAndNeverPutsEveryEnchantOnItsOwnLine() {
        List<LoreRenderer.EnchantLine> ench = List.of(
                new LoreRenderer.EnchantLine("sharpness", 7),
                new LoreRenderer.EnchantLine("unbreaking", 5),
                new LoreRenderer.EnchantLine("looting", 4),
                new LoreRenderer.EnchantLine("fire_aspect", 2),
                new LoreRenderer.EnchantLine("mending", 1));
        List<String> lines = renderer.enchantBlock(ench).stream()
                .map(c -> PlainTextComponentSerializer.plainText().serialize(c)).toList();
        assertTrue(lines.size() >= 2, "five enchants wrap to more than one line");
        assertTrue(lines.size() < ench.size(), "but NOT one enchant per line");
        for (String l : lines) assertTrue(l.length() <= 40, "each line stays within a readable width: " + l);
    }

    @Test
    void enchantBlockNeverDuplicatesOrFabricates() {
        List<String> lines = renderer.enchantBlock(List.of(new LoreRenderer.EnchantLine("sharpness", 5))).stream()
                .map(c -> PlainTextComponentSerializer.plainText().serialize(c)).toList();
        assertEquals(1, lines.size(), "one real enchant → exactly one rendered line");
        assertEquals("Sharpness V", lines.get(0), "no fabrication, no duplication, real level preserved");
        assertTrue(renderer.enchantBlock(List.of()).isEmpty(), "no enchants → no block (never invented)");
    }

    @Test
    void romanNumeralsAndEnchantDisplayNamesArePureAndCorrect() {
        assertEquals("I", LoreRenderer.roman(1));
        assertEquals("IV", LoreRenderer.roman(4));
        assertEquals("VII", LoreRenderer.roman(7));
        assertEquals("X", LoreRenderer.roman(10));
        assertEquals("Bane of Arthropods", LoreRenderer.enchantDisplayName("bane_of_arthropods"));
        assertEquals("Sweeping Edge", LoreRenderer.enchantDisplayName("sweeping_edge"));
        assertEquals("Sharpness", LoreRenderer.enchantDisplayName("sharpness"));
    }

    @Test
    void tierWordPrefersTierPdcThenMaterialTierElseNull() {
        assertEquals("FORGED", LoreRenderer.tierWord(Material.NETHERITE_SWORD, "forged"), "R3 tier PDC wins");
        assertEquals("NETHERITE", LoreRenderer.tierWord(Material.NETHERITE_SWORD, null));
        assertEquals("DIAMOND", LoreRenderer.tierWord(Material.DIAMOND_SPEAR, null));
        assertEquals("GOLD", LoreRenderer.tierWord(Material.GOLDEN_AXE, null));
        assertEquals("WOOD", LoreRenderer.tierWord(Material.WOODEN_SWORD, null));
        assertNull(LoreRenderer.tierWord(Material.BOW, null), "bows carry no material tier word");
    }
}
