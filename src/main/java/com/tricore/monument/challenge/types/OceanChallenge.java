package com.tricore.monument.challenge.types;

import com.tricore.monument.challenge.ChallengeManager;
import com.tricore.monument.challenge.RelicChallenge;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ElderGuardian;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/**
 * Relic of the Ocean — <b>Monument Siege</b>. Phase I: slay three Elder Guardians; on the third kill a
 * <b>Heart of the Tides</b> summon item drops. Phase II: <b>use it while in water</b> (no altar) to raise THE
 * DROWNED ADMIRAL, which awards the relic on death. Only ONE Heart of the Tides exists server-wide at a time
 * (managed by {@link ChallengeManager#summonItemOut}). If every player fighting the Admiral dies it despawns and
 * a fresh set of three Elder Guardians must be slain. The item works for Bedrock/Floodgate players too.
 */
public final class OceanChallenge implements RelicChallenge, Listener {

    public static final String RELIC = "ocean";

    private final ChallengeManager cm;
    private final NamespacedKey heartKey;
    private boolean registered;

    public OceanChallenge(ChallengeManager cm) {
        this.cm = cm;
        this.heartKey = new NamespacedKey(cm.plugin(), "monument_tide_heart");
    }

    @Override
    public String relicId() {
        return RELIC;
    }

    @Override
    public String displayName() {
        return "Monument Siege";
    }

    @Override
    public void enable() {
        if (!registered) {
            Bukkit.getPluginManager().registerEvents(this, cm.plugin());
            registered = true;
        }
    }

    @Override
    public void disable() {
        if (registered) {
            HandlerList.unregisterAll(this);
            registered = false;
        }
    }

    // ------------------------------------------------------------------ Phase I: Elder Guardians → summon item

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onKill(EntityDeathEvent event) {
        if (!(event.getEntity() instanceof ElderGuardian)) return;
        if (event.getEntity().getKiller() == null) return;
        if (isObjectiveComplete() || cm.progress().isAwarded(RELIC)) return;
        // While a Heart is already out there (someone holds it) or the Admiral is up, kills don't earn a second.
        if (cm.summonItemOut(RELIC)) return;
        if (cm.bossManager() != null && cm.bossManager().anyActive("admiral")) return;

        int need = cfgInt("elder-guardians", 3);
        int killed = cm.progress().addInt(RELIC, "guardians", 1);
        cm.refreshDisplay(RELIC);
        if (killed < need) {
            cm.announce("<aqua>An Elder Guardian falls! <white>(" + killed + "/" + need
                    + ") <gray>The Monument Siege continues…");
            return;
        }
        // Third guardian down — drop the Heart of the Tides and reset the counter for the next one.
        cm.progress().setInt(RELIC, "guardians", 0);
        cm.setSummonItemOut(RELIC, true);
        Location where = event.getEntity().getLocation();
        if (where.getWorld() != null) {
            where.getWorld().dropItemNaturally(where, createHeart());
            where.getWorld().spawnParticle(org.bukkit.Particle.BUBBLE, where.clone().add(0, 1, 0),
                    40, 0.4, 0.6, 0.4, 0.05);
        }
        cm.announce("<blue><b>The tide answers…</b> <aqua>A <white>Heart of the Tides</white> surfaces! "
                + "<gray>Use it while in water to raise THE DROWNED ADMIRAL.");
    }

    // ------------------------------------------------------------------ Phase II: summon THE DROWNED ADMIRAL

    /**
     * Raise THE DROWNED ADMIRAL by <b>using the Heart of the Tides while in water</b> — no altar. Accepts a
     * right-click on air or a block so Bedrock/Floodgate players (whose item-use maps to RIGHT_CLICK_AIR via
     * Geyser) can trigger it too.
     */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onUse(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return; // main hand only (avoid double-fire)
        Action a = event.getAction();
        if (a != Action.RIGHT_CLICK_AIR && a != Action.RIGHT_CLICK_BLOCK) return;
        if (!isHeart(event.getItem())) return; // only react when using the Heart of the Tides

        event.setCancelled(true);
        Player p = event.getPlayer();
        if (ChallengeManager.ignore(p)) return; // spectators can't summon the Admiral
        if (isObjectiveComplete() || cm.progress().isAwarded(RELIC)) {
            p.sendActionBar(cm.mm().deserialize("<gray>The Drowned Admiral has already been vanquished."));
            return;
        }
        if (cm.bossManager() != null && cm.bossManager().anyActive("admiral")) {
            p.sendActionBar(cm.mm().deserialize("<aqua>The Drowned Admiral already rides the tide!"));
            return;
        }
        if (!inWater(p)) {
            p.sendMessage(cm.mm().deserialize("<aqua>The Heart of the Tides only answers <white>in water</white>."));
            return;
        }
        if (cm.bossManager() == null) {
            p.sendMessage(cm.mm().deserialize("<red>The boss system is unavailable."));
            return;
        }
        // Spawn FIRST; only consume the Heart once the Admiral is actually in the world.
        Location spawn = summonSpot(p);
        int participants = (int) spawn.getWorld().getNearbyEntities(spawn, 30, 30, 30).stream()
                .filter(e -> e instanceof Player).count();
        boolean spawned;
        try {
            spawned = cm.bossManager().spawn("admiral", spawn, Math.max(1, participants), p) != null;
        } catch (Throwable t) {
            spawned = false;
        }
        if (!spawned) {
            p.sendMessage(cm.mm().deserialize("<red>The Admiral could not rise here — try more open water."));
            return; // Heart kept so the player can retry
        }
        consumeHeart(p);
        cm.setSummonItemOut(RELIC, false); // item spent — a fresh one can be earned if this attempt fails
        cm.announce("<blue><b>The waters churn…</b> <aqua>THE DROWNED ADMIRAL answers the siege!");
    }

    /** A spawn point a few blocks in front of the player (so the boss never spawns inside them). */
    private Location summonSpot(Player p) {
        Location base = p.getLocation();
        Vector dir = base.getDirection().setY(0);
        if (dir.lengthSquared() < 1.0e-6) dir = new Vector(0, 0, 1);
        Location spot = base.clone().add(dir.normalize().multiply(3));
        spot.setY(base.getY());
        spot.setPitch(0);
        spot.setYaw(0);
        return spot;
    }

    /** True if the player is submerged / standing in water. */
    private boolean inWater(Player p) {
        if (p.isInWater()) return true;
        Material feet = p.getLocation().getBlock().getType();
        Material eyes = p.getEyeLocation().getBlock().getType();
        return feet == Material.WATER || eyes == Material.WATER;
    }

    // ------------------------------------------------------------------ RelicChallenge

    @Override
    public boolean isObjectiveComplete() {
        return cm.progress().isComplete(RELIC);
    }

    @Override
    public void forceComplete() {
        cm.onObjectiveComplete(RELIC, null);
    }

    @Override
    public void reset() {
        // progress wiped by the manager
    }

    /**
     * Event-based lock release: if the one Heart of the Tides is destroyed/despawns as a dropped item (lava,
     * void, explosion, the 5-minute despawn timer…), free the summon lock so a fresh one can be earned. A Heart
     * that is HELD or STORED in a container never becomes a removed entity, so this never frees a safely-kept one.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onItemRemoved(EntityRemoveEvent event) {
        if (!cm.summonItemOut(RELIC)) return;
        if (!(event.getEntity() instanceof Item item)) return;
        if (ChallengeManager.isSummonItemLost(event.getCause()) && isHeart(item.getItemStack())) {
            cm.setSummonItemOut(RELIC, false);
        }
    }

    @Override
    public int progressCurrent() {
        if (isObjectiveComplete()) return 2;
        boolean bossUp = cm.bossManager() != null && cm.bossManager().anyActive("admiral");
        return (cm.summonItemOut(RELIC) || bossUp) ? 1 : 0;
    }

    @Override
    public int progressTarget() {
        return 2;
    }

    @Override
    public List<Component> statusLines(boolean reveal) {
        List<Component> out = new ArrayList<>();
        out.add(cm.mm().deserialize("<gray>" + cm.howTo(RELIC)));
        int need = cfgInt("elder-guardians", 3);
        boolean phase1 = cm.summonItemOut(RELIC)
                || (cm.bossManager() != null && cm.bossManager().anyActive("admiral"))
                || isObjectiveComplete();
        if (phase1) {
            out.add(cm.mm().deserialize("<green>✓ Phase I — Slay 3 Elder Guardians"));
        } else {
            int killed = Math.min(need, cm.progress().getInt(RELIC, "guardians", 0));
            out.add(cm.mm().deserialize("<yellow>• Phase I — Elder Guardians " + killed + "/" + need
                    + " <gray>(the 3rd drops the Heart of the Tides)"));
        }
        out.add(cm.mm().deserialize((isObjectiveComplete() ? "<green>✓ " : "<yellow>• ")
                + "Phase II — Use the Heart of the Tides in water to defeat THE DROWNED ADMIRAL"));
        return out;
    }

    // ------------------------------------------------------------------ Heart of the Tides (summon item)

    private ItemStack createHeart() {
        ItemStack item = new ItemStack(Material.HEART_OF_THE_SEA);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(cm.mm().deserialize("<gradient:#1E90FF:#7FFFD4><b>Heart of the Tides</b></gradient>")
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                cm.mm().deserialize("<gray>The ocean's fury, bound in pearl.").decoration(TextDecoration.ITALIC, false),
                cm.mm().deserialize("<dark_gray>Use it while in water to raise THE DROWNED ADMIRAL.").decoration(TextDecoration.ITALIC, false)));
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(heartKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private boolean isHeart(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return false;
        Byte b = item.getItemMeta().getPersistentDataContainer().get(heartKey, PersistentDataType.BYTE);
        return b != null && b == (byte) 1;
    }

    private void consumeHeart(Player p) {
        for (ItemStack it : p.getInventory().getContents()) {
            if (isHeart(it)) {
                int amt = it.getAmount();
                if (amt <= 1) it.setAmount(0);
                else it.setAmount(amt - 1);
                return;
            }
        }
    }

    // ------------------------------------------------------------------ config

    private int cfgInt(String key, int def) {
        ConfigurationSection c = cm.challengeConfig(RELIC);
        return c == null ? def : c.getInt(key, def);
    }
}
