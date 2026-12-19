package com.tricore.rpg.socket;

import net.kyori.adventure.text.format.TextColor;

/**
 * The five dungeon families an {@link RuneType} belongs to (R8) — one per canon dungeon. Purely thematic: it drives
 * the rune's display grouping and accent colour, and (later) where the rune drops. It has no mechanical effect.
 */
public enum RuneFamily {
    CRYPT("Crypt", TextColor.color(0x9E7BB5)),
    MINES("Infested Mines", TextColor.color(0x8CB56B)),
    BASTION("Ashen Bastion", TextColor.color(0xE0803C)),
    SCULK("Sculk Depths", TextColor.color(0x2FBFB0)),
    END_VAULT("End Vault", TextColor.color(0xB07CE6));

    private final String display;
    private final TextColor color;

    RuneFamily(String display, TextColor color) {
        this.display = display;
        this.color = color;
    }

    public String display() { return display; }
    public TextColor color() { return color; }
}
