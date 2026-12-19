package com.tricore.dungeon.def;

import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A dungeon's identity + room-mix + boss ({@code canon/dungeons.md} §1). The five canon dungeons have
 * {@link #defaultFor(String)} builtins (pure — usable in tests and as the fallback when no {@code dungeons/<id>.yml}
 * ships); {@link #load(String, ConfigurationSection)} overlays a per-dungeon config file (P5 content tuning). Loot
 * tables + RNG-meter targets are consumed from config in P6 and are not modelled here yet.
 *
 * @param id               dungeon id ({@code crypt}…{@code vault})
 * @param name             display name
 * @param tier             progression stage 1–5
 * @param keyId            the {@code key_*} required to enter
 * @param featuredClass    the loot-favoured class (biasing only — every class template drops everywhere)
 * @param runLengthMinutes target run length
 * @param commonMaterials  bulk material ids (guaranteed drops)
 * @param eliteMaterials   elite/boss material ids
 * @param boss             the terminal boss spec
 * @param roomPlan         the room-mix plan
 */
public record DungeonDefinition(
        String id,
        String name,
        int tier,
        String keyId,
        String featuredClass,
        int runLengthMinutes,
        List<String> commonMaterials,
        List<String> eliteMaterials,
        BossSpec boss,
        RoomPlan roomPlan) {

    /** The fixed dungeon order (progression spine). */
    public static final List<String> ORDER = List.of("crypt", "mines", "bastion", "catacombs", "vault");

    // ------------------------------------------------------------------ builtins

    /** The canon builtin for {@code id} ({@code canon/dungeons.md} §1), or null if it is not a canon dungeon. */
    public static DungeonDefinition defaultFor(String id) {
        if (id == null) return null;
        return switch (id.toLowerCase(Locale.ROOT)) {
            case "crypt" -> new DungeonDefinition("crypt", "The Crypt", 1, "key_crypt", "warrior", 18,
                    List.of("mat_grave_dust"), List.of("mat_soul_fragment"),
                    new BossSpec("crypt_gravekeeper", "The Gravekeeper", 350, 0.5,
                            "bossunique_gravekeeper", "tome_gravekeeper"),
                    plan(12, 15));
            case "mines" -> new DungeonDefinition("mines", "Infested Mines", 2, "key_infested", "archer", 20,
                    List.of("mat_chitin_fragment"), List.of("mat_brood_venom"),
                    new BossSpec("mines_broodmother", "The Broodmother", 350, 0.5,
                            "bossunique_broodmother", "tome_broodmother"),
                    plan(14, 18));
            case "bastion" -> new DungeonDefinition("bastion", "The Bastion", 3, "key_ember", "tank", 21,
                    List.of("mat_ember_core"), List.of("mat_infernal_steel"),
                    // Owner canon: the bastion boss presents as "Emberwarden" (was "The Ashen Warlord"). The internal id
                    // (bastion_warlord) + reward-payload ids (tome_warlord / mat_warlord_core) are unchanged for save/config
                    // compatibility; only the display name changes, so the boss and its already-Emberwarden trophy agree.
                    new BossSpec("bastion_warlord", "Emberwarden", 350, 0.5,
                            "bossunique_emberwarden", "tome_warlord"),
                    plan(12, 16));
            case "catacombs" -> new DungeonDefinition("catacombs", "Sculk Catacombs", 4, "key_sculk", "healer", 22,
                    List.of("mat_resonant_shard"), List.of("mat_hollow_essence"),
                    new BossSpec("catacombs_hollow", "The Hollow", 350, 0.5, "bossunique_hollow", null),
                    plan(14, 18));
            case "vault" -> new DungeonDefinition("vault", "End Vault", 5, "key_void", "mage", 22,
                    List.of("mat_void_fragment"), List.of("mat_astral_crystal"),
                    new BossSpec("vault_voidkeeper", "The Voidkeeper", 350, 0.5, "bossunique_voidkeeper", null),
                    plan(15, 20));
            default -> null;
        };
    }

    /** The canon room-mix backbone ({@code canon/dungeons.md} §2). Elite/rest/rare are difficulty-driven (not here). */
    private static RoomPlan plan(int min, int max) {
        Map<RoomType, RoomPlan.Quota> q = new EnumMap<>(RoomType.class);
        q.put(RoomType.COMBAT, new RoomPlan.Quota(5, 8, 10.0));
        q.put(RoomType.OBJECTIVE, new RoomPlan.Quota(1, 2, 3.0));
        q.put(RoomType.PUZZLE, new RoomPlan.Quota(0, 1, 2.0));
        q.put(RoomType.TRAVERSAL, new RoomPlan.Quota(1, 2, 3.0));
        q.put(RoomType.TREASURE, new RoomPlan.Quota(1, 1, 1.0));
        return new RoomPlan(min, max, q);
    }

    // ------------------------------------------------------------------ config overlay

    /**
     * Load a definition from {@code dungeons/<id>.yml}, falling back field-by-field to {@link #defaultFor(String)}.
     * The room plan is taken from config only if a {@code rooms} block is present; otherwise the builtin plan is
     * kept (full room-plan authoring in config lands with the P5 content pass).
     */
    public static DungeonDefinition load(String id, ConfigurationSection s) {
        DungeonDefinition d = defaultFor(id);
        if (s == null) return d;
        String name = s.getString("name", d != null ? d.name() : id);
        int tier = s.getInt("tier", d != null ? d.tier() : 1);
        String keyId = s.getString("key", d != null ? d.keyId() : "key_" + id);
        String featured = s.getString("featured-class", d != null ? d.featuredClass() : "warrior");
        int runLen = s.getInt("run-length-minutes", d != null ? d.runLengthMinutes() : 18);
        List<String> common = s.isList("materials.common") ? s.getStringList("materials.common")
                : (d != null ? d.commonMaterials() : List.of());
        List<String> elite = s.isList("materials.elite") ? s.getStringList("materials.elite")
                : (d != null ? d.eliteMaterials() : List.of());
        BossSpec boss = loadBoss(s.getConfigurationSection("boss"), d != null ? d.boss() : null);
        RoomPlan rp = d != null ? d.roomPlan() : plan(12, 15);
        return new DungeonDefinition(id, name, tier, keyId, featured, runLen, common, elite, boss, rp);
    }

    private static BossSpec loadBoss(ConfigurationSection s, BossSpec def) {
        if (s == null) return def;
        return new BossSpec(
                s.getString("id", def != null ? def.id() : null),
                s.getString("display-name", def != null ? def.displayName() : "Boss"),
                s.getDouble("base-solo-hp", def != null ? def.baseSoloHp() : 350),
                s.getDouble("per-participant", def != null ? def.perParticipant() : 0.5),
                s.getString("boss-unique", def != null ? def.bossUniqueId() : null),
                s.getString("signature-tome", def != null ? def.signatureTomeId() : null));
    }

    /** The canon dungeon ids in fixed order, each with its builtin definition. */
    public static List<DungeonDefinition> allDefaults() {
        List<DungeonDefinition> out = new ArrayList<>();
        for (String id : ORDER) out.add(defaultFor(id));
        return out;
    }
}
