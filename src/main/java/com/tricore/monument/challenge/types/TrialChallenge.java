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
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Item;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Relic of Trials — <b>The Final Trial</b>. The hardest normal relic (prerequisites: Combat + Depths). Right-
 * click the Trial altar to begin a multi-wave PvE gauntlet in the arena; clear every wave and THE TRIALMASTER
 * appears as the finale. Defeating it awards the relic. The gauntlet is a live session (not persisted mid-run);
 * only completion persists. Waves + arena are configurable.
 */
public final class TrialChallenge implements RelicChallenge, Listener {

    public static final String RELIC = "trial";

    private static final List<String> DEFAULT_WAVES = List.of(
            "ZOMBIE:8,SKELETON:4",
            "SKELETON:6,STRAY:4",
            "BREEZE:5",
            "VINDICATOR:3,WITCH:2",
            "BLAZE:3,DROWNED:3,PILLAGER:2");

    private final ChallengeManager cm;
    private final NamespacedKey trialMobKey;
    private final NamespacedKey totemKey;
    private boolean registered;
    private BukkitTask task;

    // transient run state
    private boolean active;
    private Location arena; // where the current gauntlet is running (the summoner's location)
    private int wave;
    private final Set<UUID> alive = new LinkedHashSet<>();
    private long nextWaveAt;
    private long gauntletStartedAt; // for the hard-timeout abandonment guard
    private long abandonedSince;    // when the arena first became empty (0 = someone is present)

    public TrialChallenge(ChallengeManager cm) {
        this.cm = cm;
        this.trialMobKey = new NamespacedKey(cm.plugin(), "monument_trial_mob");
        this.totemKey = new NamespacedKey(cm.plugin(), "monument_trial_totem");
    }

    @Override
    public String relicId() {
        return RELIC;
    }

    @Override
    public String displayName() {
        return "The Final Trial";
    }

    @Override
    public void enable() {
        if (!registered) {
            Bukkit.getPluginManager().registerEvents(this, cm.plugin());
            registered = true;
        }
        if (task == null) {
            task = Bukkit.getScheduler().runTaskTimer(cm.plugin(), this::tick, 20L, 20L);
        }
    }

    @Override
    public void disable() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (registered) {
            HandlerList.unregisterAll(this);
            registered = false;
        }
        clearArena();
        active = false;
    }

    // ------------------------------------------------------------------ start

    /**
     * Begin the gauntlet by <b>using</b> a Trial Totem anywhere — no altar. Works for Bedrock/Floodgate players
     * too (accepts a right-click on air or a block, which is how Geyser delivers a Bedrock item-use). The arena is
     * centred on the summoner, and the prerequisites (Combat + Depths inserted) are enforced.
     */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onUse(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return; // main hand only (avoid double-fire)
        Action a = event.getAction();
        if (a != Action.RIGHT_CLICK_AIR && a != Action.RIGHT_CLICK_BLOCK) return;
        if (!isTotem(event.getItem())) return;

        event.setCancelled(true);
        Player p = event.getPlayer();
        if (ChallengeManager.ignore(p)) return; // spectators can't start the Final Trial
        if (!cm.prerequisitesMet(RELIC)) {
            p.sendMessage(cm.mm().deserialize("<red>The Final Trial is locked until you place: <white>"
                    + String.join(", ", cm.prerequisites(RELIC))));
            return;
        }
        if (isObjectiveComplete() || cm.progress().isAwarded(RELIC)) {
            p.sendActionBar(cm.mm().deserialize("<gray>The Final Trial has already been conquered."));
            return;
        }
        if (active || (cm.bossManager() != null && cm.bossManager().anyActive("trialmaster"))) {
            p.sendActionBar(cm.mm().deserialize("<red>The Trial is already underway!"));
            return;
        }
        beginGauntlet(p.getLocation());
        consumeTotem(p); // consume only after the gauntlet has actually started
        cm.setSummonItemOut(RELIC, false); // totem spent — a fresh one can drop if this attempt fails
    }

    private void beginGauntlet(Location where) {
        active = true;
        arena = where.clone();
        wave = 0;
        alive.clear();
        nextWaveAt = 0;
        gauntletStartedAt = System.currentTimeMillis();
        abandonedSince = 0;
        cm.announce("<light_purple><b>✦ THE FINAL TRIAL BEGINS ✦</b> <white>Survive every wave!");
        spawnWave(0);
    }

    // ------------------------------------------------------------------ driver

    private void tick() {
        if (!active) return;
        // Abandonment guard: if everyone leaves/dies mid-waves (the wave mobs aren't a MonumentBoss, so the
        // boss framework's fail path can't apply yet), end the run so `active` can't get stuck true — which would
        // otherwise block every future Trial Totem drop and soft-lock the relic for the session.
        long now = System.currentTimeMillis();
        if (anyParticipantPresent()) abandonedSince = 0;
        else if (abandonedSince == 0) abandonedSince = now;
        long graceMs = Math.max(0, cfgInt("abandon-grace-seconds", 60)) * 1000L;
        long hardMs = Math.max(0, cfgInt("gauntlet-timeout-seconds", 1800)) * 1000L;
        if ((abandonedSince > 0 && now - abandonedSince >= graceMs) || (hardMs > 0 && now - gauntletStartedAt >= hardMs)) {
            abandonGauntlet();
            return;
        }
        alive.removeIf(id -> {
            Entity e = Bukkit.getEntity(id);
            return e == null || e.isDead() || !e.isValid();
        });
        if (!alive.isEmpty()) return;
        if (System.currentTimeMillis() < nextWaveAt) return;

        List<String> waves = waves();
        if (wave < waves.size()) {
            spawnWave(wave);
            return;
        }
        // All waves cleared → summon the Trialmaster.
        active = false;
        if (arena == null || arena.getWorld() == null || cm.bossManager() == null) return;
        int participants = (int) arena.getWorld().getNearbyEntities(arena, 40, 40, 40).stream()
                .filter(e -> e instanceof Player).count();
        cm.announce("<light_purple><b>The waves are broken…</b> <white>THE TRIALMASTER approaches!");
        com.tricore.monument.boss.MonumentBoss boss =
                cm.bossManager().spawn("trialmaster", arena.clone().add(0.5, 1, 0.5), Math.max(1, participants));
        // Seed everyone present into its attacker pool so it hunts them and despawns if they all die.
        if (boss != null) {
            for (Entity e : arena.getWorld().getNearbyEntities(arena, 40, 40, 40)) {
                if (e instanceof Player pl) boss.addAttacker(pl);
            }
        }
    }

    private void spawnWave(int index) {
        List<String> waves = waves();
        if (index >= waves.size()) return;
        if (arena == null || arena.getWorld() == null) return;
        World w = arena.getWorld();
        double radius = cfgDouble("arena-radius", 10);
        for (String token : waves.get(index).split(",")) {
            String[] parts = token.trim().split(":");
            if (parts.length < 1) continue;
            EntityType type;
            try {
                type = EntityType.valueOf(parts[0].trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                continue;
            }
            int count = parts.length > 1 ? parseInt(parts[1], 1) : 1;
            for (int i = 0; i < count; i++) {
                Location s = arena.clone().add((ThreadLocalRandom.current().nextDouble() - 0.5) * radius, 1,
                        (ThreadLocalRandom.current().nextDouble() - 0.5) * radius);
                try {
                    Entity e = w.spawnEntity(s, type);
                    if (e instanceof Mob mob) {
                        mob.getPersistentDataContainer().set(trialMobKey, PersistentDataType.BYTE, (byte) 1);
                        mob.setRemoveWhenFarAway(false);
                        alive.add(mob.getUniqueId());
                    } else {
                        e.remove();
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        wave = index + 1;
        nextWaveAt = System.currentTimeMillis() + cfgInt("wave-delay-seconds", 5) * 1000L;
        cm.announce("<light_purple>Wave <white>" + wave + "</white> / <white>" + waves.size() + "</white>!");
        cm.refreshDisplay(RELIC);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(EntityDeathEvent event) {
        alive.remove(event.getEntity().getUniqueId());
    }

    /** Rarely seeds a Trial Totem into trial-chamber chest/vault loot (until the relic is won). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLoot(LootGenerateEvent event) {
        if (isObjectiveComplete() || cm.progress().isAwarded(RELIC)) return;
        if (cm.summonItemOut(RELIC) || active) return; // only ONE Trial Totem exists server-wide at a time
        if (cm.bossManager() != null && cm.bossManager().anyActive("trialmaster")) return;
        if (event.getLootTable() == null || event.getLootTable().getKey() == null) return;
        String key = event.getLootTable().getKey().getKey().toLowerCase(Locale.ROOT); // e.g. chests/trial_chambers/reward
        if (!key.contains("trial_chamber")) return;
        if (ThreadLocalRandom.current().nextDouble() >= cfgDouble("totem-loot-chance", 0.06)) return;
        boolean added;
        try {
            event.getLoot().add(createTotem());
            added = true;
        } catch (Throwable ignored) {
            added = false; // some loot sources hand back an immutable list — safe to skip
        }
        if (added) cm.setSummonItemOut(RELIC, true);
    }

    private void clearArena() {
        for (UUID id : new ArrayList<>(alive)) {
            Entity e = Bukkit.getEntity(id);
            if (e != null && !e.isDead()) e.remove();
        }
        alive.clear();
    }

    /** True if any online, living, non-spectator player is still in/near the gauntlet arena. */
    private boolean anyParticipantPresent() {
        if (arena == null || arena.getWorld() == null) return false;
        double r = cfgDouble("arena-radius", 10) + 8; // a little slack beyond the spawn ring
        double r2 = r * r;
        for (Player p : arena.getWorld().getPlayers()) {
            if (p.getGameMode() == org.bukkit.GameMode.SPECTATOR || p.isDead()) continue;
            if (p.getLocation().distanceSquared(arena) <= r2) return true;
        }
        return false;
    }

    /** End an abandoned/timed-out gauntlet: clear the wave mobs and free the run so a new Totem can be used. */
    private void abandonGauntlet() {
        clearArena();
        active = false;
        cm.announce("<light_purple>The Final Trial fades, unfinished. <gray>A new Trial Totem may be found.");
        cm.refreshDisplay(RELIC);
    }

    // ------------------------------------------------------------------ RelicChallenge

    @Override
    public boolean isObjectiveComplete() {
        return cm.progress().isComplete(RELIC);
    }

    @Override
    public void forceComplete() {
        active = false;
        clearArena();
        cm.onObjectiveComplete(RELIC, null);
    }

    @Override
    public void reset() {
        active = false;
        clearArena();
    }

    /**
     * Event-based lock release: if the one Trial Totem is destroyed/despawns as a dropped item, free the summon
     * lock so a fresh one can drop. A totem HELD or STORED in a container never becomes a removed entity, so a
     * safely-kept totem keeps its lock and no duplicate is ever seeded.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onItemRemoved(EntityRemoveEvent event) {
        if (!cm.summonItemOut(RELIC)) return;
        if (!(event.getEntity() instanceof Item item)) return;
        if (ChallengeManager.isSummonItemLost(event.getCause()) && isTotem(item.getItemStack())) {
            cm.setSummonItemOut(RELIC, false);
        }
    }

    @Override
    public int progressCurrent() {
        if (isObjectiveComplete()) return progressTarget();
        return active ? Math.min(wave, waves().size()) : 0;
    }

    @Override
    public int progressTarget() {
        return waves().size() + 1; // waves + the Trialmaster
    }

    @Override
    public List<Component> statusLines(boolean reveal) {
        List<Component> out = new ArrayList<>();
        out.add(cm.mm().deserialize("<gray>" + cm.howTo(RELIC)));
        if (!cm.prerequisitesMet(RELIC)) {
            out.add(cm.mm().deserialize("<red>Locked until you place: <white>"
                    + String.join(", ", cm.prerequisites(RELIC))));
        }
        if (active) {
            out.add(cm.mm().deserialize("<light_purple>Gauntlet active — Wave " + wave + "/" + waves().size()
                    + " (" + alive.size() + " enemies left)"));
        } else if (isObjectiveComplete()) {
            out.add(cm.mm().deserialize("<green>The Trialmaster has been defeated."));
        } else {
            out.add(cm.mm().deserialize("<yellow>Use a Trial Totem anywhere to begin the gauntlet."));
        }
        return out;
    }

    // ------------------------------------------------------------------ config

    private ConfigurationSection cfg() {
        return cm.challengeConfig(RELIC);
    }

    private List<String> waves() {
        ConfigurationSection c = cfg();
        List<String> w = (c != null && c.isList("waves")) ? c.getStringList("waves") : DEFAULT_WAVES;
        return w.isEmpty() ? DEFAULT_WAVES : w;
    }

    // ------------------------------------------------------------------ Trial Totem (summon item)

    /** Creates the Trial Totem — a qualifying player uses it anywhere to begin the gauntlet (no altar). */
    public ItemStack createTotem() {
        ItemStack item = new ItemStack(Material.NETHER_STAR);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(cm.mm().deserialize("<gradient:#AA00FF:#FF66FF><b>Trial Totem</b></gradient>")
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                cm.mm().deserialize("<gray>Thrums with the power of the trial chambers.").decoration(TextDecoration.ITALIC, false),
                cm.mm().deserialize("<dark_gray>Use it anywhere to begin The Final Trial.").decoration(TextDecoration.ITALIC, false)));
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(totemKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private boolean isTotem(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return false;
        Byte b = item.getItemMeta().getPersistentDataContainer().get(totemKey, PersistentDataType.BYTE);
        return b != null && b == (byte) 1;
    }

    private void consumeTotem(Player p) {
        for (ItemStack it : p.getInventory().getContents()) {
            if (isTotem(it)) {
                int amt = it.getAmount();
                if (amt <= 1) it.setAmount(0);
                else it.setAmount(amt - 1);
                return;
            }
        }
    }

    private int cfgInt(String key, int def) {
        ConfigurationSection c = cfg();
        return c == null ? def : c.getInt(key, def);
    }

    private double cfgDouble(String key, double def) {
        ConfigurationSection c = cfg();
        return c == null ? def : c.getDouble(key, def);
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
