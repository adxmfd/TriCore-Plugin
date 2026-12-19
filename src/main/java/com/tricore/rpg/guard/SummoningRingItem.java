package com.tricore.rpg.guard;

import com.tricore.item.CustomItemDef;
import com.tricore.item.CustomItemRegistry;
import com.tricore.item.ItemPresentation;
import com.tricore.item.stat.StatBlock;
import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.List;

/**
 * The <b>Summoning Ring</b> Boss Unique def (canon {@code docs/dungeons/boss-uniques.md} §3.6/§8) — the sixth Boss
 * Unique, earned from the Crypt's secret Summoner boss. It is a {@code RING/ARTIFACT}: Minecraft has no ring slot,
 * so it is simply <b>carried</b>. Its Soul Guard mechanic is <b>passive</b> (owner 2026-09-26): while the Ring is
 * carried, {@link GuardManager} auto-maintains the owner's Soul Guards (Zombies) at their side — no activation.
 *
 * <p><b>Deliberately NOT a weapon and NOT ability-dispatched.</b> Its base {@link Material} is an inert
 * {@link Material#NAUTILUS_SHELL} (a ring-like spiral, spectral-aqua theme) so it can never collide with the weapon
 * dispatchers ({@code VanillaWeaponCategory} rejects it), and its {@code abilityId} field is {@code null} so the
 * {@code ability_id}-keyed weapon listeners never touch it. Identity is <b>PDC</b> ({@code item_id ==}
 * {@link #ID}) — pack-independent, Bedrock/Geyser-safe. Name colour is the boss theme spectral-aqua {@code #8FE0FF}
 * (derived automatically from the {@code bossunique_} id prefix by {@code ItemColors}); no rarity, glint opt-in.
 */
public final class SummoningRingItem {

    /** Canon id ({@code boss-uniques.md} §3 roster). Identity is this PDC value, never the name/model. */
    public static final String ID = "bossunique_summoning_ring";

    private SummoningRingItem() {}

    /**
     * Build the def. The mechanic is <b>passive</b> (owner 2026-09-26): while the Ring is carried, {@link GuardManager}
     * auto-maintains {@code count} Soul Guards (Zombies) at the owner's side; a fallen guard's slot refills on a delay.
     * The count is read from config so the lore can never drift from the behaviour, and describes the real entity
     * (Zombies). The description lives in the flavor block (the Ring is not activated, so there's no activation line).
     */
    public static CustomItemDef def(FileConfiguration config) {
        int count = config == null ? 3 : config.getInt("dungeon.rpg.soul_guard.count", 3);
        count = Math.max(1, Math.min(3, count)); // GuardManager hard-caps the maintained set at 3

        // Multi-line flavor (MiniMessage <newline>): the PASSIVE auto-maintained set + the real entity (Zombies).
        String flavor = "<gray>While carried, it raises <white>" + count + "<gray> Soul Guards"
                + "<newline><gray>(Zombies) that stand at your side: they"
                + "<newline><gray>strike the foes you strike and defend you"
                + "<newline><gray>from hostile mobs. A fallen guard soon rises anew."
                + "<newline><dark_gray>They never harm players."
                + "<newline>"
                + "<newline><dark_gray>Torn from the Summoner's Sanctum,"
                + "<newline><dark_gray>the dead answer its call.";

        ItemPresentation pres = ItemPresentation.of(
                StatBlock.empty(), List.of(), flavor, "BOSS UNIQUE", true);

        // model = null: keep the vanilla Nautilus Shell texture (no resource-pack dependency); glint = true.
        return new CustomItemDef(ID, Material.NAUTILUS_SHELL, "Summoning Ring",
                null, null, null, null, Boolean.TRUE, pres, null);
    }

    /** Register (or replace) the Summoning Ring def into {@code registry}. Idempotent. */
    public static void register(CustomItemRegistry registry, FileConfiguration config) {
        registry.register(def(config));
    }
}
