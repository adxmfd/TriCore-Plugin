package com.tricore.monument.boss;

import com.tricore.monument.boss.types.DrownedAdmiralBoss;
import com.tricore.monument.boss.types.InfernalBoss;
import com.tricore.monument.boss.types.TrialmasterBoss;
import com.tricore.monument.boss.types.WardenBoss;
import com.tricore.monument.challenge.ChallengeManager;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.projectiles.ProjectileSource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Owns the Monument's custom PvE bosses: a registry of boss factories, the currently-live bosses, and the
 * death hook that turns a boss kill into a one-time relic award (via {@link ChallengeManager}). Challenges
 * spawn their boss through {@link #spawn}; the admin tool {@code /tricore monument boss <id> spawn|kill} routes
 * here too. Config lives in {@code monument.yml → bosses.<id>.*}.
 */
public final class BossManager implements Listener {

    private final JavaPlugin plugin;
    private final ChallengeManager challenges;
    private volatile ConfigurationSection bosses; // monument.yml → "bosses" section

    /** bossId → factory. */
    private final Map<String, Function<BossManager, MonumentBoss>> factories = new LinkedHashMap<>();
    /** live boss entity UUID → boss. */
    private final Map<UUID, MonumentBoss> active = new LinkedHashMap<>();

    public BossManager(JavaPlugin plugin, ChallengeManager challenges, FileConfiguration raw) {
        this.plugin = plugin;
        this.challenges = challenges;
        applyRaw(raw);
        // Registry of available bosses (more added as their relics ship).
        factories.put("infernal", InfernalBoss::new);
        factories.put("admiral", DrownedAdmiralBoss::new);
        factories.put("warden", WardenBoss::new);
        factories.put("trialmaster", TrialmasterBoss::new);
    }

    public void applyRaw(FileConfiguration raw) {
        this.bosses = raw != null ? raw.getConfigurationSection("bosses") : null;
    }

    public JavaPlugin plugin() {
        return plugin;
    }

    public ChallengeManager challenges() {
        return challenges;
    }

    public ConfigurationSection bossConfig(String bossId) {
        return bosses == null ? null : bosses.getConfigurationSection(bossId);
    }

    public boolean isKnown(String bossId) {
        return factories.containsKey(bossId);
    }

    public java.util.Set<String> bossIds() {
        return factories.keySet();
    }

    /** Spawns boss {@code bossId} at {@code loc}, scaling to {@code participants}. Returns it, or null on failure. */
    public MonumentBoss spawn(String bossId, Location loc, int participants) {
        return spawn(bossId, loc, participants, null);
    }

    /**
     * Spawns boss {@code bossId}, seeding {@code summoner} (if any) as its first attacker so it aggros them and
     * so the "all attackers dead → despawn" rule has a starting pool even before anyone lands a hit.
     */
    public MonumentBoss spawn(String bossId, Location loc, int participants, Player summoner) {
        Function<BossManager, MonumentBoss> factory = factories.get(bossId);
        if (factory == null) return null;
        MonumentBoss boss = factory.apply(this);
        if (!boss.spawn(loc, participants)) return null;
        if (boss.entity() != null) active.put(boss.entity().getUniqueId(), boss);
        if (summoner != null) boss.addAttacker(summoner);
        return boss;
    }

    /** Kills all live bosses of {@code bossId} (admin/testing). Returns how many were killed. */
    public int kill(String bossId) {
        int n = 0;
        for (MonumentBoss b : new ArrayList<>(active.values())) {
            if (b.bossId().equals(bossId)) {
                b.kill();
                n++;
            }
        }
        return n;
    }

    public boolean anyActive(String bossId) {
        for (MonumentBoss b : active.values()) {
            if (b.bossId().equals(bossId)) return true;
        }
        return false;
    }

    /** Removes a boss from tracking (called by the boss on death/despawn). */
    public void forget(MonumentBoss boss) {
        if (boss.entity() != null) active.remove(boss.entity().getUniqueId());
        else active.values().removeIf(b -> b == boss);
    }

    public void stop() {
        for (MonumentBoss b : new ArrayList<>(active.values())) b.despawn();
        active.clear();
    }

    /** Admin reset: despawn every live boss without awarding any relic. Returns how many were removed. */
    public int despawnAll() {
        int n = active.size();
        for (MonumentBoss b : new ArrayList<>(active.values())) b.despawn();
        active.clear();
        return n;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBossDeath(EntityDeathEvent event) {
        MonumentBoss boss = active.get(event.getEntity().getUniqueId());
        if (boss != null) boss.onDeath(event);
    }

    /** Anyone who damages a live boss joins its attacker pool (so it will hunt them and, later, retarget). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBossDamaged(EntityDamageByEntityEvent event) {
        MonumentBoss boss = active.get(event.getEntity().getUniqueId());
        if (boss == null) return;
        Player attacker = resolveAttacker(event.getDamager());
        if (attacker != null) boss.addAttacker(attacker);
    }

    /** A player death drops them from every live boss's pool → retarget, or despawn if the pool is now empty. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(PlayerDeathEvent event) {
        UUID id = event.getEntity().getUniqueId();
        for (MonumentBoss b : new ArrayList<>(active.values())) b.onParticipantDeath(id);
    }

    /** The player behind a damage source: a direct hit, their projectile, or their primed TNT. Else null. */
    private Player resolveAttacker(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile proj) {
            ProjectileSource src = proj.getShooter();
            if (src instanceof Player p) return p;
        }
        if (damager instanceof TNTPrimed tnt && tnt.getSource() instanceof Player p) return p;
        return null;
    }
}
