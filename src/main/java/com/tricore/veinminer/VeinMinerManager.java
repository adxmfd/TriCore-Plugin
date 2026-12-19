package com.tricore.veinminer;

import com.tricore.util.BreakGuard;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The behaviour behind the {@code tricore:vein_miner} enchantment (defined by the bundled datapack, which
 * this manager auto-installs to {@code world/datapacks/}). The enchantment goes only on pickaxes. When a
 * pickaxe carrying it breaks a block:
 * <ul>
 *   <li>an <b>ore</b> → the whole connected vein of that ore type is broken (flood-fill, capped);</li>
 *   <li>anything else → a square <b>area</b> (hammer/excavator style) around the mined block is broken.</li>
 * </ul>
 *
 * <p>Extra blocks are broken with {@link Player#breakBlock(Block)} so drops, durability, stats, and
 * <em>protection</em> (WorldGuard etc. can still veto each one) are all handled exactly as a normal mine.
 * A shared {@link BreakGuard} is raised for the duration so TriCore's own Watchdog nuker check and X-ray
 * alert ignore these synthetic breaks. Everything runs on the main thread.
 */
public final class VeinMinerManager {

    /** The datapack enchantment key. Must match datapack/data/tricore/enchantment/vein_miner.json. */
    public static final NamespacedKey KEY = new NamespacedKey("tricore", "vein_miner");

    /** Set on a player's persistent data (survives relogs) when they've toggled VeinMiner OFF for themselves. */
    private final NamespacedKey disabledKey;

    /** Ores are every material whose id ends in {@code _ORE}, plus ancient debris. Computed once. */
    private static final Set<Material> ORES = buildOreSet();

    private final JavaPlugin plugin;
    private final BreakGuard breakGuard;

    private volatile Enchantment cachedEnchant; // resolved lazily from the registry (null until datapack loads)
    private volatile Tag<Material> pickaxeMineable;

    // --- config snapshot (volatile: written by reload() on the main thread) ---
    private volatile boolean enabled;
    private volatile boolean veinEnabled;
    private volatile int veinMax;
    private volatile boolean areaEnabled;
    private volatile int areaSize;
    private volatile boolean toolAppropriateOnly;
    private volatile boolean requireSneak;
    private volatile boolean ignoreCreative;
    private volatile boolean allowToggle;
    private volatile boolean lootEnabled;
    private volatile double lootChance;
    private volatile boolean lootOverworldOnly;
    private volatile boolean tableEnabled;
    private volatile double tableChance;
    private volatile boolean villagerEnabled;
    private volatile double villagerChance;
    private volatile int villagerMinEmeralds;
    private volatile int villagerMaxEmeralds;
    private volatile int villagerMaxUses;

    public VeinMinerManager(JavaPlugin plugin, BreakGuard breakGuard) {
        this.plugin = plugin;
        this.breakGuard = breakGuard;
        this.disabledKey = new NamespacedKey(plugin, "veinminer_disabled");
        reload();
    }

    public void reload() {
        var c = plugin.getConfig();
        enabled = c.getBoolean("veinminer.enabled", true);
        veinEnabled = c.getBoolean("veinminer.vein.enabled", true);
        veinMax = Math.max(1, c.getInt("veinminer.vein.max-blocks", 128));
        areaEnabled = c.getBoolean("veinminer.area.enabled", true);
        areaSize = Math.max(1, c.getInt("veinminer.area.size", 3));
        toolAppropriateOnly = c.getBoolean("veinminer.tool-appropriate-only", true);
        requireSneak = c.getBoolean("veinminer.require-sneak", false);
        ignoreCreative = c.getBoolean("veinminer.ignore-creative", true);
        allowToggle = c.getBoolean("veinminer.allow-toggle", true);
        lootEnabled = c.getBoolean("veinminer.loot.enabled", true);
        lootChance = clamp01(c.getDouble("veinminer.loot.chance", 0.08));
        lootOverworldOnly = c.getBoolean("veinminer.loot.overworld-only", true);
        tableEnabled = c.getBoolean("veinminer.enchanting-table.enabled", true);
        tableChance = clamp01(c.getDouble("veinminer.enchanting-table.chance", 0.05));
        villagerEnabled = c.getBoolean("veinminer.villager.enabled", true);
        villagerChance = clamp01(c.getDouble("veinminer.villager.chance", 0.20));
        villagerMinEmeralds = Math.max(1, c.getInt("veinminer.villager.min-emeralds", 20));
        villagerMaxEmeralds = Math.max(villagerMinEmeralds, c.getInt("veinminer.villager.max-emeralds", 40));
        villagerMaxUses = Math.max(1, c.getInt("veinminer.villager.max-uses", 3));
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Whether players may toggle their own VeinMiner on/off (feature enabled AND config
     * {@code veinminer.allow-toggle}). Used by both the shift+right-click gesture and the
     * {@code /veinminer} command (the latter being the reliable path for Bedrock/Geyser players).
     */
    public boolean isToggleAllowed() {
        return enabled && allowToggle;
    }

    public boolean isLootEnabled() {
        return enabled && lootEnabled;
    }

    public double lootChance() {
        return lootChance;
    }

    public boolean isLootOverworldOnly() {
        return lootOverworldOnly;
    }

    public boolean isTableEnabled() {
        return enabled && tableEnabled;
    }

    public double tableChance() {
        return tableChance;
    }

    public boolean isVillagerEnabled() {
        return enabled && villagerEnabled;
    }

    public double villagerChance() {
        return villagerChance;
    }

    // ------------------------------------------------------------------ per-player toggle (shift + right-click)

    /** True if this player has toggled VeinMiner OFF for themselves (stored on their persistent data). */
    public boolean isDisabledFor(Player player) {
        Byte v = player.getPersistentDataContainer().get(disabledKey, PersistentDataType.BYTE);
        return v != null && v == (byte) 1;
    }

    /** Sets (or clears) the player's personal "VeinMiner off" preference. */
    public void setDisabledFor(Player player, boolean disabled) {
        var pdc = player.getPersistentDataContainer();
        if (disabled) pdc.set(disabledKey, PersistentDataType.BYTE, (byte) 1);
        else pdc.remove(disabledKey);
    }

    /**
     * Shift + right-click handler: if the held item is a VeinMiner pickaxe and player-toggling is allowed,
     * flips this player's personal on/off preference (persisted across relogs) and gives feedback. Returns
     * true if a toggle happened (so the caller can cancel the interaction). No-op otherwise.
     */
    public boolean tryToggle(Player player, ItemStack item) {
        if (!enabled || !allowToggle) return false;
        if (item == null || !isPickaxe(item.getType()) || !hasVeinMiner(item)) return false;
        boolean disabledNow = !isDisabledFor(player);
        setDisabledFor(player, disabledNow);
        player.sendActionBar(Component.text(disabledNow ? "VeinMiner disabled" : "VeinMiner enabled",
                disabledNow ? NamedTextColor.RED : NamedTextColor.GREEN));
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, disabledNow ? 0.7f : 1.3f);
        return true;
    }

    // ------------------------------------------------------------------ break handling

    /**
     * Called for a successful, un-cancelled block break. If the player is holding a VeinMiner pickaxe,
     * breaks the rest of the vein (ores) or a surrounding area (other blocks). The {@code origin} block is
     * left to the vanilla break that triggered this — we only break the <em>extra</em> blocks.
     */
    public void handle(Player player, Block origin) {
        if (!enabled) return;
        if (breakGuard.active()) return; // re-entrancy guard: our own breakBlock calls must not recurse
        if (ignoreCreative && player.getGameMode() == GameMode.CREATIVE) return;
        if (requireSneak && !player.isSneaking()) return;

        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand == null || !isPickaxe(hand.getType()) || !hasVeinMiner(hand)) return;
        if (isDisabledFor(player)) return; // the player has toggled VeinMiner off for themselves

        Material type = origin.getType();
        List<Block> targets;
        if (veinEnabled && ORES.contains(type)) {
            targets = collectVein(origin, type);
        } else if (areaEnabled && areaSize > 1) {
            targets = collectArea(player, origin);
        } else {
            return;
        }
        if (targets.isEmpty()) return;

        breakGuard.begin();
        try {
            for (Block b : targets) {
                ItemStack cur = player.getInventory().getItemInMainHand();
                if (cur == null || !isPickaxe(cur.getType())) break; // pickaxe broke or was swapped away
                player.breakBlock(b); // drops + durability + protection + stats, like a normal mine
            }
        } finally {
            breakGuard.end();
        }
    }

    /** Flood-fills the connected vein of {@code type} from {@code origin} (26-neighbour), excluding origin. */
    private List<Block> collectVein(Block origin, Material type) {
        List<Block> result = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        Deque<Block> queue = new ArrayDeque<>();
        visited.add(key(origin));
        queue.add(origin);
        while (!queue.isEmpty() && result.size() < veinMax) {
            Block b = queue.poll();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        Block n = b.getRelative(dx, dy, dz);
                        if (n.getType() != type) continue;
                        if (!visited.add(key(n))) continue;
                        result.add(n);
                        queue.add(n);
                        if (result.size() >= veinMax) return result;
                    }
                }
            }
        }
        return result;
    }

    /** Collects the square area (aligned to the mined face) around {@code origin}, excluding origin. */
    private List<Block> collectArea(Player player, Block origin) {
        BlockFace face = targetFace(player);
        int r = (areaSize - 1) / 2;
        List<Block> result = new ArrayList<>();
        for (int a = -r; a <= r; a++) {
            for (int b = -r; b <= r; b++) {
                if (a == 0 && b == 0) continue; // origin
                Block block = switch (face) {
                    case UP, DOWN -> origin.getRelative(a, 0, b);
                    case NORTH, SOUTH -> origin.getRelative(a, b, 0);
                    default -> origin.getRelative(0, a, b); // EAST / WEST
                };
                Material m = block.getType();
                if (m.isAir() || !m.isSolid()) continue;
                if (toolAppropriateOnly && !isPickaxeMineable(m)) continue;
                result.add(block);
            }
        }
        return result;
    }

    /** The face the player is mining, from a ray trace (falls back to their dominant look axis). */
    private BlockFace targetFace(Player player) {
        try {
            RayTraceResult res = player.rayTraceBlocks(6.0);
            if (res != null && res.getHitBlockFace() != null) return res.getHitBlockFace();
        } catch (Throwable ignored) {
        }
        Vector d = player.getEyeLocation().getDirection();
        double ax = Math.abs(d.getX()), ay = Math.abs(d.getY()), az = Math.abs(d.getZ());
        if (ay >= ax && ay >= az) return BlockFace.UP;      // horizontal plane
        if (ax >= az) return BlockFace.EAST;                // Y-Z plane
        return BlockFace.NORTH;                             // X-Y plane
    }

    private static String key(Block b) {
        return b.getX() + ":" + b.getY() + ":" + b.getZ();
    }

    // ------------------------------------------------------------------ enchantment helpers

    /** True if {@code item} carries the {@code tricore:vein_miner} enchantment. */
    @SuppressWarnings("deprecation")
    public boolean hasVeinMiner(ItemStack item) {
        if (item == null) return false;
        ItemMeta meta = item.getItemMeta();
        if (meta == null || !meta.hasEnchants()) return false;
        for (Enchantment e : meta.getEnchants().keySet()) {
            if (KEY.equals(e.getKey())) return true;
        }
        return false;
    }

    /** Resolves the datapack enchantment from the registry (null until the datapack is loaded). */
    public Enchantment resolveEnchant() {
        Enchantment e = cachedEnchant;
        if (e != null) return e;
        try {
            e = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(KEY);
        } catch (Throwable t) {
            e = null;
        }
        cachedEnchant = e;
        return e;
    }

    /** Result of trying to apply the enchantment to a held item (for the admin GUI). */
    public enum ApplyResult { APPLIED, NOT_PICKAXE, UNAVAILABLE }

    /** Applies the VeinMiner enchantment to the player's held item (must be a pickaxe). */
    public ApplyResult applyToHeld(Player player) {
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand == null || !isPickaxe(hand.getType())) return ApplyResult.NOT_PICKAXE;
        Enchantment ench = resolveEnchant();
        if (ench == null) return ApplyResult.UNAVAILABLE; // datapack not loaded yet (needs a restart)
        ItemMeta meta = hand.getItemMeta();
        meta.addEnchant(ench, 1, true);
        hand.setItemMeta(meta);
        return ApplyResult.APPLIED;
    }

    /** Result of trying to strip the enchantment from a held item (for the admin GUI). */
    public enum RemoveResult { REMOVED, NOT_PRESENT }

    /**
     * Removes the VeinMiner enchantment from the player's held item, whether it is on a pickaxe or stored
     * on an enchanted book. Works even when the datapack failed to load this session (matches by key).
     */
    @SuppressWarnings("deprecation")
    public RemoveResult removeFromHeld(Player player) {
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand == null) return RemoveResult.NOT_PRESENT;
        ItemMeta meta = hand.getItemMeta();
        if (meta == null) return RemoveResult.NOT_PRESENT;
        boolean removed = false;

        // Stored enchantments on an enchanted book.
        if (meta instanceof org.bukkit.inventory.meta.EnchantmentStorageMeta storage) {
            for (Enchantment e : new ArrayList<>(storage.getStoredEnchants().keySet())) {
                if (KEY.equals(e.getKey())) {
                    storage.removeStoredEnchant(e);
                    removed = true;
                }
            }
        }
        // Applied enchantments on a tool.
        for (Enchantment e : new ArrayList<>(meta.getEnchants().keySet())) {
            if (KEY.equals(e.getKey())) {
                meta.removeEnchant(e);
                removed = true;
            }
        }
        if (!removed) return RemoveResult.NOT_PRESENT;
        hand.setItemMeta(meta);
        return RemoveResult.REMOVED;
    }

    /**
     * Builds an enchanted book holding {@code tricore:vein_miner} (for loot injection and the admin GUI).
     * Returns {@code null} if the datapack enchantment isn't registered yet (needs a server restart).
     */
    public ItemStack createBook() {
        Enchantment ench = resolveEnchant();
        if (ench == null) return null;
        ItemStack book = new ItemStack(Material.ENCHANTED_BOOK);
        var meta = (org.bukkit.inventory.meta.EnchantmentStorageMeta) book.getItemMeta();
        meta.addStoredEnchant(ench, 1, true);
        book.setItemMeta(meta);
        return book;
    }

    /**
     * Builds a librarian merchant trade selling the VeinMiner book for emeralds + a book (like a vanilla enchanted-
     * book trade). The emerald cost is a random value in the configured range. Returns {@code null} if the
     * enchantment isn't registered yet (needs a restart) so the villager keeps its normal trade.
     */
    public MerchantRecipe createBookTrade() {
        ItemStack book = createBook();
        if (book == null) return null;
        int min = villagerMinEmeralds;
        int max = Math.max(min, villagerMaxEmeralds);
        int emeralds = Math.max(1, Math.min(64, min >= max ? min : ThreadLocalRandom.current().nextInt(min, max + 1)));
        MerchantRecipe r = new MerchantRecipe(book, 0, Math.max(1, villagerMaxUses), true); // grants trade XP like vanilla
        r.addIngredient(new ItemStack(Material.EMERALD, emeralds));
        r.addIngredient(new ItemStack(Material.BOOK)); // vanilla enchanted-book trades also cost one book
        return r;
    }

    private static boolean isPickaxe(Material m) {
        return m.name().endsWith("_PICKAXE");
    }

    private boolean isPickaxeMineable(Material m) {
        Tag<Material> tag = pickaxeMineable;
        if (tag == null) {
            try {
                tag = Bukkit.getTag(Tag.REGISTRY_BLOCKS, NamespacedKey.minecraft("mineable/pickaxe"), Material.class);
            } catch (Throwable ignored) {
            }
            pickaxeMineable = tag;
        }
        return tag == null ? m.isSolid() : tag.isTagged(m);
    }

    private static Set<Material> buildOreSet() {
        Set<Material> ores = EnumSet.noneOf(Material.class);
        for (Material m : Material.values()) {
            if (m.isBlock() && m.name().endsWith("_ORE")) ores.add(m);
        }
        if (Material.ANCIENT_DEBRIS.isBlock()) ores.add(Material.ANCIENT_DEBRIS);
        return ores;
    }

    // ------------------------------------------------------------------ datapack install

    /**
     * Writes the bundled VeinMiner datapack into {@code <world>/datapacks/tricore_veinminer/} if it is
     * missing or out of date. The enchantment registers on the next server (re)start / datapack reload.
     */
    public void installDatapack() {
        try {
            if (Bukkit.getWorlds().isEmpty()) return;
            World world = Bukkit.getWorlds().get(0);
            // Datapacks load from the world SAVE ROOT (<container>/<level-name>/datapacks) — NOT world.getWorldFolder():
            // on Paper 26.2 getWorldFolder() returns the per-dimension folder (…/dimensions/minecraft/overworld), so
            // writing there leaves the pack where Minecraft never scans it (the "veinminer datapack isn't available"
            // bug). getWorldContainer()+level-name is the save root on every Paper version.
            File saveRoot = new File(Bukkit.getWorldContainer(), world.getName());
            File root = new File(saveRoot, "datapacks/tricore_veinminer");
            // Best-effort: clean up a copy a previous build wrote into the wrong (per-dimension) folder.
            try {
                File stale = new File(world.getWorldFolder(), "datapacks/tricore_veinminer");
                if (!stale.getCanonicalPath().equals(root.getCanonicalPath()) && stale.isDirectory()) {
                    deleteRecursively(stale);
                }
            } catch (Throwable ignored) {
                // leaving the stale copy is harmless (Minecraft doesn't scan the per-dimension folder)
            }
            boolean wrote = false;
            wrote |= writeResource("datapack/pack.mcmeta", new File(root, "pack.mcmeta"));
            wrote |= writeResource("datapack/data/tricore/enchantment/vein_miner.json",
                    new File(root, "data/tricore/enchantment/vein_miner.json"));
            wrote |= writeResource("datapack/data/tricore/tags/item/vein_miner_pickaxes.json",
                    new File(root, "data/tricore/tags/item/vein_miner_pickaxes.json"));
            if (wrote) {
                plugin.getLogger().info("Installed/updated the VeinMiner datapack — restart the server "
                        + "(or run /minecraft:reload) to (re)load the tricore:vein_miner enchantment.");
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("VeinMiner datapack install failed: " + t);
        }
    }

    /** @return true if the file was (re)written (missing or content differed). */
    private boolean writeResource(String resourcePath, File dest) throws IOException {
        try (InputStream in = plugin.getResource(resourcePath)) {
            if (in == null) {
                plugin.getLogger().warning("VeinMiner datapack resource missing from jar: " + resourcePath);
                return false;
            }
            byte[] bundled = in.readAllBytes();
            if (dest.exists() && Files.readAllBytes(dest.toPath()).length == bundled.length
                    && new String(Files.readAllBytes(dest.toPath()), StandardCharsets.UTF_8)
                            .equals(new String(bundled, StandardCharsets.UTF_8))) {
                return false; // up to date
            }
            File parent = dest.getParentFile();
            if (parent != null) parent.mkdirs();
            Files.write(dest.toPath(), bundled);
            return true;
        }
    }

    /** Recursively deletes a directory tree (best-effort; used to remove a stale mis-placed datapack copy). */
    private static void deleteRecursively(File f) {
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) deleteRecursively(k);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
