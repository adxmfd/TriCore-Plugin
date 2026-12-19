package com.tricore.dungeon.world;

import com.tricore.dungeon.def.DungeonDefinition;
import com.tricore.dungeon.def.Marker;
import com.tricore.dungeon.def.RoomTemplate;
import com.tricore.dungeon.def.RoomType;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.block.structure.UsageMode;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.structure.Palette;
import org.bukkit.structure.Structure;
import org.bukkit.structure.StructureManager;
import org.bukkit.util.BlockVector;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Loads and indexes the hand-authored room library from {@code plugins/TriCore/dungeons/<family>/rooms/*.nbt}
 * (each with a thin {@code <room>.yml} sidecar), registering every {@code .nbt} with Bukkit's
 * {@link StructureManager} and parsing its {@code DATA} structure blocks into {@link RoomTemplate.ConnectorSpec}s and
 * {@link RoomTemplate.MarkerSpec}s. Templates are indexed by {@code (family, RoomType)} for the
 * {@link RoomRouteGenerator}. A family with no loadable templates is reported as
 * <b>WAITING-FOR-ROOM-ASSETS</b>; the {@link com.tricore.dungeon.DungeonManager} then falls back to the
 * {@link GreyboxGenerator} for that family (never a crash, never a silent box-substitution claiming authored).
 *
 * <h2>Author workflow</h2>
 * <ol>
 *   <li>Build the room in a creative world, fully enclosed (floor/walls/ceiling).</li>
 *   <li>Place a {@code structure_block} in <b>DATA</b> mode at each spawn/chest/objective/boss/party-spawn cell and
 *       set its metadata to the role token (e.g. {@code spawn:boss}, {@code party:spawn}, {@code chest:reward},
 *       {@code objective:altars}) — the block is stripped at paste, only its position/role survive.</li>
 *   <li>Place a DATA {@code structure_block} in each doorway with metadata {@code connector:<facing>[:class[:size]]}
 *       ({@code facing} = the direction the doorway opens outward: north/south/east/west).</li>
 *   <li>Save the region with a SAVE-mode structure block (fill unused cells with {@code structure_void}), export the
 *       {@code .nbt} (it lands in {@code <world>/generated/<namespace>/structures/<name>.nbt}), and drop it into
 *       {@code plugins/TriCore/dungeons/<family>/rooms/}. Add a sibling {@code <name>.yml} declaring at least
 *       {@code type:} (see the sidecar schema below).</li>
 * </ol>
 *
 * <h2>Sidecar schema ({@code <room>.yml})</h2>
 * <pre>
 * type: combat                      # REQUIRED — a canon RoomType id (entrance/combat/elite/objective/puzzle/
 *                                   #            traversal/treasure/rest/rare/secret/boss)
 * weight: 1.0                       # optional — relative pick weight among templates of the same type (default 1.0)
 * rotations: [none, cw90, cw180, ccw90]  # optional — rotations the router may apply (default: all four)
 * gates: [pre-netherite]            # optional — opaque gate tags (reserved; not yet enforced)
 * </pre>
 */
public final class RoomLibrary {

    /** Per-family readiness, surfaced by {@code /tricore dungeon validate|preview} and the enable log. */
    public enum FamilyStatus {
        /** No loadable {@code .nbt} rooms found — the greybox fallback is used. */
        WAITING_FOR_ROOM_ASSETS,
        /** Rooms exist but do not cover every required {@link RoomType} — still greybox until complete. */
        PARTIAL,
        /** Every required {@link RoomType} has at least one template — authored routing is eligible. */
        READY
    }

    private final JavaPlugin plugin;
    private final File baseDir;
    private final Map<String, Map<RoomType, List<RoomTemplate>>> byFamily = new HashMap<>();
    /** Universal shared rooms (from {@link AuthoredRooms}) usable by EVERY family, merged into the per-family queries. */
    private final Map<RoomType, List<RoomTemplate>> shared = new EnumMap<>(RoomType.class);

    public RoomLibrary(JavaPlugin plugin) {
        this.plugin = plugin;
        this.baseDir = new File(plugin.getDataFolder(), "dungeons");
    }

    // ------------------------------------------------------------------ scanning

    /** (Re)scan the room folders + (re)register every structure. Safe to call on enable and on reload. */
    public void scan() {
        byFamily.clear();
        shared.clear();
        int total = 0;
        // (1) The optional per-family sidecar-authored folders (plugins/TriCore/dungeons/<family>/rooms/*.nbt).
        if (baseDir.isDirectory()) {
            File[] famDirs = baseDir.listFiles(File::isDirectory);
            if (famDirs != null) {
                for (File famDir : famDirs) {
                    String family = famDir.getName().toLowerCase(Locale.ROOT);
                    if ("shared".equals(family)) continue; // reserved — shared rooms come from the authored catalog
                    File roomsDir = new File(famDir, "rooms");
                    if (!roomsDir.isDirectory()) continue;
                    File[] nbts = roomsDir.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".nbt"));
                    if (nbts == null || nbts.length == 0) continue;
                    Map<RoomType, List<RoomTemplate>> byType = new EnumMap<>(RoomType.class);
                    for (File nbt : nbts) {
                        RoomTemplate t = loadTemplate(family, nbt);
                        if (t == null) continue;
                        byType.computeIfAbsent(t.type(), k -> new ArrayList<>()).add(t);
                        total++;
                    }
                    if (!byType.isEmpty()) byFamily.merge(family, byType, (a, b) -> {
                        b.forEach((k, v) -> a.computeIfAbsent(k, x -> new ArrayList<>()).addAll(v));
                        return a;
                    });
                }
            }
        }
        // (2) The owner's structure-block-exported NBTs (world/generated/tricore/structure/*.nbt) with code metadata.
        total += loadAuthoredCatalog();
        plugin.getLogger().info("[Dungeon] room library: loaded " + total + " authored room template(s) across "
                + byFamily.size() + " family(ies) + " + shared.size() + " shared room type(s).");
    }

    /** Diagnostics from the last authored-catalog scan — surfaced by {@code /tricore dungeon validate}. */
    public record ScanReport(String root, int fsNbt, int mapped, int loaded, int rejected,
                             List<String> unmapped, Set<String> loadedBases) {}

    private volatile ScanReport lastReport =
            new ScanReport("(not scanned)", 0, 0, 0, 0, List.of(), Set.of());

    /** The last authored-scan diagnostics (never null). */
    public ScanReport lastScanReport() {
        return lastReport;
    }

    /**
     * Load the owner's hand-authored NBTs listed in {@link AuthoredRooms} from the world structure-export dir(s),
     * attaching the code-supplied connectors/types (the "thin metadata layer around the existing NBT"). Universal rooms
     * go into the {@link #shared} pool; others into their family. Returns the number of {@link RoomTemplate}s built.
     *
     * <p><b>Discovery is robust</b> ({@code same-day} bugfix): the export dir is located by trying many absolute
     * candidate roots — every loaded world's {@code getWorldFolder()}, {@link Bukkit#getWorldContainer()} joined with
     * each world name, the CWD-relative world name, a {@code plugins/TriCore/dungeons/structure[s]} drop-in, and an
     * explicit {@code dungeon.rooms.source-dir} override — each in both the singular {@code …/generated/tricore/structure}
     * and plural {@code …/structures} forms. This survives a {@code getWorldFolder()} that returns a relative/odd path
     * (the observed root cause: it did not resolve to the real world dir, so the old single-source scan found nothing).
     * Every candidate + every found file is logged, and any file with no catalog entry is reported UNMAPPED — never
     * silently ignored.
     */
    private int loadAuthoredCatalog() {
        List<File> roots = candidateRoots();

        // Collect every .nbt across all existing roots (case-insensitive), first-wins by base name so a singular root
        // (added before its plural sibling) wins over a plural duplicate of the same structure.
        Map<String, File> fsByBase = discoverNbts(roots);
        for (File f : fsByBase.values()) plugin.getLogger().info("[Dungeon] Found NBT: " + f.getAbsolutePath());
        String rootSummary = roots.isEmpty() ? "(none found)"
                : roots.get(0).getAbsolutePath() + (roots.size() > 1 ? " (+" + (roots.size() - 1) + " more root(s))" : "");

        // Catalog bases (for the UNMAPPED report).
        Set<String> catalogBases = new java.util.HashSet<>();
        for (AuthoredRooms.Entry e : AuthoredRooms.CATALOG) catalogBases.add(e.base().toLowerCase(Locale.ROOT));
        List<String> unmapped = new ArrayList<>();
        for (String base : fsByBase.keySet()) {
            if (!catalogBases.contains(base)) {
                unmapped.add(base);
                plugin.getLogger().warning("[Dungeon] UNMAPPED NBT: " + base + " (on disk but not in the AuthoredRooms "
                        + "catalog — add a catalog entry to route it).");
            }
        }

        StructureManager sm = Bukkit.getStructureManager();
        Set<String> loadedBases = new java.util.LinkedHashSet<>();
        int built = 0, mapped = 0, loaded = 0, rejected = 0;
        for (AuthoredRooms.Entry e : AuthoredRooms.CATALOG) {
            File nbt = fsByBase.get(e.base().toLowerCase(Locale.ROOT));
            if (nbt == null) continue; // a catalog entry with no on-disk file (e.g. a not-yet-exported room) — not an error
            mapped++;
            Structure st;
            try {
                st = sm.loadStructure(nbt); // reads the file's bytes directly; works for world-exported NBTs
            } catch (IOException | RuntimeException ex) {
                rejected++;
                plugin.getLogger().warning("[Dungeon] REJECTED " + e.base() + " (" + nbt.getAbsolutePath()
                        + "): load failed — " + ex);
                continue;
            }
            String scope = e.shared() ? "shared" : e.family();
            NamespacedKey key = keyFor(scope, e.base());
            try {
                if (sm.getStructure(key) != null) sm.unregisterStructure(key); // reload-safe: replace, never dup-throw
                sm.registerStructure(key, st);
            } catch (RuntimeException ex) {
                rejected++;
                plugin.getLogger().warning("[Dungeon] REJECTED " + e.base() + ": register failed — " + ex);
                continue;
            }
            BlockVector size = st.getSize();
            int sx = size.getBlockX(), sy = size.getBlockY(), sz = size.getBlockZ();
            if (sx <= 0 || sy <= 0 || sz <= 0) {
                rejected++;
                plugin.getLogger().warning("[Dungeon] REJECTED " + e.base() + ": degenerate size " + sx + "x" + sy + "x" + sz);
                continue;
            }
            loaded++;
            loadedBases.add(e.base().toLowerCase(Locale.ROOT));
            for (RoomType type : e.types()) {
                RoomTemplate t = new RoomTemplate(e.base().toLowerCase(Locale.ROOT), scope, type, key, sx, sy, sz,
                        e.connectors(), List.of(), 1.0, EnumSet.allOf(StructureRotation.class), Set.of());
                if (e.shared()) {
                    shared.computeIfAbsent(type, k -> new ArrayList<>()).add(t);
                } else {
                    byFamily.computeIfAbsent(scope, k -> new EnumMap<>(RoomType.class))
                            .computeIfAbsent(type, k -> new ArrayList<>()).add(t);
                }
                built++;
            }
        }
        lastReport = new ScanReport(rootSummary, fsByBase.size(), mapped, loaded, rejected,
                List.copyOf(unmapped), Set.copyOf(loadedBases));
        plugin.getLogger().info("[Dungeon] authored scan: root=" + rootSummary + " · fsNBT=" + fsByBase.size()
                + " · mapped=" + mapped + " · loaded=" + loaded + " · rejected=" + rejected + " · templates=" + built);
        return built;
    }

    /**
     * Every candidate authored-export directory that exists on disk, in priority order. We try MANY absolute forms so
     * discovery survives whatever {@link org.bukkit.World#getWorldFolder()} returns (it may be relative/odd). Each
     * candidate + its existence is logged so the resolved root is always visible.
     */
    private List<File> candidateRoots() {
        LinkedHashSet<File> cands = new LinkedHashSet<>();
        File container = canon(Bukkit.getWorldContainer());
        plugin.getLogger().info("[Dungeon] world container = " + (container == null ? "null" : container.getAbsolutePath()));

        LinkedHashSet<String> worldNames = new LinkedHashSet<>();
        for (World w : Bukkit.getWorlds()) {
            worldNames.add(w.getName());
            File wf = w.getWorldFolder();
            plugin.getLogger().info("[Dungeon] World = " + w.getName() + " · folder = " + (wf == null ? "null" : wf.getAbsolutePath()));
            addStructureDirs(cands, wf);                                    // <worldFolder>/generated/tricore/structure[s]
            if (container != null) addStructureDirs(cands, new File(container, w.getName())); // container/<name>/…
        }
        // Explicit configured source world (default blank → use every loaded world above).
        String cfgWorld = plugin.getConfig().getString("dungeon.rooms.source-world", "");
        if (cfgWorld != null && !cfgWorld.isBlank()) {
            if (container != null) addStructureDirs(cands, new File(container, cfgWorld));
            addStructureDirs(cands, new File(cfgWorld));
        }
        // CWD-relative <name>/generated/tricore/structure[s] — covers a relative getWorldFolder / unexpected CWD.
        for (String name : worldNames) addStructureDirs(cands, new File(name));
        // Plugin data-folder drop-in: exports copied straight into dungeons/structure[s] (no generated/tricore prefix).
        cands.add(canon(new File(baseDir, "structure")));
        cands.add(canon(new File(baseDir, "structures")));
        // Explicit absolute override — last-resort escape hatch (dungeon.rooms.source-dir).
        String override = plugin.getConfig().getString("dungeon.rooms.source-dir", "");
        if (override != null && !override.isBlank()) cands.add(canon(new File(override)));

        List<File> existing = new ArrayList<>();
        for (File d : cands) {
            if (d == null) continue;
            boolean isDir = d.isDirectory();
            plugin.getLogger().info("[Dungeon] Scanning authored root = " + d.getAbsolutePath()
                    + " · exists=" + d.exists() + " · isDirectory=" + isDir);
            if (isDir) existing.add(d);
        }
        return existing;
    }

    /** Adds {@code base/generated/tricore/structure} and {@code …/structures} (canonicalised) to {@code cands}. */
    private void addStructureDirs(LinkedHashSet<File> cands, File base) {
        if (base == null) return;
        cands.add(canon(new File(base, "generated/tricore/structure")));
        cands.add(canon(new File(base, "generated/tricore/structures")));
    }

    /**
     * Pure, Bukkit-free NBT discovery (unit-testable): from ordered {@code roots}, collect every {@code *.nbt} keyed by
     * lower-cased base name, <b>first-wins</b> — so an earlier root (e.g. the singular {@code …/structure}) beats a later
     * one (the plural {@code …/structures}) for the same structure, with no duplicates. Non-existent roots are skipped.
     */
    static Map<String, File> discoverNbts(List<File> roots) {
        Map<String, File> fsByBase = new LinkedHashMap<>();
        for (File root : roots) {
            if (root == null) continue;
            File[] nbts = root.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".nbt"));
            if (nbts == null) continue;
            for (File f : nbts) {
                if (f.isFile()) fsByBase.putIfAbsent(stripNbt(f.getName()), f);
            }
        }
        return fsByBase;
    }

    /** The two candidate authored-export dirs under a world folder: singular {@code structure}, then plural {@code structures}. */
    static List<File> structureDirsUnder(File worldFolder) {
        return List.of(new File(worldFolder, "generated/tricore/structure"),
                new File(worldFolder, "generated/tricore/structures"));
    }

    private static String stripNbt(String name) {
        return name.substring(0, name.length() - ".nbt".length()).toLowerCase(Locale.ROOT);
    }

    /** Canonical (./..- and case-resolved) file for reliable dedup; falls back to absolute on error. */
    private static File canon(File f) {
        if (f == null) return null;
        try {
            return f.getCanonicalFile();
        } catch (IOException e) {
            return f.getAbsoluteFile();
        }
    }

    private RoomTemplate loadTemplate(String family, File nbt) {
        String name = nbt.getName();
        String base = name.substring(0, name.length() - ".nbt".length());
        File sidecar = new File(nbt.getParentFile(), base + ".yml");
        YamlConfiguration yml = sidecar.isFile() ? YamlConfiguration.loadConfiguration(sidecar) : new YamlConfiguration();
        RoomType type = RoomType.fromId(yml.getString("type"));
        if (type == null) {
            plugin.getLogger().warning("[Dungeon] room '" + base + "' (" + family + "): missing/invalid sidecar '"
                    + sidecar.getName() + "' 'type' — skipped. Add a " + base + ".yml with a canon room type.");
            return null;
        }
        double weight = yml.getDouble("weight", 1.0);
        Set<StructureRotation> rotations = parseRotations(yml.getStringList("rotations"));
        Set<String> gates = new LinkedHashSet<>(yml.getStringList("gates"));

        StructureManager sm = Bukkit.getStructureManager();
        Structure st;
        try {
            st = sm.loadStructure(nbt);
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().warning("[Dungeon] failed to load structure '" + name + "' (" + family + "): " + e);
            return null;
        }
        NamespacedKey key = keyFor(family, base);
        try {
            sm.registerStructure(key, st);
        } catch (RuntimeException e) {
            plugin.getLogger().warning("[Dungeon] failed to register structure '" + key + "': " + e);
            return null;
        }

        BlockVector size = st.getSize();
        int sx = size.getBlockX();
        int sy = size.getBlockY();
        int sz = size.getBlockZ();
        if (sx <= 0 || sy <= 0 || sz <= 0) {
            plugin.getLogger().warning("[Dungeon] room '" + base + "' (" + family + "): degenerate size "
                    + sx + "x" + sy + "x" + sz + " — skipped.");
            return null;
        }

        List<RoomTemplate.ConnectorSpec> connectors = new ArrayList<>();
        List<RoomTemplate.MarkerSpec> markers = new ArrayList<>();
        List<Palette> palettes = st.getPalettes();
        if (!palettes.isEmpty()) {
            for (BlockState bs : palettes.get(0).getBlocks()) {
                if (!(bs instanceof org.bukkit.block.Structure sb)) continue;   // only DATA structure blocks carry meta
                if (sb.getUsageMode() != UsageMode.DATA) continue;
                String meta = sb.getMetadata();
                if (meta == null || meta.isBlank()) continue;
                int x = bs.getX();
                int y = bs.getY();
                int z = bs.getZ();
                String lower = meta.trim().toLowerCase(Locale.ROOT);
                if (lower.startsWith("connector")) {
                    RoomTemplate.ConnectorSpec c = parseConnector(lower, x, y, z, family, base);
                    if (c != null) connectors.add(c);
                } else {
                    Optional<Marker.Parsed> parsed = Marker.parse(meta);
                    if (parsed.isPresent()) {
                        markers.add(new RoomTemplate.MarkerSpec(parsed.get().marker(), parsed.get().tag(), x, y, z));
                    } else {
                        plugin.getLogger().warning("[Dungeon] room '" + base + "' (" + family
                                + "): unrecognised DATA marker '" + meta + "' — ignored.");
                    }
                }
            }
        }
        return new RoomTemplate(base.toLowerCase(Locale.ROOT), family, type, key, sx, sy, sz,
                List.copyOf(connectors), List.copyOf(markers), weight, rotations, Set.copyOf(gates));
    }

    private RoomTemplate.ConnectorSpec parseConnector(String lower, int x, int y, int z, String family, String base) {
        String[] parts = lower.split(":");
        BlockFace facing = parts.length > 1 ? faceOf(parts[1]) : null;
        if (facing == null) {
            plugin.getLogger().warning("[Dungeon] room '" + base + "' (" + family + "): connector at " + x + "," + y
                    + "," + z + " has an invalid facing (expected connector:<north|south|east|west>[:class[:size]]) — ignored.");
            return null;
        }
        String connectionClass = parts.length > 2 && !parts[2].isBlank() ? parts[2] : "door";
        String sizeTag = parts.length > 3 ? parts[3] : "";
        return new RoomTemplate.ConnectorSpec(x, y, z, facing, connectionClass, sizeTag);
    }

    private static BlockFace faceOf(String s) {
        return switch (s) {
            case "north" -> BlockFace.NORTH;
            case "south" -> BlockFace.SOUTH;
            case "east" -> BlockFace.EAST;
            case "west" -> BlockFace.WEST;
            default -> null;
        };
    }

    private static Set<StructureRotation> parseRotations(List<String> tokens) {
        if (tokens == null || tokens.isEmpty()) return EnumSet.allOf(StructureRotation.class);
        Set<StructureRotation> out = EnumSet.noneOf(StructureRotation.class);
        for (String raw : tokens) {
            String t = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
            switch (t) {
                case "none", "0" -> out.add(StructureRotation.NONE);
                case "cw90", "clockwise_90", "90" -> out.add(StructureRotation.CLOCKWISE_90);
                case "cw180", "clockwise_180", "180" -> out.add(StructureRotation.CLOCKWISE_180);
                case "ccw90", "counterclockwise_90", "270" -> out.add(StructureRotation.COUNTERCLOCKWISE_90);
                default -> { /* ignore unknown */ }
            }
        }
        return out.isEmpty() ? EnumSet.of(StructureRotation.NONE) : out;
    }

    private NamespacedKey keyFor(String family, String base) {
        String id = ("dungeon_" + family + "_" + base).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "_");
        return new NamespacedKey(plugin, id);
    }

    // ------------------------------------------------------------------ queries

    /** Templates matching {@code (family, type)} — the family's own PLUS the universal shared pool; never null. */
    public List<RoomTemplate> templates(String family, RoomType type) {
        List<RoomTemplate> out = new ArrayList<>();
        Map<RoomType, List<RoomTemplate>> m = byFamily.get(key(family));
        if (m != null) {
            List<RoomTemplate> l = m.get(type);
            if (l != null) out.addAll(l);
        }
        List<RoomTemplate> s = shared.get(type);
        if (s != null) out.addAll(s);
        return out;
    }

    /** Every template loaded for {@code family} (its own + the shared universal rooms). */
    public List<RoomTemplate> allTemplates(String family) {
        List<RoomTemplate> out = new ArrayList<>();
        Map<RoomType, List<RoomTemplate>> m = byFamily.get(key(family));
        if (m != null) for (List<RoomTemplate> l : m.values()) out.addAll(l);
        for (List<RoomTemplate> l : shared.values()) out.addAll(l);
        return out;
    }

    /** The room types this family can route (its own template types PLUS the shared universal types). */
    public Set<RoomType> availableTypes(String family) {
        EnumSet<RoomType> out = EnumSet.noneOf(RoomType.class);
        Map<RoomType, List<RoomTemplate>> m = byFamily.get(key(family));
        if (m != null) out.addAll(m.keySet());
        out.addAll(shared.keySet());
        return out;
    }

    /** Total templates loaded for {@code family}. */
    public int templateCount(String family) {
        return allTemplates(family).size();
    }

    /** True if {@code family} has any loadable authored room at all (its own, or via the shared universal pool). */
    public boolean hasAssets(String family) {
        return byFamily.containsKey(key(family)) || !shared.isEmpty();
    }

    /** Total templates in the shared universal pool (every family draws on these). 0 ⇒ authored routing is impossible
     * for every family — in production ({@link DungeonManager#greyboxAllowed()} false) that means all runs are refused. */
    public int sharedTemplateCount() {
        int n = 0;
        for (List<RoomTemplate> l : shared.values()) n += l.size();
        return n;
    }

    /** True iff {@code family} has ≥1 template for every {@link RoomType} in {@code required}. */
    public boolean isComplete(String family, Set<RoomType> required) {
        if (required == null || required.isEmpty()) return false;
        return availableTypes(family).containsAll(required);
    }

    /** The room types in {@code required} this family is still missing a template for (empty = complete). */
    public Set<RoomType> missingTypes(String family, Set<RoomType> required) {
        Set<RoomType> miss = EnumSet.noneOf(RoomType.class);
        if (required == null) return miss;
        Set<RoomType> have = availableTypes(family);
        for (RoomType t : required) {
            if (!have.contains(t)) miss.add(t);
        }
        return miss;
    }

    /** The family's readiness for {@code required}. */
    public FamilyStatus status(String family, Set<RoomType> required) {
        if (!hasAssets(family)) return FamilyStatus.WAITING_FOR_ROOM_ASSETS;
        return isComplete(family, required) ? FamilyStatus.READY : FamilyStatus.PARTIAL;
    }

    /** The known family folder names (the canon five plus any extra folders present), sorted. */
    public Set<String> families() {
        Set<String> out = new TreeSet<>(DungeonDefinition.ORDER);
        out.addAll(byFamily.keySet());
        return out;
    }

    private static String key(String family) {
        return family == null ? "" : family.toLowerCase(Locale.ROOT);
    }
}
