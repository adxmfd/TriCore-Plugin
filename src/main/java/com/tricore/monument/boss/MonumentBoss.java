package com.tricore.monument.boss;

import com.tricore.monument.challenge.ChallengeManager;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Base for the Monument's custom PvE bosses. Handles the shared machinery: spawning a scaled base mob, a boss
 * bar, an arena leash, a mechanic cadence, HP that scales with participant count, PvE-only drops (no gear — the
 * boss drops ONLY configured loot + XP, and the relic is awarded via the challenge), and death → one-time relic
 * award. Subclasses just declare the base entity and implement {@link #mechanic()} + phase behaviour. All values
 * are read from {@code monument.yml → bosses.<id>.*} so balance stays in config.
 */
public abstract class MonumentBoss {

    /** PDC key (namespace = plugin) stamped on every boss entity at spawn so other systems can identify a boss. */
    public static final String BOSS_PDC_KEY = "monument_boss";

    protected final BossManager bm;
    protected final ChallengeManager cm;
    protected final String bossId;
    protected final String relicId;

    protected Mob entity;
    protected BossBar bar;
    private BukkitTask task;
    protected Location arena;
    protected int participants = 1;
    protected int ticks = 0;
    protected double maxHp = 1;

    /** Every player who has summoned or damaged this boss — the pool it hunts. Death removes you from it. */
    private final Set<UUID> attackers = new LinkedHashSet<>();
    private boolean hadAttackers = false; // true once anyone engaged (so admin-spawned bosses aren't auto-culled)
    private boolean failed = false;       // guards the all-attackers-dead despawn from running twice

    /**
     * Minions this boss has summoned (via {@link #trackMinion(Mob)}), tracked so they are cleared on EVERY
     * teardown path — kill, death, despawn, or fail — and therefore never leak. Promoted here from WardenBoss
     * so all bosses (and the future DungeonBoss) get leak-safe adds for free. Bosses that don't track summons
     * (they never call {@link #trackMinion}) leave this empty, so their behaviour is unchanged.
     */
    private final java.util.List<Mob> minions = new java.util.ArrayList<>();

    protected MonumentBoss(BossManager bm, String bossId, String relicId) {
        this.bm = bm;
        this.cm = bm.challenges();
        this.bossId = bossId;
        this.relicId = relicId;
    }

    public abstract EntityType baseType();

    public abstract String defaultName();

    /** Fired every {@link #mechanicIntervalTicks()} ticks while alive. Implement the boss's attacks/phases here. */
    protected abstract void mechanic();

    protected BossBar.Color barColor() {
        return BossBar.Color.RED;
    }

    public String bossId() {
        return bossId;
    }

    public String relicId() {
        return relicId;
    }

    public Mob entity() {
        return entity;
    }

    // ------------------------------------------------------------------ lifecycle

    public boolean spawn(Location loc, int participants) {
        if (loc == null || loc.getWorld() == null) return false;
        this.arena = loc.clone();
        this.participants = Math.max(1, participants);
        World w = loc.getWorld();
        Entity e = w.spawnEntity(loc, baseType());
        if (!(e instanceof Mob mob)) {
            e.remove();
            return false;
        }
        this.entity = mob;
        mob.setRemoveWhenFarAway(false);
        mob.setPersistent(true);
        // Tag the boss so systems like PickMeUp can refuse to touch it (identity-based, not entity-type-based, so it
        // covers all current + future bosses without blocking ordinary mobs of the same base type).
        try {
            mob.getPersistentDataContainer().set(
                    new org.bukkit.NamespacedKey(cm.plugin(), BOSS_PDC_KEY),
                    org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
        } catch (Throwable ignored) {
        }
        String name = cfg("name", defaultName());
        try {
            mob.customName(cm.mm().deserialize(name));
            mob.setCustomNameVisible(true); // the boss's name always floats above it, not only when looked at
        } catch (Throwable ignored) {
        }
        // Bosses are always full-grown — a baby Drowned/Zombie boss looks wrong. (Drowned extends Zombie.)
        try {
            if (mob instanceof org.bukkit.entity.Zombie z) z.setBaby(false);
            else if (mob instanceof org.bukkit.entity.Ageable ag) ag.setAdult();
        } catch (Throwable ignored) {
        }

        double base = cfgDouble("hp-base", 800);
        double per = cfgDouble("hp-per-player", 120);
        double cap = cfgDouble("hp-max", 4000);
        maxHp = Math.max(1, Math.min(cap, base + per * (this.participants - 1)));
        AttributeInstance hp = mob.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null) {
            hp.setBaseValue(maxHp);
            mob.setHealth(maxHp);
        }
        applyBaseAttributes(mob);
        applyScale(mob);

        bar = BossBar.bossBar(cm.mm().deserialize(name), 1f, barColor(), BossBar.Overlay.PROGRESS);
        task = Bukkit.getScheduler().runTaskTimer(cm.plugin(), this::tick, 1L, 1L);
        onSpawned();
        return true;
    }

    /** Optional hook for subclasses to tweak movement speed, follow range, etc. */
    protected void applyBaseAttributes(Mob mob) {
    }

    /** The boss's default body scale (1.0 = vanilla size); overridable per boss, tunable via {@code scale} config. */
    protected double defaultScale() {
        return 1.0;
    }

    /** Applies the body-size {@code scale} attribute so a boss can be made physically larger for presence. */
    private void applyScale(Mob mob) {
        double scale = cfgDouble("scale", defaultScale());
        if (scale == 1.0) return;
        try {
            AttributeInstance sc = mob.getAttribute(Attribute.SCALE);
            if (sc != null) sc.setBaseValue(scale);
        } catch (Throwable ignored) {
            // SCALE attribute not available on this entity/version — skip; size stays vanilla.
        }
    }

    /** Optional hook after spawn (announce, initial effects). */
    protected void onSpawned() {
    }

    private void tick() {
        if (entity == null || entity.isDead() || !entity.isValid()) {
            // Entity vanished outside a normal kill/admin-reset (chunk churn, third-party removal, etc.). If
            // players had actually engaged it, treat it as a failed attempt so the challenge re-opens its summon
            // path; otherwise just clean up. (A normal kill cancels this task in onDeath, so it won't reach here.)
            if (entity != null && !entity.isDead() && hadAttackers && !failed) {
                failWithDespawn();
            } else {
                despawn();
            }
            return;
        }
        ticks++;
        float frac = (float) Math.max(0, Math.min(1, entity.getHealth() / maxHp));
        bar.progress(frac);
        showBarNearby();

        // Leash: keep the boss in its arena.
        if (arena != null && entity.getWorld().equals(arena.getWorld())
                && entity.getLocation().distanceSquared(arena) > leash() * leash()) {
            entity.teleport(arena);
        }
        // Keep the boss hunting only the players who engaged it; give up if they have all died.
        if (ticks % 20 == 0) {
            enforceTarget();
            if (failed || entity == null || entity.isDead()) return;
        }
        int interval = Math.max(20, mechanicIntervalTicks());
        if (ticks % interval == 0) {
            try {
                mechanic();
            } catch (Throwable t) {
                cm.plugin().getLogger().warning("Monument boss '" + bossId + "' mechanic error: " + t);
            }
        }
    }

    protected int mechanicIntervalTicks() {
        return cfgInt("mechanic-interval-ticks", 60);
    }

    protected double leash() {
        return cfgDouble("arena-radius", 40);
    }

    private void showBarNearby() {
        double r = 70;
        for (Player p : entity.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(entity.getLocation()) <= r * r) p.showBossBar(bar);
            else p.hideBossBar(bar);
        }
    }

    /** Called by {@link BossManager} when this boss's entity dies. */
    public void onDeath(EntityDeathEvent event) {
        event.getDrops().clear(); // NO gear/armor drops — only what we configure below
        event.setDroppedExp(cfgInt("xp-drop", 500));
        Location at = event.getEntity().getLocation();
        World w = at.getWorld();
        if (w != null) {
            for (ItemStack drop : dropItems()) w.dropItemNaturally(at, drop);
        }
        Player killer = event.getEntity().getKiller();
        cleanup();
        bm.forget(this);
        award(killer); // overridable award seam (base = one-time relic completion; DungeonBoss = loot + RNG-meter)
    }

    /**
     * The one-time completion award, invoked from {@link #onDeath} after cleanup. The base implementation is
     * the Monument relic completion ({@code cm.onObjectiveComplete}, itself dup-guarded). Subclasses — e.g. a
     * dungeon boss ({@code dungeons-design.md} §2 award seam) — override this to grant loot + RNG-meter
     * progress + records instead, reusing the whole {@link MonumentBoss} lifecycle without touching the relic
     * path. Behaviour for Monument is unchanged: {@code onDeath} still results in exactly one relic award.
     *
     * @param killer the player credited with the kill, or null if the boss died without a player killer.
     */
    protected void award(Player killer) {
        cm.onObjectiveComplete(relicId, killer);
    }

    /** Admin kill: die naturally so the death path (drops + award) runs; else just despawn. */
    public void kill() {
        if (entity != null && !entity.isDead()) entity.setHealth(0);
        else {
            despawn();
        }
    }

    public void despawn() {
        cleanup();
        bm.forget(this);
        if (entity != null && !entity.isDead()) entity.remove();
    }

    private void cleanup() {
        clearMinions(); // summoned adds must never outlive the boss — cleared on kill/death/despawn/fail alike
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (bar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bar);
            bar = null;
        }
    }

    // ------------------------------------------------------------------ attacker pool / retargeting

    /**
     * Records a player who summoned or damaged this boss. The boss hunts this pool; when the pool empties (all
     * of them have died) it gives up and despawns. Re-aggros the newcomer if the boss currently has no target.
     */
    public void addAttacker(Player p) {
        if (p == null) return;
        attackers.add(p.getUniqueId());
        hadAttackers = true;
        if (entity != null && !entity.isDead()) {
            org.bukkit.entity.LivingEntity cur = entity.getTarget();
            if (cur == null || cur.isDead()) entity.setTarget(p);
        }
    }

    /**
     * A player died. If they were part of this boss's fight, drop them from the pool and switch the boss to
     * another attacker; if nobody who attacked it is left, the boss loses interest and despawns.
     */
    public void onParticipantDeath(UUID id) {
        if (!attackers.remove(id)) return;
        if (attackers.isEmpty()) failWithDespawn();
        else retarget();
    }

    /** Point the boss at the nearest still-valid attacker; if none remain at all, give up. */
    private void retarget() {
        Player best = nearestAttacker();
        if (best != null) {
            if (entity != null && !entity.isDead()) entity.setTarget(best);
        } else if (hadAttackers && attackers.isEmpty()) {
            failWithDespawn();
        }
    }

    /** Every 20 ticks: constrain the boss to hunt only attackers; despawn once none are left. */
    private void enforceTarget() {
        if (!hadAttackers) return; // admin-spawned / not yet engaged — leave vanilla AI alone
        if (attackers.isEmpty()) {
            failWithDespawn();
            return;
        }
        Player valid = nearestAttacker();
        if (valid == null) return; // all attackers offline/in another world — idle & leashed until one returns or dies
        org.bukkit.entity.LivingEntity cur = entity.getTarget();
        boolean curOk = cur instanceof Player cp && !cp.isDead() && attackers.contains(cp.getUniqueId())
                && cp.getWorld().equals(entity.getWorld());
        if (!curOk) entity.setTarget(valid);
    }

    /** The closest online, living, non-spectator attacker in the boss's world, or null if none qualify. */
    private Player nearestAttacker() {
        if (entity == null) return null;
        Player best = null;
        double bestD2 = Double.MAX_VALUE;
        for (UUID id : attackers) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.isOnline() || p.isDead()) continue;
            if (p.getGameMode() == org.bukkit.GameMode.SPECTATOR) continue;
            if (!p.getWorld().equals(entity.getWorld())) continue;
            double d2 = p.getLocation().distanceSquared(entity.getLocation());
            if (d2 < bestD2) {
                bestD2 = d2;
                best = p;
            }
        }
        return best;
    }

    /** All attackers have fallen: announce, let the challenge re-open its summon item, and despawn (no award). */
    private void failWithDespawn() {
        if (failed) return;
        failed = true;
        String msg = cfg("fail-announce", "<gray>" + cfg("name", defaultName())
                + " <dark_gray>loses interest and vanishes — its summoning power must be earned anew.");
        try {
            cm.announce(msg);
        } catch (Throwable ignored) {
        }
        try {
            cm.notifyBossFailed(relicId);
        } catch (Throwable ignored) {
        }
        despawn();
    }

    // ------------------------------------------------------------------ minions / adds (tracked, capped, leak-safe)

    /**
     * Registers a summoned minion for tracking + cleanup and marks it non-persistent / self-despawning, so a
     * server restart or chunk unload never leaves it behind and {@link #cleanup()} removes it when the boss
     * ends. Returns the same mob for chaining. (Promoted from WardenBoss; the one place summon bookkeeping
     * lives.)
     */
    protected Mob trackMinion(Mob m) {
        if (m == null) return null;
        m.setRemoveWhenFarAway(true);
        m.setPersistent(false);
        minions.add(m);
        return m;
    }

    /** Prunes dead/invalid minions from the tracking list and returns the current live count (for cap checks). */
    protected int liveMinionCount() {
        minions.removeIf(m -> m == null || m.isDead() || !m.isValid());
        return minions.size();
    }

    /** Removes every tracked minion entity from the world and clears the list. Idempotent; safe to call twice. */
    protected void clearMinions() {
        for (Mob m : minions) {
            if (m != null && !m.isDead() && m.isValid()) m.remove();
        }
        minions.clear();
    }

    // ------------------------------------------------------------------ helpers for subclasses

    /** Living players within {@code radius} of the boss (its current target pool). */
    protected List<Player> nearbyPlayers(double radius) {
        java.util.ArrayList<Player> out = new java.util.ArrayList<>();
        if (entity == null) return out;
        double r2 = radius * radius;
        for (Player p : entity.getWorld().getPlayers()) {
            if (p.getGameMode() == org.bukkit.GameMode.SPECTATOR) continue;
            if (p.getLocation().distanceSquared(entity.getLocation()) <= r2) out.add(p);
        }
        return out;
    }

    protected double hpFraction() {
        return entity == null || maxHp <= 0 ? 0 : entity.getHealth() / maxHp;
    }

    protected void playAt(Location loc, String key, float vol, float pitch) {
        if (loc == null || loc.getWorld() == null) return;
        try {
            loc.getWorld().playSound(net.kyori.adventure.sound.Sound.sound(
                            net.kyori.adventure.key.Key.key(key), net.kyori.adventure.sound.Sound.Source.HOSTILE, vol, pitch),
                    loc.getX(), loc.getY(), loc.getZ());
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ config

    protected ConfigurationSection cfgSection() {
        return bm.bossConfig(bossId);
    }

    protected String cfg(String key, String def) {
        ConfigurationSection c = cfgSection();
        return c == null ? def : c.getString(key, def);
    }

    protected int cfgInt(String key, int def) {
        ConfigurationSection c = cfgSection();
        return c == null ? def : c.getInt(key, def);
    }

    protected double cfgDouble(String key, double def) {
        ConfigurationSection c = cfgSection();
        return c == null ? def : c.getDouble(key, def);
    }

    private List<ItemStack> dropItems() {
        java.util.ArrayList<ItemStack> out = new java.util.ArrayList<>();
        ConfigurationSection c = cfgSection();
        List<?> list = c != null ? c.getList("drops") : null;
        if (list == null) return out;
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m)) continue;
            Object matO = m.get("material");
            if (matO == null) continue;
            try {
                org.bukkit.Material mat = org.bukkit.Material.valueOf(String.valueOf(matO).toUpperCase(Locale.ROOT));
                int amt = m.get("amount") instanceof Number n ? n.intValue() : 1;
                out.add(new ItemStack(mat, Math.max(1, amt)));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return out;
    }
}
