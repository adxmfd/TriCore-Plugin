package com.tricore.dungeon.reward;

import com.tricore.dungeon.DungeonManager;
import com.tricore.dungeon.instance.DungeonInstance;
import com.tricore.item.CustomItemRegistry;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The dungeon reward chest ({@code dungeons-design.md} Milestone D / owner request): a single floating chest spawned
 * at the boss kill — an {@link ItemDisplay} of a tier-coloured {@code reward_chest_*} item plus an {@link Interaction}
 * hitbox — that each finisher right-clicks to open <b>their own</b> randomized loot in a {@link RewardLootMenu}. The
 * loot is staged once (materials + the RNG-meter roll, whose math is unchanged); obtaining is per-finisher (no
 * dilution). The chest lives for a claim window; any unclaimed loot is auto-delivered on teardown so a guaranteed
 * drop is never lost. Both entities are instance-tagged + non-persistent, so teardown/reconcile always purge them.
 */
public final class RewardChestManager {

    /** Difficulty order (0..4) → reward-chest item id. */
    private static final String[] TIER_ITEM = {
            "reward_chest_gold", "reward_chest_diamond", "reward_chest_netherite",
            "reward_chest_bedrock", "reward_chest_crystal"};
    private static final String[] TIER_NAME = {"Gold", "Diamond", "Netherite", "Bedrock", "Crystal"};
    private static final TextColor[] TIER_COLOR = {
            TextColor.color(0xF6C13A), TextColor.color(0x60C4CE), TextColor.color(0xB58CFF),
            TextColor.color(0x9AA0AA), TextColor.color(0xE0A0EC)};

    private final JavaPlugin plugin;
    private final DungeonManager manager;
    private final CustomItemRegistry registry;
    private final NamespacedKey chestKey;
    /** Loot for finishers who were offline at teardown — delivered on their next join so a guarantee is never lost. */
    private final File pendingFile;
    private final YamlConfiguration pending;
    /**
     * Crash-window insurance ({@code data/dungeon-reward-active.yml}): each finisher's already-rolled loot is mirrored
     * here at chest-spawn and kept in sync as they claim. A clean teardown clears the instance's entry; a crash
     * between the boss kill and teardown leaves it behind, and {@link #reconcileActiveOnBoot()} folds any survivor
     * into the pending file on the next boot — so the (already-rolled, meter-already-reset) loot redelivers instead of
     * being lost. The RNG-meter reset was flushed to disk at stage-time, so this touches no meter state.
     */
    private final File activeFile;
    private final YamlConfiguration active;

    private final Map<UUID, ChestState> byInstance = new ConcurrentHashMap<>();
    /** The page each viewer is currently looking at, so a claim reopens the menu where they left off. */
    private final Map<UUID, Integer> viewPage = new ConcurrentHashMap<>();

    public RewardChestManager(JavaPlugin plugin, DungeonManager manager, CustomItemRegistry registry) {
        this.plugin = plugin;
        this.manager = manager;
        this.registry = registry;
        this.chestKey = new NamespacedKey(plugin, "reward_chest");
        this.pendingFile = new File(plugin.getDataFolder(), "data/dungeon-pending-rewards.yml");
        this.pending = pendingFile.exists() ? YamlConfiguration.loadConfiguration(pendingFile) : new YamlConfiguration();
        this.activeFile = new File(plugin.getDataFolder(), "data/dungeon-reward-active.yml");
        this.active = activeFile.exists() ? YamlConfiguration.loadConfiguration(activeFile) : new YamlConfiguration();
        reconcileActiveOnBoot(); // fold any loot orphaned by a crash into pending before anything else runs
    }

    private int tierIndex(DungeonInstance inst) {
        int o = inst.difficulty() != null ? inst.difficulty().order() : 0;
        return Math.max(0, Math.min(TIER_ITEM.length - 1, o));
    }

    public int claimSeconds() {
        return Math.max(5, plugin.getConfig().getInt("dungeon.reward.claim-seconds", 60));
    }

    private double chestScale() {
        return plugin.getConfig().getDouble("dungeon.reward.chest-scale", 1.4);
    }

    private double floatHeight() {
        return plugin.getConfig().getDouble("dungeon.reward.float-height", 1.2);
    }

    // ------------------------------------------------------------------ spawn

    /**
     * Spawn the reward chest at the boss death spot and register each finisher's staged loot. Returns {@code true}
     * iff the chest actually spawned; {@code false} on an early-out (missing world or the reward-chest item), so the
     * caller can route the already-rolled, meter-already-committed loot to {@link #deliverOrStash} instead of losing
     * it silently.
     */
    public boolean spawn(DungeonInstance inst, Location deathLoc, Map<UUID, List<ItemStack>> loot) {
        if (inst == null || deathLoc == null || deathLoc.getWorld() == null) return false;
        forget(inst); // never leave a previous chest for this instance
        int tier = tierIndex(inst);
        ItemStack chestItem = registry.create(TIER_ITEM[tier]);
        if (chestItem == null) return false;

        World w = deathLoc.getWorld();
        double scale = chestScale();
        Location at = deathLoc.clone().add(0, floatHeight(), 0);

        ItemDisplay disp = w.spawn(at, ItemDisplay.class, d -> {
            d.setItemStack(chestItem);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            d.setBillboard(Display.Billboard.FIXED);
            d.setGravity(false);
            d.setPersistent(false);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(new Transformation(
                    new Vector3f(0, 0, 0), new Quaternionf(),
                    new Vector3f((float) scale, (float) scale, (float) scale), new Quaternionf()));
            tag(d, inst);
        });
        Interaction hit = w.spawn(at.clone().add(0, -0.4, 0), Interaction.class, i -> {
            i.setInteractionWidth((float) Math.max(0.8, scale));
            i.setInteractionHeight((float) Math.max(0.8, scale));
            i.setResponsive(true);
            i.setPersistent(false);
            tag(i, inst);
        });

        Map<UUID, List<ItemStack>> owned = new LinkedHashMap<>();
        loot.forEach((id, list) -> owned.put(id, new ArrayList<>(list)));
        byInstance.put(inst.id(), new ChestState(disp.getUniqueId(), hit.getUniqueId(), tier, owned));
        persistActive(inst.id(), owned); // mirror to disk so a crash before teardown can't lose already-rolled loot
        return true;
    }

    /**
     * Deliver already-rolled loot directly when no chest could be spawned (a missing world or reward-chest item): the
     * RNG meter was already committed + flushed, so this loot must NOT be lost. Online finishers get it in-inventory
     * (overflow at their feet — the run is still live); offline finishers have it stashed to the pending file for
     * redelivery on their next join — the same deliver-or-stash path {@link #forget} uses at teardown.
     */
    public void deliverOrStash(Map<UUID, List<ItemStack>> loot) {
        if (loot == null) return;
        loot.forEach((pid, list) -> {
            if (list == null || list.isEmpty()) return;
            Player p = Bukkit.getPlayer(pid);
            if (p == null || !p.isOnline()) {
                addPending(pid, list);
                return;
            }
            for (ItemStack it : list) deliver(p, it, p.getLocation());
            p.sendMessage("§e[Dungeon] Your rewards were delivered to you.");
        });
    }

    private void tag(Entity e, DungeonInstance inst) {
        manager.tagEntity(inst, e); // instanceKey → teardown/reconcile purge
        e.getPersistentDataContainer().set(chestKey, PersistentDataType.STRING, inst.id().toString());
    }

    // ------------------------------------------------------------------ interaction

    /** Handle a right-click on {@code clicked}. Returns true if it was a reward chest (so the listener cancels). */
    public boolean handleClick(Player p, Entity clicked) {
        String iid = clicked.getPersistentDataContainer().get(chestKey, PersistentDataType.STRING);
        if (iid == null) return false;
        UUID instanceId;
        try {
            instanceId = UUID.fromString(iid);
        } catch (IllegalArgumentException e) {
            return true;
        }
        ChestState st = byInstance.get(instanceId);
        if (st == null) {
            p.sendMessage("§7[Dungeon] The reward chest is empty.");
            return true;
        }
        List<ItemStack> mine = st.loot.get(p.getUniqueId());
        if (mine == null) {
            p.sendMessage("§c[Dungeon] This reward isn't yours.");
            return true;
        }
        openMenu(p, instanceId);
        return true;
    }

    /** Open (or refresh) a viewer's loot menu at their last-viewed page. */
    void openMenu(Player p, UUID instanceId) {
        openMenu(p, instanceId, viewPage.getOrDefault(p.getUniqueId(), 0));
    }

    /** Open a viewer's loot menu at {@code page} (clamped by the menu); remembers it so a claim reopens here. */
    void openMenu(Player p, UUID instanceId, int page) {
        ChestState st = byInstance.get(instanceId);
        if (st == null) return;
        List<ItemStack> mine = st.loot.get(p.getUniqueId());
        if (mine == null) return;
        viewPage.put(p.getUniqueId(), Math.max(0, page));
        RewardLootMenu.open(p, this, instanceId, TIER_NAME[st.tier] + " Reward Chest", TIER_COLOR[st.tier], mine, page);
    }

    /** Claim one item (by reference) from a player's loot; delivers it and refreshes the menu. */
    void claimOne(Player p, UUID instanceId, ItemStack it) {
        ChestState st = byInstance.get(instanceId);
        if (st == null) return;
        List<ItemStack> mine = st.loot.get(p.getUniqueId());
        if (mine == null || !mine.remove(it)) return;
        deliver(p, it, p.getLocation()); // run is live — overflow at feet is grabbable
        persistActive(instanceId, st.loot); // keep the crash-window mirror in step with what's been claimed
        openMenu(p, instanceId);
    }

    /** Claim every remaining item for this player. */
    void claimAll(Player p, UUID instanceId) {
        ChestState st = byInstance.get(instanceId);
        if (st == null) return;
        List<ItemStack> mine = st.loot.get(p.getUniqueId());
        if (mine == null) return;
        for (ItemStack it : new ArrayList<>(mine)) deliver(p, it, p.getLocation());
        mine.clear();
        persistActive(instanceId, st.loot); // keep the crash-window mirror in step with what's been claimed
        openMenu(p, instanceId);
    }

    // ------------------------------------------------------------------ teardown

    /**
     * Forget an instance's chest: auto-deliver every finisher's still-unclaimed loot (so a guaranteed drop is never
     * lost), then remove the display + interaction entities. Called from teardown (before members are evicted).
     */
    public void forget(DungeonInstance inst) {
        if (inst == null) return;
        clearActive(inst.id()); // clean teardown owns delivery below — drop the crash-window mirror so it isn't re-folded
        ChestState st = byInstance.remove(inst.id());
        if (st == null) return;
        Location safe = Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0).getSpawnLocation();
        st.loot.forEach((pid, list) -> {
            if (list.isEmpty()) return;
            Player p = Bukkit.getPlayer(pid);
            if (p == null || !p.isOnline()) {
                // Offline finisher: the RNG meter was already reset at stage-time, so this loot (incl. a guaranteed
                // drop) must NOT be lost — persist it for delivery on their next join.
                addPending(pid, list);
                return;
            }
            Location overflow = safe != null ? safe : p.getLocation();
            for (ItemStack it : list) deliver(p, it, overflow); // overflow to overworld spawn (arena is being cleared)
            p.sendMessage("§e[Dungeon] Unclaimed rewards were delivered to you.");
        });
        removeEntity(st.displayId);
        removeEntity(st.interactionId);
    }

    /** Stash an offline finisher's unclaimed loot to disk (merged with any existing pending). */
    private void addPending(UUID pid, List<ItemStack> list) {
        String path = "pending." + pid;
        List<ItemStack> merged = readPending(pid);
        merged.addAll(list);
        pending.set(path, merged);
        savePending();
    }

    @SuppressWarnings("unchecked")
    private List<ItemStack> readPending(UUID pid) {
        List<ItemStack> out = new ArrayList<>();
        List<?> raw = pending.getList("pending." + pid);
        if (raw != null) for (Object o : raw) if (o instanceof ItemStack it) out.add(it);
        return out;
    }

    /** Deliver (and clear) any loot stashed for {@code p} while they were offline. Call on join. */
    public void deliverPending(Player p) {
        if (p == null) return;
        List<ItemStack> list = readPending(p.getUniqueId());
        if (list.isEmpty()) return;
        for (ItemStack it : list) deliver(p, it, p.getLocation());
        pending.set("pending." + p.getUniqueId(), null);
        savePending();
        p.sendMessage("§e[Dungeon] Rewards you didn't claim last time have been delivered.");
    }

    private void savePending() {
        try {
            File dir = pendingFile.getParentFile();
            if (dir != null && !dir.exists()) dir.mkdirs();
            pending.save(pendingFile);
        } catch (IOException e) {
            plugin.getLogger().warning("[Dungeon] could not save dungeon-pending-rewards.yml: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ crash-window active-loot mirror

    /** Mirror an instance's current per-finisher loot to the active file (called at spawn + after each claim). */
    private void persistActive(UUID instanceId, Map<UUID, List<ItemStack>> loot) {
        active.set("active." + instanceId, null); // rewrite the instance's block from scratch
        loot.forEach((pid, list) -> {
            if (list != null && !list.isEmpty()) active.set("active." + instanceId + "." + pid, list);
        });
        saveActive();
    }

    /** Drop an instance's active mirror (a clean teardown has already handled its delivery/pending stash). */
    private void clearActive(UUID instanceId) {
        if (active.get("active." + instanceId) == null) return;
        active.set("active." + instanceId, null);
        saveActive();
    }

    /**
     * On boot, fold any active mirror left behind by a crash (between the boss kill and a clean teardown) into the
     * pending file, so each finisher's already-rolled loot is redelivered on their next join. The mirror is cleared
     * afterwards. Idempotent — a normal shutdown leaves the file empty (every instance cleared its entry at teardown).
     */
    private void reconcileActiveOnBoot() {
        var root = active.getConfigurationSection("active");
        if (root == null) return;
        int recovered = 0;
        for (String instanceId : root.getKeys(false)) {
            var instSec = root.getConfigurationSection(instanceId);
            if (instSec == null) continue;
            for (String pid : instSec.getKeys(false)) {
                List<ItemStack> list = readItemList(instSec, pid);
                if (list.isEmpty()) continue;
                try {
                    addPending(UUID.fromString(pid), list);
                    recovered += list.size();
                } catch (IllegalArgumentException ignored) {
                    // malformed uuid key — skip it rather than fail the whole boot reconcile
                }
            }
        }
        active.set("active", null);
        saveActive();
        if (recovered > 0) {
            plugin.getLogger().info("[Dungeon] recovered " + recovered
                    + " reward stack(s) orphaned by a crash → queued for redelivery on join.");
        }
    }

    @SuppressWarnings("unchecked")
    private static List<ItemStack> readItemList(org.bukkit.configuration.ConfigurationSection sec, String key) {
        List<ItemStack> out = new ArrayList<>();
        List<?> raw = sec.getList(key);
        if (raw != null) for (Object o : raw) if (o instanceof ItemStack it) out.add(it);
        return out;
    }

    private void saveActive() {
        try {
            File dir = activeFile.getParentFile();
            if (dir != null && !dir.exists()) dir.mkdirs();
            active.save(activeFile);
        } catch (IOException e) {
            plugin.getLogger().warning("[Dungeon] could not save dungeon-reward-active.yml: " + e.getMessage());
        }
    }

    private void removeEntity(UUID id) {
        Entity e = Bukkit.getEntity(id);
        if (e != null && !(e instanceof Player)) e.remove();
    }

    private void deliver(Player p, ItemStack it, Location overflowAt) {
        if (it == null) return;
        p.getInventory().addItem(it).values().forEach(rem -> {
            if (overflowAt != null && overflowAt.getWorld() != null) overflowAt.getWorld().dropItemNaturally(overflowAt, rem);
        });
    }

    /**
     * Reassign every stashed/live reward from finisher {@code from} to {@code to} across all three stores
     * (source-wins merge = the source's stacks are appended to the destination's): the live per-instance loot in
     * {@link #byInstance} (each touched instance re-mirrored to the active file), the offline {@code pending} stash,
     * and any residual {@code active} mirror entry for a non-live instance. Returns the number of stores touched.
     */
    public int reassign(UUID from, UUID to) {
        if (from.equals(to)) return 0; // self-transfer would null out the loot it just merged into itself
        int touched = 0;
        // 1. Live in-memory per-instance loot (+ re-mirror each touched instance to the active file).
        for (Map.Entry<UUID, ChestState> e : byInstance.entrySet()) {
            Map<UUID, List<ItemStack>> loot = e.getValue().loot;
            List<ItemStack> fromList = loot.remove(from);
            if (fromList == null || fromList.isEmpty()) continue;
            loot.computeIfAbsent(to, k -> new ArrayList<>()).addAll(fromList);
            persistActive(e.getKey(), loot);
            touched++;
        }
        // 2. Offline pending stash: fold pending.<from> into pending.<to>, then clear <from>.
        List<ItemStack> fromPending = readPending(from);
        if (!fromPending.isEmpty()) {
            List<ItemStack> toPending = readPending(to);
            toPending.addAll(fromPending);
            pending.set("pending." + to, toPending);
            pending.set("pending." + from, null);
            savePending();
            touched++;
        } else if (pending.contains("pending." + from)) {
            pending.set("pending." + from, null);
            savePending();
        }
        // 3. Active mirror: any residual <from> entry for an instance not live in byInstance (defensive).
        var root = active.getConfigurationSection("active");
        if (root != null) {
            boolean changed = false;
            for (String instanceId : root.getKeys(false)) {
                var instSec = root.getConfigurationSection(instanceId);
                if (instSec == null) continue;
                List<ItemStack> fl = readItemList(instSec, from.toString());
                if (fl.isEmpty()) continue;
                List<ItemStack> tl = readItemList(instSec, to.toString());
                tl.addAll(fl);
                active.set("active." + instanceId + "." + to, tl);
                active.set("active." + instanceId + "." + from, null);
                changed = true;
            }
            if (changed) {
                saveActive();
                touched++;
            }
        }
        return touched;
    }

    /** Per-instance chest state: the two entity ids, the tier, and each finisher's remaining loot. */
    private static final class ChestState {
        final UUID displayId;
        final UUID interactionId;
        final int tier;
        final Map<UUID, List<ItemStack>> loot;

        ChestState(UUID displayId, UUID interactionId, int tier, Map<UUID, List<ItemStack>> loot) {
            this.displayId = displayId;
            this.interactionId = interactionId;
            this.tier = tier;
            this.loot = loot;
        }
    }
}
