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
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Relic of the Depths — a Deep Dark expedition. Recover an <b>Echoing Shard</b> from an Ancient City's loot, then
 * <b>use it anywhere</b> (no altar) to awaken THE FORGOTTEN WARDEN — an enhanced Warden that also summons sculk
 * parasites. Surviving and defeating it awards the relic. The shard's use works for Bedrock/Floodgate players too.
 */
public final class DepthsChallenge implements RelicChallenge, Listener {

    public static final String RELIC = "depths";

    private final ChallengeManager cm;
    private final NamespacedKey shardKey;
    private boolean registered;

    public DepthsChallenge(ChallengeManager cm) {
        this.cm = cm;
        this.shardKey = new NamespacedKey(cm.plugin(), "monument_echo_shard");
    }

    @Override
    public String relicId() {
        return RELIC;
    }

    @Override
    public String displayName() {
        return "The Deep Dark";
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

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLoot(LootGenerateEvent event) {
        if (isObjectiveComplete() || cm.progress().isAwarded(RELIC)) return;
        if (cm.summonItemOut(RELIC)) return; // only ONE Echoing Shard exists server-wide at a time
        if (cm.bossManager() != null && cm.bossManager().anyActive("warden")) return;
        if (event.getLootTable() == null || event.getLootTable().getKey() == null) return;
        String key = event.getLootTable().getKey().getKey().toLowerCase(Locale.ROOT);
        if (!key.contains("ancient_city")) return;
        if (ThreadLocalRandom.current().nextDouble() >= cfgDouble("shard-loot-chance", 0.08)) return;
        try {
            event.getLoot().add(createShard());
        } catch (Throwable ignored) {
            return;
        }
        cm.setSummonItemOut(RELIC, true);
        if (!cm.progress().getBoolean(RELIC, "phase1", false)) {
            cm.progress().setBoolean(RELIC, "phase1", true);
            cm.announce("<dark_aqua>An <white>Echoing Shard</white> hums within the Ancient City. Use it anywhere to awaken the Warden.");
            cm.refreshDisplay(RELIC);
        }
    }

    /**
     * Awaken THE FORGOTTEN WARDEN by <b>using</b> the Echoing Shard anywhere — no altar. Accepts both a
     * right-click on air and on a block so it works for Bedrock/Floodgate players too (Geyser maps a Bedrock
     * item-use to RIGHT_CLICK_AIR).
     */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onUse(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return; // main hand only (avoid double-fire)
        Action a = event.getAction();
        if (a != Action.RIGHT_CLICK_AIR && a != Action.RIGHT_CLICK_BLOCK) return;
        if (!isShard(event.getItem())) return; // only react when actually using the shard

        event.setCancelled(true);
        Player p = event.getPlayer();
        if (ChallengeManager.ignore(p)) return; // spectators can't summon the Warden
        if (isObjectiveComplete() || cm.progress().isAwarded(RELIC)) {
            p.sendActionBar(cm.mm().deserialize("<gray>The Warden has already been laid to rest."));
            return;
        }
        if (cm.bossManager() != null && cm.bossManager().anyActive("warden")) {
            p.sendActionBar(cm.mm().deserialize("<dark_aqua>The Warden already stalks the dark!"));
            return;
        }
        if (cm.bossManager() == null) {
            p.sendMessage(cm.mm().deserialize("<red>The boss system is unavailable."));
            return;
        }
        // Spawn FIRST; only consume the shard once the Warden is actually in the world (a blocked spawn shouldn't
        // eat the shard — though it is re-lootable from Ancient Cities anyway).
        Location spawn = summonSpot(p);
        int participants = (int) spawn.getWorld().getNearbyEntities(spawn, 30, 30, 30).stream()
                .filter(e -> e instanceof Player).count();
        boolean spawned;
        try {
            spawned = cm.bossManager().spawn("warden", spawn, Math.max(1, participants), p) != null;
        } catch (Throwable t) {
            spawned = false;
        }
        if (!spawned) {
            p.sendMessage(cm.mm().deserialize("<red>The Warden could not be awakened here — try somewhere more open."));
            return; // shard kept so the player can retry
        }
        consumeShard(p);
        cm.setSummonItemOut(RELIC, false); // shard spent — a fresh one can drop if this attempt fails
        cm.announce("<dark_aqua><b>The shard shatters…</b> the sculk stirs.");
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
     * Event-based lock release: if the one Echoing Shard is destroyed/despawns as a dropped item, free the summon
     * lock so a fresh one can drop. A shard HELD or STORED in a container never becomes a removed entity, so a
     * safely-kept shard keeps its lock and no duplicate is ever seeded.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onItemRemoved(EntityRemoveEvent event) {
        if (!cm.summonItemOut(RELIC)) return;
        if (!(event.getEntity() instanceof Item item)) return;
        if (ChallengeManager.isSummonItemLost(event.getCause()) && isShard(item.getItemStack())) {
            cm.setSummonItemOut(RELIC, false);
        }
    }

    @Override
    public int progressCurrent() {
        int n = 0;
        if (cm.progress().getBoolean(RELIC, "phase1", false)) n++;
        if (isObjectiveComplete()) n++;
        return n;
    }

    @Override
    public int progressTarget() {
        return 2;
    }

    @Override
    public List<Component> statusLines(boolean reveal) {
        List<Component> out = new ArrayList<>();
        out.add(cm.mm().deserialize("<gray>" + cm.howTo(RELIC)));
        out.add(cm.mm().deserialize((cm.progress().getBoolean(RELIC, "phase1", false) ? "<green>✓ " : "<yellow>• ")
                + "Recover an Echoing Shard from an Ancient City"));
        out.add(cm.mm().deserialize((isObjectiveComplete() ? "<green>✓ " : "<yellow>• ")
                + "Use the Echoing Shard anywhere to awaken and defeat THE FORGOTTEN WARDEN"));
        return out;
    }

    // ------------------------------------------------------------------ shard item

    private ItemStack createShard() {
        ItemStack item = new ItemStack(Material.ECHO_SHARD);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(cm.mm().deserialize("<gradient:#1FA3A3:#7FFFD4><b>Echoing Shard</b></gradient>")
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(cm.mm().deserialize("<gray>It pulses with the Deep Dark.").decoration(TextDecoration.ITALIC, false),
                cm.mm().deserialize("<dark_gray>Use it anywhere to awaken the Warden.").decoration(TextDecoration.ITALIC, false)));
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(shardKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private boolean isShard(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return false;
        Byte b = item.getItemMeta().getPersistentDataContainer().get(shardKey, PersistentDataType.BYTE);
        return b != null && b == (byte) 1;
    }

    private boolean hasShard(Player p) {
        for (ItemStack it : p.getInventory().getContents()) {
            if (isShard(it)) return true;
        }
        return false;
    }

    private void consumeShard(Player p) {
        for (ItemStack it : p.getInventory().getContents()) {
            if (isShard(it)) {
                int amt = it.getAmount();
                if (amt <= 1) it.setAmount(0);
                else it.setAmount(amt - 1);
                return;
            }
        }
    }

    private double cfgDouble(String key, double def) {
        ConfigurationSection c = cm.challengeConfig(RELIC);
        return c == null ? def : c.getDouble(key, def);
    }
}
