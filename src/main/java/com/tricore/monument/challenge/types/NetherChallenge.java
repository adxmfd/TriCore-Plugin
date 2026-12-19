package com.tricore.monument.challenge.types;

import com.tricore.monument.challenge.ChallengeManager;
import com.tricore.monument.challenge.RelicChallenge;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Blaze;
import org.bukkit.entity.Player;
import org.bukkit.entity.WitherSkeleton;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDeathEvent;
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
 * Relic of the Nether — <b>The Infernal Gauntlet</b>, a three-phase expedition:
 * <ol>
 *   <li><b>Fortress</b> — slay enough Blazes + Wither Skeletons inside a Nether Fortress to earn a Fortress Fragment.</li>
 *   <li><b>Bastion</b> — loot a Bastion treasure room to earn a Bastion Fragment.</li>
 *   <li><b>The Infernal</b> — <b>use</b> a fragment while holding BOTH, anywhere in the Nether, to summon THE INFERNAL.</li>
 * </ol>
 * The boss awards the relic on death (once). Fragments are PDC-tagged custom items. No altar — the summon is
 * item-use in the Nether (works for Bedrock/Floodgate players too).
 */
public final class NetherChallenge implements RelicChallenge, Listener {

    public static final String RELIC = "nether";

    private final ChallengeManager cm;
    private final NamespacedKey fragmentKey;
    private boolean registered;
    private Boolean fortressApi; // null = untested; caches whether the structure API works

    public NetherChallenge(ChallengeManager cm) {
        this.cm = cm;
        this.fragmentKey = new NamespacedKey(cm.plugin(), "monument_fragment");
    }

    @Override
    public String relicId() {
        return RELIC;
    }

    @Override
    public String displayName() {
        return "The Infernal Gauntlet";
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

    // ------------------------------------------------------------------ Phase I: Fortress kills

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onKill(EntityDeathEvent event) {
        if (isObjectiveComplete() || cm.progress().isAwarded(RELIC)) return;
        if (cm.bossManager() != null && cm.bossManager().anyActive("infernal")) return; // no re-earning mid-fight
        Player killer = event.getEntity().getKiller();
        if (killer == null) return; // must be a player kill
        boolean blaze = event.getEntity() instanceof Blaze;
        boolean wither = event.getEntity() instanceof WitherSkeleton;
        if (!blaze && !wither) return;
        if (!inFortress(event.getEntity().getLocation())) return;

        int need1 = cfgInt("fortress-blazes", 30);
        int need2 = cfgInt("fortress-wither-skeletons", 20);
        int blazes = blaze ? cm.progress().addInt(RELIC, "blazes", 1) : cm.progress().getInt(RELIC, "blazes", 0);
        int withers = wither ? cm.progress().addInt(RELIC, "withers", 1) : cm.progress().getInt(RELIC, "withers", 0);
        cm.refreshDisplay(RELIC);

        if (blazes >= need1 && withers >= need2) {
            // Only ONE Fortress Fragment exists server-wide at a time. Gating on "is one currently held" (not a
            // sticky phase flag) means a lost/destroyed fragment self-heals: the next Fortress kill re-earns it.
            if (anyoneHolds("fortress")) return;
            cm.progress().setBoolean(RELIC, "phase1", true); // display/announce marker only
            cm.announce("<gold>✦ Infernal Gauntlet — <white>Phase I complete</white>! The <red>Fortress Fragment</red> is yours.");
            give(killer, createFragment("fortress", "Fortress Fragment"));
        } else if (blaze || wither) {
            killer.sendActionBar(cm.mm().deserialize("<gray>Fortress: <red>" + Math.min(blazes, need1) + "/" + need1
                    + " Blazes</red>, <dark_gray>" + Math.min(withers, need2) + "/" + need2 + " Wither Skeletons"));
        }
    }

    // ------------------------------------------------------------------ Phase II: Bastion treasure

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLoot(LootGenerateEvent event) {
        if (isObjectiveComplete() || cm.progress().isAwarded(RELIC)) return;
        if (cm.bossManager() != null && cm.bossManager().anyActive("infernal")) return; // no re-earning mid-fight
        if (anyoneHolds("bastion")) return; // only ONE Bastion Fragment out at a time (self-heals if lost)
        if (event.getLootTable() == null || event.getLootTable().getKey() == null) return;
        String key = event.getLootTable().getKey().getKey().toLowerCase(Locale.ROOT);
        boolean treasure = key.contains("bastion_treasure");
        boolean anyBastion = key.contains("bastion") && cfgBool("any-bastion", false);
        if (!treasure && !anyBastion) return;
        if (ThreadLocalRandom.current().nextDouble() >= cfgDouble("bastion-fragment-chance", 0.06)) return;
        // Only mark the phase + announce once the fragment is actually placed (some loot lists are immutable).
        boolean added;
        try {
            event.getLoot().add(createFragment("bastion", "Bastion Fragment"));
            added = true;
        } catch (Throwable ignored) {
            added = false;
        }
        if (!added) return;
        cm.progress().setBoolean(RELIC, "phase2", true); // display/announce marker only
        cm.announce("<gold>✦ Infernal Gauntlet — <white>Phase II complete</white>! A <dark_purple>Bastion Fragment</dark_purple> lies in the treasure.");
        cm.refreshDisplay(RELIC);
    }

    // ------------------------------------------------------------------ Phase III: summon THE INFERNAL

    /**
     * Summon THE INFERNAL by <b>using</b> a fragment while holding BOTH — anywhere in the Nether, no altar.
     * Accepts a right-click on air or a block so Bedrock/Floodgate players (whose item-use maps to
     * RIGHT_CLICK_AIR via Geyser) can trigger it too. Only works in the Nether.
     */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onUse(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return; // main hand only (avoid double-fire)
        Action a = event.getAction();
        if (a != Action.RIGHT_CLICK_AIR && a != Action.RIGHT_CLICK_BLOCK) return;
        if (fragmentId(event.getItem()) == null) return; // only react when using an Infernal fragment

        event.setCancelled(true);
        Player p = event.getPlayer();
        if (ChallengeManager.ignore(p)) return; // spectators can't summon the Infernal
        if (p.getWorld().getEnvironment() != World.Environment.NETHER) {
            p.sendMessage(cm.mm().deserialize("<red>The Infernal can only be summoned in the Nether."));
            return;
        }
        if (cm.progress().isAwarded(RELIC) || isObjectiveComplete()) {
            p.sendActionBar(cm.mm().deserialize("<gray>The Infernal has already been vanquished."));
            return;
        }
        if (cm.bossManager() != null && cm.bossManager().anyActive("infernal")) {
            p.sendActionBar(cm.mm().deserialize("<red>The Infernal already walks the world!"));
            return;
        }
        if (!hasFragment(p, "fortress") || !hasFragment(p, "bastion")) {
            p.sendMessage(cm.mm().deserialize("<red>You must hold both the Fortress Fragment and the Bastion Fragment."));
            return;
        }
        if (cm.bossManager() == null) {
            p.sendMessage(cm.mm().deserialize("<red>The boss system is unavailable."));
            return;
        }
        // Spawn FIRST; only consume the fragments once the boss is actually in the world, so a blocked/failed
        // spawn (e.g. a region that denies mob spawning) never destroys the one-time Fortress Fragment.
        Location spawn = summonSpot(p);
        int participants = (int) spawn.getWorld().getNearbyEntities(spawn, 30, 30, 30).stream()
                .filter(e -> e instanceof Player).count();
        boolean spawned;
        try {
            spawned = cm.bossManager().spawn("infernal", spawn, Math.max(1, participants), p) != null;
        } catch (Throwable t) {
            spawned = false;
        }
        if (!spawned) {
            p.sendMessage(cm.mm().deserialize("<red>The Infernal could not be summoned here — try somewhere more open."));
            return; // fragments kept so the player can retry
        }
        consumeFragment(p, "fortress");
        consumeFragment(p, "bastion");
        cm.announce("<dark_red><b>The fragments burn together…</b>");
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

    @Override
    public void onBossFailed() {
        // The Infernal wiped the party and despawned: the consumed fragments are gone, so re-open both fragment
        // phases (the Blaze/Wither kill counts are kept) — the next Fortress kill re-earns the Fortress Fragment
        // and a Bastion treasure can drop a new Bastion Fragment, letting players mount another attempt.
        cm.progress().setBoolean(RELIC, "phase1", false);
        cm.progress().setBoolean(RELIC, "phase2", false);
        cm.refreshDisplay(RELIC);
    }

    /** True if any online player currently holds the given fragment ("fortress"/"bastion") — one exists at a time. */
    private boolean anyoneHolds(String id) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (hasFragment(p, id)) return true;
        }
        return false;
    }

    @Override
    public int progressCurrent() {
        int n = 0;
        if (phase1Done()) n++;
        if (phase2Done()) n++;
        if (isObjectiveComplete()) n++;
        return n;
    }

    @Override
    public int progressTarget() {
        return 3;
    }

    @Override
    public List<Component> statusLines(boolean reveal) {
        List<Component> out = new ArrayList<>();
        out.add(cm.mm().deserialize("<gray>" + cm.howTo(RELIC)));
        out.add(line(phase1Done(), "Phase I — Fortress (Blazes " + cm.progress().getInt(RELIC, "blazes", 0) + "/"
                + cfgInt("fortress-blazes", 30) + ", Wither Skeletons " + cm.progress().getInt(RELIC, "withers", 0)
                + "/" + cfgInt("fortress-wither-skeletons", 20) + ")"));
        out.add(line(phase2Done(), "Phase II — Bastion treasure fragment"));
        out.add(line(isObjectiveComplete(), "Phase III — Use both fragments in the Nether to summon & defeat THE INFERNAL"));
        return out;
    }

    private Component line(boolean done, String text) {
        return cm.mm().deserialize((done ? "<green>✓ " : "<yellow>• ") + text);
    }

    // ------------------------------------------------------------------ fragments

    /** Admin helper: build an Infernal Gauntlet fragment by id ("fortress" or "bastion"), or null if unknown. */
    public ItemStack createFragmentItem(String id) {
        if (id == null) return null;
        return switch (id.toLowerCase(Locale.ROOT)) {
            case "fortress" -> createFragment("fortress", "Fortress Fragment");
            case "bastion" -> createFragment("bastion", "Bastion Fragment");
            default -> null;
        };
    }

    private ItemStack createFragment(String id, String name) {
        ItemStack item = new ItemStack("fortress".equals(id) ? Material.BLAZE_ROD : Material.ECHO_SHARD);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(cm.mm().deserialize("<gradient:#FF6600:#FFCC00><b>" + name + "</b></gradient>")
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(cm.mm().deserialize("<gray>An Infernal Gauntlet fragment.").decoration(TextDecoration.ITALIC, false),
                cm.mm().deserialize("<dark_gray>Use both in the Nether to summon THE INFERNAL.").decoration(TextDecoration.ITALIC, false)));
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(fragmentKey, PersistentDataType.STRING, id);
        item.setItemMeta(meta);
        return item;
    }

    private String fragmentId(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return null;
        return item.getItemMeta().getPersistentDataContainer().get(fragmentKey, PersistentDataType.STRING);
    }

    private boolean hasFragment(Player p, String id) {
        for (ItemStack it : p.getInventory().getContents()) {
            if (id.equals(fragmentId(it))) return true;
        }
        return false;
    }

    private void consumeFragment(Player p, String id) {
        for (ItemStack it : p.getInventory().getContents()) {
            if (id.equals(fragmentId(it))) {
                int amt = it.getAmount();
                if (amt <= 1) it.setAmount(0);
                else it.setAmount(amt - 1);
                return;
            }
        }
    }

    private void give(Player p, ItemStack item) {
        p.getInventory().addItem(item).values().forEach(rest -> p.getWorld().dropItemNaturally(p.getLocation(), rest));
    }

    // ------------------------------------------------------------------ fortress detection

    private boolean inFortress(Location loc) {
        World w = loc.getWorld();
        if (w == null || w.getEnvironment() != World.Environment.NETHER) return false;
        if (Boolean.FALSE.equals(fortressApi)) return true; // API unavailable earlier → accept Nether kills
        try {
            var reg = io.papermc.paper.registry.RegistryAccess.registryAccess()
                    .getRegistry(io.papermc.paper.registry.RegistryKey.STRUCTURE);
            org.bukkit.generator.structure.Structure fortress = reg.get(NamespacedKey.minecraft("fortress"));
            if (fortress == null) {
                fortressApi = false;
                return true;
            }
            fortressApi = true;
            var results = w.getStructures(loc.getBlockX() >> 4, loc.getBlockZ() >> 4, fortress);
            for (var gs : results) {
                if (gs.getBoundingBox().contains(loc.getX(), loc.getY(), loc.getZ())) return true;
            }
            return false;
        } catch (Throwable t) {
            fortressApi = false; // structure API not present on this build — fall back to "in the Nether"
            return true;
        }
    }

    // ------------------------------------------------------------------ config

    private ConfigurationSection cfg() {
        return cm.challengeConfig(RELIC);
    }

    private boolean phase1Done() {
        return cm.progress().getBoolean(RELIC, "phase1", false);
    }

    private boolean phase2Done() {
        return cm.progress().getBoolean(RELIC, "phase2", false);
    }

    private int cfgInt(String key, int def) {
        ConfigurationSection c = cfg();
        return c == null ? def : c.getInt(key, def);
    }

    private double cfgDouble(String key, double def) {
        ConfigurationSection c = cfg();
        return c == null ? def : c.getDouble(key, def);
    }

    private boolean cfgBool(String key, boolean def) {
        ConfigurationSection c = cfg();
        return c == null ? def : c.getBoolean(key, def);
    }
}
