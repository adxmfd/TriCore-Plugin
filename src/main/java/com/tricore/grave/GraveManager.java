package com.tricore.grave;

import com.tricore.faction.Faction;
import com.tricore.faction.api.FactionService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Skull;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Owns the grave lifecycle: builds a grave (block + persistent hologram) from a player's would-be drops on death
 * or a combat-log, shows a full-inventory-shaped GUI to recover it (click an item to take it, or the red button to
 * put EVERYTHING back in its exact original slot), returns the stored XP when the grave empties, expires old
 * graves, and reconciles blocks/holograms on enable and chunk load. Graves are owner-only for a protection window
 * then open to anyone. All work is on the main thread.
 */
public final class GraveManager {

    /** Links an open inventory back to its grave. */
    public static final class GraveHolder implements InventoryHolder {
        private final UUID graveId;

        GraveHolder(UUID graveId) {
            this.graveId = graveId;
        }

        public UUID graveId() {
            return graveId;
        }

        @Override
        public Inventory getInventory() {
            return null; // never used — Bukkit owns the real inventory created with this holder
        }
    }

    // ---- GUI layout (54 slots, shaped like a player inventory) --------------------------------------------
    private static final int GUI_SIZE = 54;
    private static final int BUTTON_SLOT = 49;
    /** GUI slot -> player-inventory slot (0-40), or -1 for a decorative/button slot. */
    private static final int[] GUI_TO_PLAYER = buildGuiToPlayer();
    private static final Set<Integer> ARMOR_GUI = Set.of(0, 1, 2, 3); // helmet, chest, legs, boots
    private static final int OFFHAND_GUI = 4;

    private static int[] buildGuiToPlayer() {
        int[] m = new int[GUI_SIZE];
        java.util.Arrays.fill(m, -1);
        m[0] = 39; m[1] = 38; m[2] = 37; m[3] = 36; // armor: helmet, chest, legs, boots
        m[4] = 40;                                   // off-hand
        for (int i = 9; i <= 35; i++) m[i] = i;      // storage 9-35 (identity)
        for (int i = 36; i <= 44; i++) m[i] = i - 36; // hotbar -> player 0-8
        return m;
    }

    /** player-inventory slot (0-40) -> GUI slot. */
    private static int playerToGui(int playerSlot) {
        if (playerSlot >= 0 && playerSlot <= 8) return playerSlot + 36;   // hotbar
        if (playerSlot >= 9 && playerSlot <= 35) return playerSlot;        // storage
        return switch (playerSlot) {
            case 36 -> 3; // boots
            case 37 -> 2; // legs
            case 38 -> 1; // chest
            case 39 -> 0; // helmet
            case 40 -> 4; // off-hand
            default -> -1;
        };
    }

    private final JavaPlugin plugin;
    private final GraveStore store;
    private final MiniMessage mm = MiniMessage.miniMessage();
    private final NamespacedKey holoKey;
    private final NamespacedKey holoIdKey;

    private BukkitTask timer;
    private int tick;
    private final Set<UUID> openGraves = ConcurrentHashMap.newKeySet(); // grave ids with a GUI open right now

    private boolean enabled;
    private Material blockMaterial;
    private double xpPercent;
    private long timeoutSeconds;   // -1 = never
    private boolean dropOnTimeout;
    private int maxPerPlayer;      // 0 = unlimited
    private boolean protectionEnabled;
    private long protectionSeconds; // <=0 = permanent while enabled

    private boolean explosionProtect;

    public GraveManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.store = new GraveStore(plugin);
        this.holoKey = new NamespacedKey(plugin, "grave_holo");
        this.holoIdKey = new NamespacedKey(plugin, "grave_holo_id");
        reload();
    }

    public void reload() {
        var c = plugin.getConfig();
        enabled = c.getBoolean("graves.enabled", true);
        blockMaterial = material(c.getString("graves.block", "PLAYER_HEAD"), Material.PLAYER_HEAD);
        xpPercent = Math.max(0.0, c.getDouble("graves.xp-percent", 1.0));
        timeoutSeconds = c.getInt("graves.timeout-seconds", 10800);
        dropOnTimeout = c.getBoolean("graves.drop-on-timeout", true);
        maxPerPlayer = Math.max(0, c.getInt("graves.max-per-player", 6));
        protectionEnabled = c.getBoolean("graves.protection.enabled", true);
        protectionSeconds = c.getInt("graves.protection.seconds", 900); // 15 minutes owner-only
        explosionProtect = c.getBoolean("graves.explosion-protect", true);
    }

    public boolean enabled() {
        return enabled;
    }

    public boolean explosionProtect() {
        return explosionProtect;
    }

    public GraveStore store() {
        return store;
    }

    // ------------------------------------------------------------------ lifecycle

    public void start() {
        reconcileAll();
        if (timer == null) {
            timer = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 100L, 20L);
        }
    }

    public void stop() {
        if (timer != null) {
            timer.cancel();
            timer = null;
        }
        store.save();
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (Grave g : new ArrayList<>(store.all().values())) {
            if (g.isExpired(now)) expire(g);
        }
        if (++tick % 10 == 0) refreshLoadedHolograms(); // ~every 10s: keep the countdown fresh
    }

    // ------------------------------------------------------------------ creation

    /** Snapshots a living player's inventory into a slot->item map (used for combat-log deaths). */
    public Map<Integer, ItemStack> snapshotInventory(Player p) {
        Map<Integer, ItemStack> out = new java.util.LinkedHashMap<>();
        var inv = p.getInventory(); // slots 0-8 hotbar, 9-35 storage, 36-39 armor, 40 off-hand
        for (int i = 0; i <= 40; i++) {
            ItemStack it = inv.getItem(i);
            if (it != null && !it.getType().isAir()) out.put(i, it.clone());
        }
        return out;
    }

    public int captureXp(Player p) {
        return (int) Math.round(getTotalExperience(p) * xpPercent);
    }

    /**
     * Builds a grave at (a safe spot near) {@code deathLoc} holding {@code items} (keyed by original inventory
     * slot) + {@code xp}. Returns the grave, or null if it couldn't be placed (caller should then let the items
     * drop normally). Enforces the per-player grave cap by expiring the owner's oldest grave first.
     */
    public Grave create(UUID owner, String ownerName, Location deathLoc, Map<Integer, ItemStack> items, int xp,
                        UUID killer, String killerName, String cause) {
        if (!enabled || deathLoc == null || deathLoc.getWorld() == null) return null;
        Map<Integer, ItemStack> clean = new java.util.LinkedHashMap<>();
        for (Map.Entry<Integer, ItemStack> e : items.entrySet()) {
            ItemStack it = e.getValue();
            if (it != null && !it.getType().isAir()) clean.put(e.getKey(), it.clone());
        }
        if (clean.isEmpty() && xp <= 0) return null; // nothing to bury

        enforceMax(owner);

        Location loc = placementFor(deathLoc);
        long now = System.currentTimeMillis();
        long expiresAt = timeoutSeconds < 0 ? Long.MAX_VALUE : now + timeoutSeconds * 1000L;
        Grave g = new Grave(UUID.randomUUID(), owner, ownerName, loc.getWorld().getName(),
                loc.getBlockX(), loc.getBlockY(), loc.getBlockZ(), clean, xp, now, expiresAt,
                killer, killerName, cause);
        placeBlock(g, loc);
        spawnHologram(g);
        store.put(g);
        return g;
    }

    private void enforceMax(UUID owner) {
        if (maxPerPlayer <= 0) return;
        List<Grave> mine = new ArrayList<>();
        for (Grave g : store.all().values()) {
            if (g.owner().equals(owner)) mine.add(g);
        }
        mine.sort((a, b) -> Long.compare(a.createdAt(), b.createdAt())); // oldest first
        while (mine.size() >= maxPerPlayer) {
            Grave oldest = mine.remove(0);
            dropAndRemove(oldest); // don't silently delete a player's items — drop them
        }
    }

    private Location placementFor(Location death) {
        World w = death.getWorld();
        int bx = death.getBlockX();
        int bz = death.getBlockZ();
        int minY = w.getMinHeight() + 1;
        int maxY = w.getMaxHeight() - 1;
        int startY = Math.max(minY, Math.min(death.getBlockY(), maxY));
        for (int y = startY; y <= maxY; y++) {
            Block b = w.getBlockAt(bx, y, bz);
            if (b.getType() == Material.LAVA) continue; // lift out of lava
            if (b.getType().isAir() || b.isReplaceable()) return b.getLocation();
        }
        return new Location(w, bx, startY, bz); // no gap found — will overwrite the start block
    }

    private void placeBlock(Grave g, Location loc) {
        Block b = loc.getBlock();
        try {
            b.setType(blockMaterial, false);
            if (blockMaterial == Material.PLAYER_HEAD && b.getState() instanceof Skull skull) {
                skull.setOwningPlayer(Bukkit.getOfflinePlayer(g.owner()));
                skull.update(true, false);
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("Could not place grave block: " + t.getMessage());
        }
    }

    // ------------------------------------------------------------------ access + looting

    /** Finds the grave whose block is at this location, or null. */
    public Grave graveAt(Location loc) {
        if (loc == null || loc.getWorld() == null) return null;
        String world = loc.getWorld().getName();
        int x = loc.getBlockX();
        int y = loc.getBlockY();
        int z = loc.getBlockZ();
        for (Grave g : store.all().values()) {
            if (g.x() == x && g.y() == y && g.z() == z && g.world().equals(world)) return g;
        }
        return null;
    }

    public boolean canAccess(Player p, Grave g) {
        if (!protectionEnabled) return true;
        UUID pid = p.getUniqueId();
        if (pid.equals(g.owner())) return true;                    // the player who died can always loot their own
        if (p.hasPermission("tricore.graves.bypass")) return true;
        // Access model (owner request): a PvP death's grave is lootable by the killer + the killer's faction (spoils of
        // war) alongside the dead player; an environmental death (no killer) is instead lootable by the DEAD player's
        // own faction. Faction checks no-op if the faction module is absent.
        UUID killer = g.killer();
        if (killer != null) {
            if (pid.equals(killer)) return true;                   // the killer
            if (sameFaction(pid, killer)) return true;             // the killer's faction
        } else if (sameFaction(pid, g.owner())) {
            return true;                                           // no killer → the dead player's faction
        }
        // After the timed window (config) the grave becomes public to everyone for cleanup — unchanged.
        if (protectionSeconds <= 0) return false; // otherwise permanently locked to the above
        return System.currentTimeMillis() >= g.createdAt() + protectionSeconds * 1000L;
    }

    /** True if {@code member} belongs to {@code other}'s faction (via the Season-2 {@link FactionService}, if present). */
    private boolean sameFaction(UUID member, UUID other) {
        if (member == null || other == null) return false;
        FactionService fs = factionService();
        if (fs == null) return false;
        Faction f = fs.getFactionOf(other);
        return f != null && f.isMember(member);
    }

    /** The registered {@link FactionService}, or null if the faction module is absent (faction checks then no-op). */
    private FactionService factionService() {
        try {
            RegisteredServiceProvider<FactionService> rsp =
                    Bukkit.getServicesManager().getRegistration(FactionService.class);
            return rsp == null ? null : rsp.getProvider();
        } catch (Throwable t) {
            return null;
        }
    }

    /** Seconds of owner-only protection left, or 0 if none / already public. */
    public int protectionRemaining(Grave g) {
        if (!protectionEnabled || protectionSeconds <= 0) return 0;
        long ms = g.createdAt() + protectionSeconds * 1000L - System.currentTimeMillis();
        return ms <= 0 ? 0 : (int) Math.ceil(ms / 1000.0);
    }

    // ------------------------------------------------------------------ GUI

    public void open(Player p, Grave g) {
        Inventory inv = Bukkit.createInventory(new GraveHolder(g.id()), GUI_SIZE,
                mm.deserialize("<dark_gray>Grave of <gray>" + safe(g.ownerName())));
        // Frame: decorative gray filler in the non-item structural slots.
        ItemStack filler = pane(Material.GRAY_STAINED_GLASS_PANE, "<dark_gray> ");
        for (int i = 0; i < GUI_SIZE; i++) {
            if (GUI_TO_PLAYER[i] == -1 && i != BUTTON_SLOT) inv.setItem(i, filler);
        }
        // Items in their exact positions.
        for (Map.Entry<Integer, ItemStack> e : g.items().entrySet()) {
            int gui = playerToGui(e.getKey());
            if (gui >= 0) inv.setItem(gui, e.getValue().clone());
        }
        // Empty armor/off-hand slots get their coloured marker pane.
        for (int slot : ARMOR_GUI) {
            if (isEmpty(inv.getItem(slot))) inv.setItem(slot, pane(Material.PURPLE_STAINED_GLASS_PANE, "<light_purple>Armor"));
        }
        if (isEmpty(inv.getItem(OFFHAND_GUI))) inv.setItem(OFFHAND_GUI, pane(Material.YELLOW_STAINED_GLASS_PANE, "<yellow>Off-hand"));
        // The red "take everything" button.
        inv.setItem(BUTTON_SLOT, named(Material.REDSTONE_BLOCK, "<green><bold>Take Everything</bold>",
                List.of("<gray>Return every item to its exact", "<gray>original slot, and collect your XP.")));
        openGraves.add(g.id());
        p.openInventory(inv);
    }

    /** Handles a click in a grave GUI (the event is already cancelled by the listener — clicks are commands). */
    public void onClick(Player p, UUID graveId, int rawSlot, Inventory top) {
        Grave g = store.get(graveId);
        if (g == null) {
            p.closeInventory();
            return;
        }
        if (rawSlot == BUTTON_SLOT) {
            restoreAll(p, g);
            return;
        }
        if (rawSlot < 0 || rawSlot >= GUI_SIZE) return;
        int ps = GUI_TO_PLAYER[rawSlot];
        if (ps < 0) return; // filler
        ItemStack item = g.items().remove(ps);
        if (item == null) return; // empty slot / marker pane
        giveToExactSlot(p, ps, item);
        top.setItem(rawSlot, placeholderFor(rawSlot)); // restore the empty marker/air
        if (g.isEmpty()) {
            giveXp(p, g.xp());
            p.sendMessage(mm.deserialize("<green>Grave emptied. <gray>Recovered <white>" + g.xp() + " <gray>XP."));
            p.closeInventory();
            removeGrave(g, true);
        } else {
            store.save();
            spawnHologram(g); // refresh the item count
        }
    }

    /** The red button (or sneak auto-loot): put everything back where it was, then collect XP + remove the grave. */
    public void restoreAll(Player p, Grave g) {
        for (Map.Entry<Integer, ItemStack> e : new ArrayList<>(g.items().entrySet())) {
            giveToExactSlot(p, e.getKey(), e.getValue());
        }
        g.items().clear();
        int xp = g.xp();
        giveXp(p, xp);
        p.sendMessage(mm.deserialize("<green>Recovered your grave" + (xp > 0 ? " <gray>(<white>" + xp + " <gray>XP)" : "") + "."));
        p.closeInventory();
        removeGrave(g, true);
    }

    public void autoLoot(Player p, Grave g) {
        restoreAll(p, g); // sneak-right-click = the same "everything back to its slot" behaviour
    }

    /** Called from the close listener: just release the open-lock (item state is authoritative in the grave). */
    public void onClose(UUID graveId) {
        openGraves.remove(graveId);
    }

    private ItemStack placeholderFor(int guiSlot) {
        if (ARMOR_GUI.contains(guiSlot)) return pane(Material.PURPLE_STAINED_GLASS_PANE, "<light_purple>Armor");
        if (guiSlot == OFFHAND_GUI) return pane(Material.YELLOW_STAINED_GLASS_PANE, "<yellow>Off-hand");
        return null; // storage/hotbar go back to empty
    }

    /** Puts an item back in its exact inventory slot if free, else anywhere, else drops it at the player. */
    private void giveToExactSlot(Player p, int slot, ItemStack item) {
        var inv = p.getInventory();
        if (slot >= 0 && slot <= 40) {
            ItemStack cur = inv.getItem(slot);
            if (isEmpty(cur)) {
                inv.setItem(slot, item);
                return;
            }
        }
        Map<Integer, ItemStack> overflow = inv.addItem(item);
        for (ItemStack rest : overflow.values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), rest);
        }
    }

    /** Grave block was broken: drop the contents + an XP orb, and clear the grave (block already breaking). */
    public void breakGrave(Grave g) {
        Location loc = g.blockLocation();
        if (loc != null && loc.getWorld() != null) {
            Location drop = loc.clone().add(0.5, 0.5, 0.5);
            for (ItemStack it : g.items().values()) {
                if (it != null && !it.getType().isAir()) loc.getWorld().dropItemNaturally(drop, it);
            }
            spawnXpOrb(loc, g.xp());
        }
        removeGrave(g, false); // the BlockBreakEvent removes the block itself
    }

    private void dropAndRemove(Grave g) {
        Location loc = g.blockLocation();
        if (loc != null && loc.getWorld() != null
                && loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) {
            Location drop = loc.clone().add(0.5, 0.5, 0.5);
            for (ItemStack it : g.items().values()) {
                if (it != null && !it.getType().isAir()) loc.getWorld().dropItemNaturally(drop, it);
            }
            spawnXpOrb(loc, g.xp());
            removeGrave(g, true);
        } else {
            store.remove(g.id()); // world/chunk not loaded — just drop the record
        }
    }

    private void expire(Grave g) {
        if (openGraves.contains(g.id())) return; // don't yank a grave out from under someone looting it
        Location loc = g.blockLocation();
        boolean loaded = loc != null && loc.getWorld() != null
                && loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4);
        if (dropOnTimeout) {
            if (!loaded) return; // wait until it's loaded so we can actually drop the items (never lose them)
            dropAndRemove(g);
            Player owner = Bukkit.getPlayer(g.owner());
            if (owner != null) owner.sendMessage(mm.deserialize("<gray>Your grave at <white>" + g.x() + ", "
                    + g.y() + ", " + g.z() + " <gray>expired — its contents dropped there."));
        } else {
            removeGrave(g, loaded);
        }
    }

    /** Removes the hologram + record; also clears the grave block when {@code clearBlock} and the chunk is loaded. */
    public void removeGrave(Grave g, boolean clearBlock) {
        openGraves.remove(g.id());
        removeHologram(g);
        if (clearBlock) {
            Location loc = g.blockLocation();
            if (loc != null && loc.getWorld() != null
                    && loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)
                    && loc.getBlock().getType() == blockMaterial) {
                loc.getBlock().setType(Material.AIR, false);
            }
        }
        store.remove(g.id());
    }

    private void giveXp(Player p, int xp) {
        if (xp > 0) p.giveExp(xp);
    }

    private void spawnXpOrb(Location loc, int xp) {
        if (xp <= 0 || loc.getWorld() == null) return;
        ExperienceOrb orb = loc.getWorld().spawn(loc.clone().add(0.5, 0.5, 0.5), ExperienceOrb.class);
        orb.setExperience(xp);
    }

    // ------------------------------------------------------------------ hologram

    private void spawnHologram(Grave g) {
        Location loc = g.blockLocation();
        if (loc == null || loc.getWorld() == null) return;
        if (!loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) return;
        TextDisplay existing = findHologram(g);
        TextDisplay d = existing != null ? existing
                : loc.getWorld().spawn(loc.clone().add(0.5, 1.2, 0.5), TextDisplay.class, td -> {
            var pdc = td.getPersistentDataContainer();
            pdc.set(holoKey, PersistentDataType.STRING, "true");
            pdc.set(holoIdKey, PersistentDataType.STRING, g.id().toString());
        });
        styleHologram(d);
        d.text(hologramText(g));
    }

    private Component hologramText(Grave g) {
        String cause = g.killerName() != null ? "Slain by " + safe(g.killerName())
                : ("combat log".equals(g.cause()) ? "Logged out in combat" : "Died");
        StringBuilder sb = new StringBuilder("<gradient:#FFD700:#FF8800><b>" + safe(g.ownerName()) + "'s Grave</b></gradient>");
        sb.append("\n<gray>").append(g.itemCount()).append(" items <dark_gray>·<yellow> ").append(g.xp()).append(" XP");
        sb.append("\n<red>").append(cause);
        int prot = protectionRemaining(g);
        if (prot > 0) {
            sb.append("\n<red>🔒 Locked <white>").append(formatDuration(prot));
        }
        if (g.expiresAt() != Long.MAX_VALUE) {
            long secs = Math.max(0, (g.expiresAt() - System.currentTimeMillis()) / 1000L);
            sb.append("\n<dark_gray>Expires in ").append(formatDuration(secs));
        }
        return mm.deserialize(sb.toString());
    }

    private void styleHologram(TextDisplay d) {
        d.setBillboard(Display.Billboard.CENTER);
        d.setSeeThrough(true);
        d.setDefaultBackground(false);
        d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
        d.setAlignment(TextDisplay.TextAlignment.CENTER);
        d.setBrightness(new Display.Brightness(15, 15));
        d.setInvulnerable(true);
        d.setPersistent(true);
        d.setViewRange(2.0f);
        d.setTransformation(new Transformation(
                new Vector3f(), new AxisAngle4f(), new Vector3f(1f, 1f, 1f), new AxisAngle4f()));
    }

    private TextDisplay findHologram(Grave g) {
        Location loc = g.blockLocation();
        if (loc == null || loc.getWorld() == null) return null;
        if (!loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) return null;
        String id = g.id().toString();
        for (Entity e : loc.getWorld().getChunkAt(loc).getEntities()) {
            if (!(e instanceof TextDisplay d)) continue;
            var pdc = d.getPersistentDataContainer();
            if (!"true".equals(pdc.get(holoKey, PersistentDataType.STRING))) continue;
            if (id.equals(pdc.get(holoIdKey, PersistentDataType.STRING))) return d;
        }
        return null;
    }

    private void removeHologram(Grave g) {
        TextDisplay d = findHologram(g);
        if (d != null) d.remove();
    }

    private void refreshLoadedHolograms() {
        for (Grave g : store.all().values()) {
            Location loc = g.blockLocation();
            if (loc != null && loc.getWorld() != null
                    && loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) {
                spawnHologram(g);
            }
        }
    }

    // ------------------------------------------------------------------ reconcile (restart / chunk load)

    public void reconcileAll() {
        for (Grave g : new ArrayList<>(store.all().values())) {
            Location loc = g.blockLocation();
            if (loc == null || loc.getWorld() == null) continue;
            if (!loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) continue;
            ensurePresent(g, loc);
        }
    }

    public void reconcileChunk(World w, int chunkX, int chunkZ) {
        if (w == null) return;
        for (Grave g : new ArrayList<>(store.all().values())) {
            if (!w.getName().equals(g.world()) || !g.inChunk(chunkX, chunkZ)) continue;
            Location loc = g.blockLocation();
            if (loc != null) ensurePresent(g, loc);
        }
    }

    private void ensurePresent(Grave g, Location loc) {
        org.bukkit.block.Block b = loc.getBlock();
        if (b.getType() != blockMaterial) {
            if (b.getType().isAir() || b.isReplaceable()) {
                placeBlock(g, loc); // grave block was removed and the spot is free — restore it (anti-grief)
            } else {
                // Something legitimate now occupies the spot (piston push, /setblock, WorldEdit, an explosion
                // when explosion-protect is off, a rebuild). Never overwrite it — return the loot instead.
                dropAndRemove(g);
                return;
            }
        }
        spawnHologram(g); // spawn if missing, else refresh text
    }

    // ------------------------------------------------------------------ helpers

    /** Formats a duration as {@code 1h 2m 3s}, dropping leading zero units (e.g. {@code 4m 9s}, {@code 45s}). */
    public static String formatDuration(long seconds) {
        if (seconds <= 0) return "0s";
        long h = seconds / 3600;
        long m = (seconds % 3600) / 60;
        long s = seconds % 60;
        StringBuilder sb = new StringBuilder();
        if (h > 0) sb.append(h).append("h ");
        if (h > 0 || m > 0) sb.append(m).append("m ");
        sb.append(s).append('s');
        return sb.toString().trim();
    }

    /** Total experience points a player currently holds (the vanilla level + progress formula). */
    public static int getTotalExperience(Player p) {
        int level = p.getLevel();
        int total = Math.round(p.getExp() * expToNext(level));
        for (int i = 0; i < level; i++) total += expToNext(i);
        return Math.max(0, total);
    }

    private static int expToNext(int level) {
        if (level >= 30) return 112 + (level - 30) * 9;
        if (level >= 15) return 37 + (level - 15) * 5;
        return 7 + level * 2;
    }

    private static boolean isEmpty(ItemStack it) {
        return it == null || it.getType().isAir();
    }

    private ItemStack pane(Material mat, String miniName) {
        return named(mat, miniName, null);
    }

    private ItemStack named(Material mat, String miniName, List<String> miniLore) {
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.displayName(mm.deserialize("<!italic>" + miniName));
            if (miniLore != null) {
                List<Component> lore = new ArrayList<>();
                for (String line : miniLore) lore.add(mm.deserialize("<!italic>" + line));
                meta.lore(lore);
            }
            it.setItemMeta(meta);
        }
        return it;
    }

    private Material material(String name, Material def) {
        if (name == null) return def;
        try {
            return Material.valueOf(name.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning("Graves: unknown block material '" + name + "' — using " + def + ".");
            return def;
        }
    }

    private static String safe(String s) {
        return s == null ? "?" : s.replace("<", "").replace(">", "");
    }
}
