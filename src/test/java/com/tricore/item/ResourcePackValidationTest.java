package com.tricore.item;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-JVM, filesystem-based validation of the unified <b>TriCore-Pack</b> resource pack — no MockBukkit, no
 * server. It guarantees the invariant behind the R7 breakage class: <b>a custom item can never ship with an
 * item-model that has no pack asset</b> (which would render as the purple/black missing-model with
 * {@code require-resource-pack} on).
 *
 * <p>It checks, straight off the source pack directory ({@code resourcepack/TriCore-Pack/}):
 * <ol>
 *   <li>{@code pack.mcmeta} sits at the pack root, parses, and declares a {@code pack_format};</li>
 *   <li>no {@code assets/minecraft/} vanilla override sneaks in;</li>
 *   <li>every {@code items/**.json} parses, declares a model, and each {@code tricore:} model it references
 *       exists on disk (a {@code minecraft:} model is a valid vanilla passthrough); no duplicate item-def id;</li>
 *   <li>every {@code models/**.json} parses, each {@code tricore:} texture it references exists; no duplicate id;</li>
 *   <li><b>cross-check (authoritative):</b> {@link CanonItems#registerAll} is run and <em>every</em> def that carries
 *       a non-null {@code tricore:<id>} item-model has a resolvable pack chain (item-def &rarr; model &rarr; texture).
 *       {@code vanillaMat}/rune/stone/vanilla-book defs carry {@code model==null} and are correctly not required;</li>
 *   <li>the ONLY textured families are present: 6 crowns + 6 keys. Everything else renders vanilla (model=null) and
 *       is asserted ABSENT from the pack by {@link #vanillaRenderedFamiliesAreNotInThePack()}.</li>
 * </ol>
 */
class ResourcePackValidationTest {

    private static Path PACK;
    private static Path ASSETS;

    @BeforeAll
    static void locatePack() {
        Path p = Paths.get("resourcepack", "TriCore-Pack");
        if (!Files.isDirectory(p)) {
            // Walk up from the working directory in case tests run from a module subdir.
            Path cur = Paths.get("").toAbsolutePath();
            while (cur != null && !Files.isDirectory(cur.resolve("resourcepack").resolve("TriCore-Pack"))) {
                cur = cur.getParent();
            }
            assertNotNull(cur, "could not locate resourcepack/TriCore-Pack from " + Paths.get("").toAbsolutePath());
            p = cur.resolve("resourcepack").resolve("TriCore-Pack");
        }
        PACK = p;
        ASSETS = PACK.resolve("assets").resolve("tricore");
        assertTrue(Files.isDirectory(ASSETS), "assets/tricore missing under " + PACK);
    }

    // ------------------------------------------------------------------ helpers

    private static String read(Path p) {
        try {
            return Files.readString(p);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static JsonObject parse(Path p) {
        JsonElement el = JsonParser.parseString(read(p)); // throws with the offending file if malformed
        assertTrue(el.isJsonObject(), p + " is not a JSON object");
        return el.getAsJsonObject();
    }

    private static List<Path> walkJson(Path dir) {
        if (!Files.isDirectory(dir)) return List.of();
        try (var s = Files.walk(dir)) {
            return s.filter(f -> f.toString().endsWith(".json")).collect(Collectors.toList());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Collect every {@code "model": "<ref>"} string anywhere inside an item-definition tree. */
    private static void collectModelRefs(JsonElement node, List<String> sink) {
        if (node.isJsonObject()) {
            for (var e : node.getAsJsonObject().entrySet()) {
                if (e.getKey().equals("model") && e.getValue().isJsonPrimitive()) {
                    sink.add(e.getValue().getAsString());
                } else {
                    collectModelRefs(e.getValue(), sink);
                }
            }
        } else if (node.isJsonArray()) {
            node.getAsJsonArray().forEach(e -> collectModelRefs(e, sink));
        }
    }

    /** On-disk path of a {@code tricore:} ref under {@code models/} or {@code textures/}, or null for another namespace. */
    private static Path tricorePath(String ref, String kind) {
        int c = ref.indexOf(':');
        String ns = c < 0 ? "minecraft" : ref.substring(0, c);
        String path = c < 0 ? ref : ref.substring(c + 1);
        if (!ns.equals("tricore")) return null;
        return ASSETS.resolve(kind).resolve(path + (kind.equals("models") ? ".json" : ".png"));
    }

    private static Path itemDef(String id) {
        return ASSETS.resolve("items").resolve(id + ".json");
    }

    /**
     * Assert that item-definition {@code id} exists and its whole chain resolves: its model ref (if {@code tricore:})
     * points at a model file that exists, and that model's {@code tricore:} texture refs point at PNGs that exist.
     * {@code minecraft:} refs are valid vanilla passthroughs and are not checked on disk.
     */
    private static void assertChainResolves(String id) {
        Path def = itemDef(id);
        assertTrue(Files.isRegularFile(def), "item-definition missing: items/" + id + ".json");
        JsonObject obj = parse(def);
        List<String> modelRefs = new ArrayList<>();
        if (obj.has("model")) collectModelRefs(obj.get("model"), modelRefs);
        assertFalse(modelRefs.isEmpty(), "items/" + id + ".json declares no model");
        for (String mr : modelRefs) {
            Path mp = tricorePath(mr, "models");
            if (mp == null) continue; // minecraft: vanilla model
            assertTrue(Files.isRegularFile(mp), "items/" + id + ".json -> missing model " + mr);
            JsonObject model = parse(mp);
            if (model.has("textures")) {
                for (var te : model.getAsJsonObject("textures").entrySet()) {
                    Path tp = tricorePath(te.getValue().getAsString(), "textures");
                    if (tp == null) continue;
                    assertTrue(Files.isRegularFile(tp),
                            "model " + mr + " -> missing texture " + te.getValue().getAsString());
                }
            }
        }
    }

    // ------------------------------------------------------------------ tests

    @Test
    void packMcmetaIsAtRootAndDeclaresAFormat() {
        Path mcmeta = PACK.resolve("pack.mcmeta");
        assertTrue(Files.isRegularFile(mcmeta), "pack.mcmeta must be at the pack root");
        JsonObject pack = parse(mcmeta).getAsJsonObject("pack");
        assertNotNull(pack, "pack.mcmeta has no 'pack' object");
        assertTrue(pack.has("pack_format"), "pack.mcmeta declares no pack_format");
    }

    @Test
    void noVanillaNamespaceOverride() {
        assertFalse(Files.isDirectory(PACK.resolve("assets").resolve("minecraft")),
                "the pack must not override vanilla assets (assets/minecraft/ present)");
    }

    @Test
    void everyItemDefinitionResolvesAndIsUnique() {
        Path itemsDir = ASSETS.resolve("items");
        Set<String> seen = new HashSet<>();
        for (Path p : walkJson(itemsDir)) {
            String id = itemsDir.relativize(p).toString().replace('\\', '/');
            id = id.substring(0, id.length() - ".json".length());
            assertTrue(seen.add(id), "duplicate item-definition id: " + id);
            assertChainResolves(id);
        }
        assertFalse(seen.isEmpty(), "no item definitions found");
    }

    @Test
    void everyModelTextureResolvesAndModelIdsAreUnique() {
        Path modelsDir = ASSETS.resolve("models");
        Set<String> seen = new HashSet<>();
        for (Path p : walkJson(modelsDir)) {
            String id = modelsDir.relativize(p).toString().replace('\\', '/');
            id = id.substring(0, id.length() - ".json".length());
            assertTrue(seen.add(id), "duplicate model id: " + id);
            JsonObject model = parse(p);
            if (model.has("textures")) {
                for (var te : model.getAsJsonObject("textures").entrySet()) {
                    Path tp = tricorePath(te.getValue().getAsString(), "textures");
                    if (tp == null) continue;
                    assertTrue(Files.isRegularFile(tp),
                            "model " + id + " -> missing texture " + te.getValue().getAsString());
                }
            }
        }
    }

    /**
     * The authoritative guarantee: run the real {@link CanonItems} registry (pure data — no Bukkit server) and
     * assert every def that carries a non-null {@code tricore:<id>} item-model resolves to a complete pack chain.
     * If a future edit gives an item a custom model without shipping the asset, this fails before it can ship.
     */
    @Test
    void everyCanonItemsCustomModelHasAResolvablePackChain() {
        CustomItemRegistry reg = new CustomItemRegistry(null); // registry map ops never touch the factory
        CanonItems.registerAll(reg);
        int checked = 0;
        for (CustomItemDef def : reg.all()) {
            String model = def.model();
            if (model == null || model.isBlank()) continue; // vanillaMat -> renders vanilla, no asset required
            assertTrue(model.startsWith("tricore:"), def.id() + " unexpected model namespace: " + model);
            String id = model.substring("tricore:".length());
            assertChainResolves(id);
            checked++;
        }
        // Sanity: after the 2026-09-26 vanilla-appearance pass ONLY the 6 dungeon Keys carry a custom item-model
        // (CanonItems.keyItem). Every other loot def — the 12 materials/boss hearts, 5 class templates, 11 enchant
        // books, 6 utilities, 5 reward chests, 3 tier templates + 3 tier materials — carries model=null and renders as
        // its vanilla base with NO pack dependency. Guards against a stale model assignment sneaking back in.
        assertEquals(6, checked, "only the 6 dungeon keys may carry a custom item-model");
    }

    @Test
    void theTexturedFamiliesArePresentAndResolve() {
        // Owner 2026-09-21: ONLY crowns + keys carry custom textures. Reward chests, the 4 tome icons, and the 3 boss
        // uniques now render as their vanilla base (model=null in CanonItems/CanonTomes/CanonBossUniques) and are
        // deliberately absent from the pack — see theyAreNotInThePack() below.
        for (String c : List.of("gold", "diamond", "netherite", "emerald", "amethyst", "copper")) {
            assertChainResolves("crown_" + c);
            assertTrue(Files.isRegularFile(ASSETS.resolve("equipment").resolve("crown_" + c + ".json")),
                    "crown equipment def missing: crown_" + c);
        }
        for (String k : List.of("key_blank", "key_crypt", "key_infested", "key_ember", "key_sculk", "key_void")) {
            assertChainResolves(k);
        }
    }

    @Test
    void vanillaRenderedFamiliesAreNotInThePack() {
        // These render as their vanilla base (model=null in code) and must NOT ship a pack item-definition (a stale one
        // would be dead weight and could mask a future accidental re-texturing). After the 2026-09-26 vanilla-appearance
        // pass this now includes ALL non-key/non-crown loot: materials, boss hearts, class templates, enchant-upgrade
        // books and utilities lost their tricore:<id> item-model, so the pack must contain ONLY keys + crowns.
        List<String> shouldBeAbsent = List.of(
                "reward_chest_gold", "reward_chest_diamond", "reward_chest_netherite", "reward_chest_bedrock",
                "reward_chest_crystal", "tome/cleave", "tome/sunder", "tome/groundbreaker", "tome/volley",
                "bossunique_gravekeeper", "bossunique_broodmother", "bossunique_emberwarden",
                "bossunique_hollow", "bossunique_voidkeeper",
                // Materials + boss hearts/cores (now model=null — distinct vanilla Materials are their identity).
                "mat_grave_dust", "mat_chitin_fragment", "mat_ember_core", "mat_resonant_shard", "mat_void_fragment",
                "mat_soul_fragment", "mat_brood_venom", "mat_gravekeeper_heart", "mat_broodmother_heart",
                "mat_warlord_core", "mat_hollow_heart", "mat_voidkeeper_core",
                // Class templates (distinct vanilla trim smithing templates).
                "template_warrior", "template_archer", "template_tank", "template_healer", "template_mage",
                // Enchant-upgrade books (vanilla ENCHANTED_BOOK, category-uniform).
                "enchant_upgrade_sharpness_6", "enchant_upgrade_power_6", "enchant_upgrade_protection_5",
                // Utility carriers (distinct vanilla Materials).
                "util_recall_crystal", "util_soulbound_scroll", "util_xp_vessel", "util_repair_kit",
                "util_reroll_token", "util_treasure_map");
        for (String id : shouldBeAbsent) {
            assertFalse(Files.exists(ASSETS.resolve("items").resolve(id + ".json")),
                    "expected NO pack item-definition for now-vanilla " + id);
        }
    }
}
