package com.tricore.item;

import com.tricore.item.stat.ItemStat;
import com.tricore.rpg.style.WeaponStyle;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The single renderer that turns an item's structured {@link ItemPresentation} into its lore, in the canon
 * SkyBlock-convention layout (presentation.md §1): stat block → named abilities (activation label, configured
 * values, resource cost, cooldown) → flavor → footer.
 *
 * <p><b>Redesign (2026-09-19):</b> the footer is {@code [TIER ][DUNGEON ]TYPE} in the item's <b>thematic</b>
 * colour ({@link ItemColors}) — there is no rarity word or rarity colour. (Tier is stamped per-item at R3; until
 * then registered items render {@code [DUNGEON ]TYPE}.) {@link #renderTomeLore} appends a clean ability section +
 * a {@code TOME} footer onto an existing (vanilla) item without disturbing its name/enchants/other lore.
 */
public final class LoreRenderer {

    private final MiniMessage mm = MiniMessage.miniMessage();

    /** The Weapon-Style identity colour — a steel tone, deliberately NOT one of the 16 vanilla rarity colours. */
    private static final TextColor STYLE_COLOR = TextColor.color(0xC8D0DA);
    /** Armor Rune accent (R8) — an arcane violet. */
    private static final TextColor RUNE_COLOR = TextColor.color(0xB47CE6);
    /** Armor Stone accent (R8) — a muted teal. */
    private static final TextColor STONE_COLOR = TextColor.color(0x76C7C0);

    /** Render the full lore lines for {@code def} (name is set separately as the display name, not lore). */
    public List<Component> render(CustomItemDef def) {
        List<Component> lore = new ArrayList<>();
        ItemPresentation p = def.presentation() != null ? def.presentation()
                : ItemPresentation.inert(defaultType(def.id()), false);
        boolean any = false;

        // 1. Stat block — one line per stat, in declared order.
        if (!p.stats().isEmpty()) {
            for (Map.Entry<ItemStat, Double> e : p.stats().entries().entrySet()) {
                ItemStat stat = e.getKey();
                lore.add(plain(Component.text(stat.label() + ": ", NamedTextColor.GRAY)
                        .append(Component.text(stat.formatValue(e.getValue()), stat.color()))));
            }
            any = true;
        }

        // 2. Named abilities.
        if (!p.abilities().isEmpty()) {
            for (AbilityDescriptor a : p.abilities()) {
                if (any) lore.add(Component.empty());
                appendAbility(lore, a);
                any = true;
            }
        }

        // 3. Flavor (italic, dark gray) — ONE lore line per <newline>/<br>, never a single line with an embedded '\n'.
        List<Component> flavor = flavorLines(p.flavor());
        if (!flavor.isEmpty()) {
            if (any) lore.add(Component.empty());
            lore.addAll(flavor);
            any = true;
        }

        // 4. Footer — bold, thematically-coloured "[DUNGEON ]TYPE" (no rarity).
        if (any) lore.add(Component.empty());
        lore.add(plain(Component.text(footerText(p.dungeon(), p.typeLabel()),
                ItemColors.forId(def.id(), null)).decorate(TextDecoration.BOLD)));

        return lore;
    }

    /**
     * The complete <b>Weapon Style + Tome identity block</b> (REDESIGN §R2.7 / §R3) for a player's own vanilla weapon —
     * the single TriCore-managed lore section that both {@link com.tricore.rpg.style.WeaponStyleService} and
     * {@link com.tricore.rpg.tome.TomeService} rebuild from PDC so a Style, a Tome, and a tier always compose cleanly
     * into <b>one</b> deterministic, idempotent hierarchy (never two footers, never duplicated/accumulated lore). Layout:
     * <pre>
     *   GREATSWORD                         &lt;- prominent style label (bold steel; never a rarity word/colour)
     *
     *   Heavy Weapon                       &lt;- concise descriptive block (no numeric stat sheet)
     *   Slow attacks • Devastating blows
     *
     *   Sharpness VII, Unbreaking V,       &lt;- COMPACT enchant block (R3): the item's REAL enchants, comma-wrapped,
     *   Looting IV, Fire Aspect II            roman levels — replaces the per-line vanilla tooltip (hidden by the
     *                                         service via ItemFlag.HIDE_ENCHANTS; the renderer never fabricates these)
     *   Ability: Groundbreaker  SNEAK…     &lt;- the Tome, if any
     *   …description… / Cooldown: 12s
     *
     *   MASTERWORK • GREATSWORD            &lt;- footer: "[TIER • ]STYLE" (TIER = FORGED/TEMPERED/MASTERWORK at R3)
     * </pre>
     * The <b>enchant block is derived from the item's real enchantments</b> (passed in as {@link EnchantLine}s) — it is
     * a pure re-presentation, never a stored copy, so it can never drift from, remove, downgrade, duplicate, or
     * fabricate the authoritative enchants. This is the same renderer R4's enhanced enchants (Sharpness VII, …) flow
     * through. The mechanical attributes/enchants stay authoritative; this is presentation only.
     *
     * <p>This method assumes the caller has already decided the item is TriCore-managed (has a non-standard style, a
     * Tome, or a tier); it renders unconditionally except for the fully-empty degenerate case (no style, no tome, no
     * enchants, no tier word), where it returns an empty list so the caller can clear the lore.
     *
     * @param style    the weapon's style (null / standard = no style section)
     * @param tierWord the tier/material footer word (see {@link #tierWord}); null/blank = omit
     * @param tomes    the attached Tomes' ability descriptors (Slot I then II), rendered in order; null/empty = none (R8)
     * @param enchants the item's real enchantments as {@link #enchantLines(Map)}; null/empty = no enchant block
     */
    public List<Component> renderWeaponIdentity(WeaponStyle style, String tierWord, List<AbilityDescriptor> tomes,
                                                List<EnchantLine> enchants) {
        List<Component> lore = new ArrayList<>();
        boolean styled = style != null && !style.isStandard();
        boolean hasTome = tomes != null && tomes.stream().anyMatch(t -> t != null);
        List<Component> enchantLines = enchantBlock(enchants);
        String tw = (tierWord == null || tierWord.isBlank()) ? null : tierWord.toUpperCase(Locale.ROOT);
        if (!styled && !hasTome && enchantLines.isEmpty() && tw == null) return lore; // truly nothing → clear lore

        if (styled) {
            lore.add(plain(Component.text(style.displayName().toUpperCase(Locale.ROOT), STYLE_COLOR)
                    .decorate(TextDecoration.BOLD)));
            if (style.headline() != null) {
                lore.add(Component.empty());
                lore.add(plain(Component.text(style.headline(), NamedTextColor.GRAY)));
                if (style.subline() != null) {
                    lore.add(plain(Component.text(style.subline(), NamedTextColor.DARK_GRAY)));
                }
            }
        }

        if (!enchantLines.isEmpty()) {
            if (!lore.isEmpty()) lore.add(Component.empty());
            lore.addAll(enchantLines);
        }

        if (hasTome) {
            for (AbilityDescriptor tome : tomes) {
                if (tome == null) continue;
                if (!lore.isEmpty()) lore.add(Component.empty());
                appendAbility(lore, tome);
            }
        }

        if (!lore.isEmpty()) lore.add(Component.empty());
        String st = styled ? style.displayName().toUpperCase(Locale.ROOT) : null;
        String footer;
        if (st != null && tw != null) footer = tw + " • " + st;
        else if (st != null) footer = st;
        else if (tw != null) footer = tw;
        else footer = "WEAPON";
        lore.add(plain(Component.text(footer, STYLE_COLOR).decorate(TextDecoration.BOLD)));
        return lore;
    }

    /**
     * The <b>Armor identity block</b> (R8): the managed lore for a tiered and/or socketed armour piece —
     * compact enchant block, then the socketed Rune (with its static threshold hint lines), then the Stone slots,
     * then a {@code [TIER ]ARMOR} footer. The live "Equipped: X/4" synergy state is shown by the Rune HUD (it
     * depends on the whole worn set, which a single item can't know); this block shows what the piece itself carries.
     * Pure re-presentation of PDC + real enchants — never fabricates or mutates them.
     *
     * @param tierWord         the tier footer word (FORGED/TEMPERED/MASTERWORK/NETHERITE), or null
     * @param runeName         the socketed rune's display name, or null if the rune slot is empty
     * @param runeThresholds   static threshold hint lines for the rune (already rendered), or null
     * @param stoneNames       display names of the socketed stones (0–2), or null
     * @param enchants         the piece's real enchantments; null/empty = no enchant block
     */
    public List<Component> renderArmorIdentity(String tierWord, String runeName, List<Component> runeThresholds,
                                               List<String> stoneNames, List<EnchantLine> enchants) {
        List<Component> lore = new ArrayList<>();
        List<Component> enchantLines = enchantBlock(enchants);
        String tw = (tierWord == null || tierWord.isBlank()) ? null : tierWord.toUpperCase(Locale.ROOT);
        boolean hasRune = runeName != null && !runeName.isBlank();
        boolean hasStones = stoneNames != null && !stoneNames.isEmpty();
        if (tw == null && !hasRune && !hasStones && enchantLines.isEmpty()) return lore;

        if (!enchantLines.isEmpty()) lore.addAll(enchantLines);

        if (hasRune) {
            if (!lore.isEmpty()) lore.add(Component.empty());
            lore.add(plain(Component.text("◆ Rune: ", RUNE_COLOR)
                    .append(Component.text(runeName, RUNE_COLOR).decorate(TextDecoration.BOLD))));
            if (runeThresholds != null) for (Component c : runeThresholds) lore.add(plain(c));
        }

        if (hasStones) {
            if (!lore.isEmpty()) lore.add(Component.empty());
            lore.add(plain(Component.text("Stones", NamedTextColor.GRAY)));
            for (String s : stoneNames) {
                lore.add(plain(Component.text("◆ ", STONE_COLOR).append(Component.text(s, STONE_COLOR))));
            }
        }

        if (!lore.isEmpty()) lore.add(Component.empty());
        lore.add(plain(Component.text(tw != null ? tw + " • ARMOR" : "ARMOR", STYLE_COLOR)
                .decorate(TextDecoration.BOLD)));
        return lore;
    }

    /**
     * The <b>Boss Unique identity block</b> (R8): like {@link #renderWeaponIdentity} but the inherent BAKED signature
     * ability renders first (it is not a Tome and occupies no slot), then the two optional Tome abilities, then the
     * trophy's flavor line, and the footer stays the boss brand ("BOSS UNIQUE") rather than a STYLE/TIER footer — so a
     * managed refresh never wipes the signature line, the flavor, or the brand (the mint lore and a refreshed item's
     * lore stay in parity).
     *
     * @param flavor   the trophy's flavor line (MiniMessage), rendered italic before the footer; null/blank = omit
     * @param tierWord the upgrade tier (FORGED/TEMPERED/MASTERWORK) if the trophy has been tier-upgraded, else null —
     *                 shown in the footer as {@code "TIER • BOSS UNIQUE"} so a Masterwork boss unique reads its growth
     */
    public List<Component> renderBossUniqueIdentity(WeaponStyle style, AbilityDescriptor baked,
                                                    List<AbilityDescriptor> tomes, String flavor,
                                                    String tierWord, List<EnchantLine> enchants) {
        List<Component> lore = new ArrayList<>();
        boolean styled = style != null && !style.isStandard();
        List<Component> enchantLines = enchantBlock(enchants);
        if (styled) {
            lore.add(plain(Component.text(style.displayName().toUpperCase(Locale.ROOT), STYLE_COLOR)
                    .decorate(TextDecoration.BOLD)));
            if (style.headline() != null) {
                lore.add(Component.empty());
                lore.add(plain(Component.text(style.headline(), NamedTextColor.GRAY)));
                if (style.subline() != null) {
                    lore.add(plain(Component.text(style.subline(), NamedTextColor.DARK_GRAY)));
                }
            }
        }
        if (!enchantLines.isEmpty()) {
            if (!lore.isEmpty()) lore.add(Component.empty());
            lore.addAll(enchantLines);
        }
        if (baked != null) {
            if (!lore.isEmpty()) lore.add(Component.empty());
            appendAbility(lore, baked);
        }
        if (tomes != null) {
            for (AbilityDescriptor t : tomes) {
                if (t == null) continue;
                if (!lore.isEmpty()) lore.add(Component.empty());
                appendAbility(lore, t);
            }
        }
        List<Component> flavorBlock = flavorLines(flavor);
        if (!flavorBlock.isEmpty()) {
            if (!lore.isEmpty()) lore.add(Component.empty());
            lore.addAll(flavorBlock);
        }
        if (!lore.isEmpty()) lore.add(Component.empty());
        String footer = (tierWord != null && !tierWord.isBlank())
                ? tierWord.toUpperCase(Locale.ROOT) + " • BOSS UNIQUE" : "BOSS UNIQUE";
        lore.add(plain(Component.text(footer, ItemColors.BOSS_UNIQUE).decorate(TextDecoration.BOLD)));
        return lore;
    }

    // =============================================================================================================
    //  Compact enchant block (R3) — a Hypixel-density *presentation* of the item's REAL vanilla/enhanced enchants.
    //  All formatting/ordering is PURE (unit-tested): the input is already-resolved (key, level) pairs, so this can
    //  never touch the authoritative enchants — it only re-renders them.
    // =============================================================================================================

    /** One real enchantment as (registry key value, level) — e.g. {@code ("sharpness", 7)}, {@code ("mending", 1)}. */
    public record EnchantLine(String key, int level) {}

    /** Max characters per rendered enchant line before wrapping to the next (readability, not a hard tooltip width). */
    private static final int MAX_ENCHANT_LINE_CHARS = 34;

    /** Small words that stay lower-case inside a display name (never the first word). */
    private static final Set<String> SMALL_WORDS = Set.of("of", "the", "and");

    /**
     * Display order for the compact block: damage enchants first, then on-hit riders, then utility, then durability —
     * a deterministic, readable ordering. Anything not listed sorts after these (then alphabetically by key).
     */
    private static final List<String> ENCHANT_ORDER = List.of(
            "sharpness", "smite", "bane_of_arthropods", "impaling", "density", "breach", "power", "lunge",
            "fire_aspect", "knockback", "wind_burst", "sweeping_edge", "punch", "flame", "multishot", "piercing",
            "channeling", "looting", "fortune", "luck_of_the_sea", "lure", "quick_charge", "infinity", "loyalty",
            "riptide", "efficiency", "silk_touch", "thorns", "unbreaking", "mending");

    /**
     * Convert an item's real enchant map ({@link org.bukkit.inventory.meta.ItemMeta#getEnchants()}) into the pure
     * {@link EnchantLine} form the renderer consumes. Reads the authoritative enchants; never mutates them.
     */
    public static List<EnchantLine> enchantLines(Map<Enchantment, Integer> enchants) {
        List<EnchantLine> out = new ArrayList<>();
        if (enchants == null) return out;
        for (Map.Entry<Enchantment, Integer> e : enchants.entrySet()) {
            if (e.getKey() == null) continue;
            int level = e.getValue() == null ? 1 : e.getValue();
            out.add(new EnchantLine(e.getKey().getKey().getKey(), level)); // Enchantment → NamespacedKey → value
        }
        return out;
    }

    /**
     * Render the compact enchant block: ordered, {@code "Name <ROMAN>"} entries, comma-joined and greedily wrapped to
     * {@link #MAX_ENCHANT_LINE_CHARS}. Pure + deterministic — the whole point is that this is a re-presentation of the
     * real enchants, so it can never remove/downgrade/duplicate/fabricate them.
     */
    public List<Component> enchantBlock(List<EnchantLine> enchants) {
        if (enchants == null || enchants.isEmpty()) return List.of();
        List<EnchantLine> sorted = new ArrayList<>(enchants);
        sorted.sort(Comparator.comparingInt((EnchantLine e) -> orderOf(e.key())).thenComparing(EnchantLine::key));

        List<String> entries = new ArrayList<>();
        for (EnchantLine e : sorted) entries.add(enchantDisplayName(e.key()) + " " + roman(e.level()));

        List<Component> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String entry : entries) {
            String candidate = line.length() == 0 ? entry : line + ", " + entry;
            if (line.length() > 0 && candidate.length() > MAX_ENCHANT_LINE_CHARS) {
                out.add(plain(Component.text(line.toString(), NamedTextColor.GRAY)));
                line = new StringBuilder(entry);
            } else {
                line = new StringBuilder(candidate);
            }
        }
        if (line.length() > 0) out.add(plain(Component.text(line.toString(), NamedTextColor.GRAY)));
        return out;
    }

    private static int orderOf(String key) {
        int i = ENCHANT_ORDER.indexOf(key);
        return i < 0 ? ENCHANT_ORDER.size() : i;
    }

    /** {@code "bane_of_arthropods"} → {@code "Bane of Arthropods"}, {@code "sweeping_edge"} → {@code "Sweeping Edge"}. */
    public static String enchantDisplayName(String key) {
        if (key == null || key.isBlank()) return "";
        String[] parts = key.split("_");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            String w = parts[i];
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            if (i > 0 && SMALL_WORDS.contains(w)) sb.append(w);
            else sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }

    /** Level → Roman numeral (1 → {@code I}, 7 → {@code VII}); non-positive falls back to the plain number. */
    public static String roman(int level) {
        if (level <= 0) return Integer.toString(level);
        int[] vals = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] syms = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};
        StringBuilder sb = new StringBuilder();
        int n = level;
        for (int i = 0; i < vals.length && n > 0; i++) {
            while (n >= vals[i]) {
                sb.append(syms[i]);
                n -= vals[i];
            }
        }
        return sb.toString();
    }

    /**
     * The footer/tier word for a weapon: the R3 {@code item_tier} PDC ({@code FORGED}/{@code TEMPERED}/…) when set,
     * else the item's material tier derived from its {@link Material} ({@code NETHERITE}/{@code DIAMOND}/{@code
     * COPPER}/…). Returns null for weapons whose material carries no tier prefix (Bow, Crossbow, Mace, Trident,
     * Shield). Pure — unit-tested.
     */
    public static String tierWord(Material material, String tierPdc) {
        if (tierPdc != null && !tierPdc.isBlank()) return tierPdc.toUpperCase(Locale.ROOT);
        if (material == null) return null;
        String n = material.name();
        for (String suffix : new String[]{"_SWORD", "_SPEAR", "_AXE"}) {
            if (n.endsWith(suffix)) {
                String base = n.substring(0, n.length() - suffix.length());
                return switch (base) {
                    case "WOODEN" -> "WOOD";
                    case "GOLDEN" -> "GOLD";
                    default -> base; // STONE, COPPER, IRON, DIAMOND, NETHERITE
                };
            }
        }
        return null;
    }

    /** Append one ability's header + description + optional resource cost + cooldown to {@code lore}. */
    private void appendAbility(List<Component> lore, AbilityDescriptor a) {
        lore.add(plain(Component.text("Ability: ", NamedTextColor.GOLD)
                .append(Component.text(a.name(), NamedTextColor.GOLD))
                .append(Component.text("  "))
                .append(Component.text(a.activation().label(), NamedTextColor.YELLOW)
                        .decorate(TextDecoration.BOLD))));
        for (String line : a.descriptionLines()) {
            lore.add(plain(mm.deserialize(line).colorIfAbsent(NamedTextColor.GRAY)));
        }
        if (a.resourceLabel() != null && a.resourceCost() != null) {
            lore.add(plain(Component.text(a.resourceLabel() + ": ", NamedTextColor.GRAY)
                    .append(Component.text(trim(a.resourceCost()), NamedTextColor.WHITE))));
        }
        if (a.cooldownMillis() != null && a.cooldownMillis() > 0) {
            lore.add(plain(Component.text("Cooldown: ", NamedTextColor.DARK_GRAY)
                    .append(Component.text(seconds(a.cooldownMillis()) + "s", NamedTextColor.WHITE))));
        }
    }

    /**
     * Deserialize a (possibly multi-line) MiniMessage flavor string into <b>one lore line per line</b>, so a
     * {@code <newline>}/{@code <br>} becomes a real separate lore entry rather than a literal {@code '\n'} inside a
     * single component — Minecraft renders such an embedded newline as a missing-glyph box ({@code □}), never as a
     * wrap. Each line is italic dark-gray by default; a line may override the colour with its own leading tag. Empty
     * segments (a blank line authored as {@code <newline><newline>}) render as a blank lore line. Returns an empty
     * list for null/blank flavor.
     */
    private List<Component> flavorLines(String flavor) {
        List<Component> out = new ArrayList<>();
        if (flavor == null || flavor.isBlank()) return out;
        for (String segment : flavor.split("(?i)<newline>|<br>", -1)) {
            out.add(mm.deserialize(segment)
                    .colorIfAbsent(NamedTextColor.DARK_GRAY)
                    .decoration(TextDecoration.ITALIC, true));
        }
        return out;
    }

    private static String footerText(boolean dungeon, String typeLabel) {
        return (dungeon ? "DUNGEON " : "") + (typeLabel == null ? "ITEM" : typeLabel).toUpperCase(Locale.ROOT);
    }

    /** Lore is italic by default in Minecraft — strip it so our formatting is exact. */
    private static Component plain(Component c) {
        return c.decoration(TextDecoration.ITALIC, false);
    }

    /** A trimmed number (integer when whole, else one decimal). */
    private static String trim(double v) {
        return v == Math.floor(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.1f", v);
    }

    /** Cooldown millis → trimmed seconds (750 → "0.75", 6000 → "6"). */
    private static String seconds(long millis) {
        double s = millis / 1000.0;
        if (s == Math.floor(s)) return Long.toString((long) s);
        String str = String.format(Locale.ROOT, "%.2f", s);
        str = str.replaceAll("0+$", "");
        if (str.endsWith(".")) str = str.substring(0, str.length() - 1);
        return str;
    }

    /** Footer type fallback when a def has no presentation (derived from the id prefix). */
    private static String defaultType(String id) {
        if (id == null) return "ITEM";
        if (id.startsWith("weapon_")) return "WEAPON";
        if (id.startsWith("armor_")) return "ARMOR";
        if (id.startsWith("mat_")) return "MATERIAL";
        if (id.startsWith("key_")) return "KEY";
        if (id.startsWith("template_")) return "TEMPLATE";
        if (id.startsWith("util_")) return "UTILITY";
        if (id.startsWith("tome_")) return "TOME";
        if (id.startsWith("bossunique_")) return "BOSS UNIQUE";
        return "ITEM";
    }
}
