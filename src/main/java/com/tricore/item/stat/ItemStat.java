package com.tricore.item.stat;

import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;

import java.util.Locale;

/**
 * A displayable item stat (presentation.md §1). <b>Redesign (2026-09-19):</b> trimmed to <b>Damage</b> plus only
 * <b>vanilla-mapped attributes</b> — the generic RPG stats (Strength, Crit Chance, Crit Damage, Defense-as-a-stat)
 * are <b>removed</b>; power is expressed via real enchants, Tomes, tiers, and Boss Uniques, not a stat sheet.
 *
 * <p>Values are the real <b>Minecraft-scale</b> numbers (spine §3) — {@code +7 Damage} means 7, never 700.
 * Colours: Damage red; Attack Speed yellow; Health / Armor / Armor Toughness green.
 */
public enum ItemStat {

    DAMAGE("Damage", NamedTextColor.RED, false),
    ATTACK_SPEED("Attack Speed", NamedTextColor.YELLOW, false),
    HEALTH("Health", NamedTextColor.GREEN, false),
    ARMOR("Armor", NamedTextColor.GREEN, false),
    ARMOR_TOUGHNESS("Armor Toughness", NamedTextColor.GREEN, false);

    private final String label;
    private final TextColor color;
    private final boolean percent;

    ItemStat(String label, TextColor color, boolean percent) {
        this.label = label;
        this.color = color;
        this.percent = percent;
    }

    public String label() {
        return label;
    }

    public TextColor color() {
        return color;
    }

    public boolean percent() {
        return percent;
    }

    /** The value string for the stat line, e.g. {@code "+7"}, {@code "+1.6"} (signed, trimmed). */
    public String formatValue(double value) {
        String sign = value >= 0 ? "+" : "-";
        double abs = Math.abs(value);
        String num = (abs == Math.floor(abs) && !Double.isInfinite(abs))
                ? Long.toString((long) abs)
                : trimDecimal(abs);
        return sign + num + (percent ? "%" : "");
    }

    private static String trimDecimal(double v) {
        String s = String.format(Locale.ROOT, "%.1f", v);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }
}
