package com.tricore.monument.config;

import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.Particle;

import java.util.List;

/**
 * The recipe for one relic item plus its ambient theme. Purely descriptive — turning a definition into an
 * {@link org.bukkit.inventory.ItemStack} is {@link com.tricore.monument.relic.RelicItemFactory}'s job.
 *
 * @param id             stable internal id (config key), e.g. {@code exploration}
 * @param slot           1–12 pedestal slot number (display/ordering only)
 * @param material       vanilla base material (e.g. an armour-trim smithing template)
 * @param nameMini       MiniMessage display name
 * @param loreMini       MiniMessage lore lines
 * @param model          item-model key for a resource pack (e.g. {@code tricore:relic/exploration}); null = vanilla look
 * @param customModelData optional legacy CustomModelData fallback; null = none
 * @param primary        primary ambient particle
 * @param secondary      secondary ambient particle (may be null)
 * @param particleRadius orbit radius (blocks) for ambient particles
 * @param particleAmount particles emitted per ambient pulse
 * @param displayScale   uniform scale for the floating {@link org.bukkit.entity.ItemDisplay}
 * @param beamColor      colour of the persistent beam this relic projects toward the Core
 */
public record RelicDefinition(
        String id,
        int slot,
        Material material,
        String nameMini,
        List<String> loreMini,
        String model,
        Integer customModelData,
        Particle primary,
        Particle secondary,
        double particleRadius,
        int particleAmount,
        float displayScale,
        Color beamColor) {
}
