package com.tricore.monument.boss.types;

import com.tricore.monument.boss.BossManager;
import com.tricore.monument.boss.MonumentBoss;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/**
 * THE FORGOTTEN WARDEN — the Depths relic boss: an enhanced Warden. On top of the Warden's own devastating AI
 * (sonic boom, heavy melee), it emits darkness pulses and sonic screams that punish grouped players. Danger
 * comes from its mechanics + the Deep Dark environment. PvE-only drops; relic awarded on death.
 */
public final class WardenBoss extends MonumentBoss {

    private int cycle = 0;
    private boolean enrageAnnounced = false;
    // Sculk parasites are tracked by the base class (MonumentBoss.trackMinion) and auto-cleared on every
    // teardown path, so the Warden no longer needs its own adds list / onDeath+despawn overrides.

    public WardenBoss(BossManager bm) {
        super(bm, "warden", "depths");
    }

    @Override
    public EntityType baseType() {
        return EntityType.WARDEN;
    }

    @Override
    public String defaultName() {
        return "<gradient:#0A3D3D:#33CCCC><b>THE FORGOTTEN WARDEN</b></gradient>";
    }

    @Override
    protected BossBar.Color barColor() {
        return BossBar.Color.BLUE;
    }

    @Override
    protected int mechanicIntervalTicks() {
        return cfgInt("mechanic-interval-ticks", 60);
    }

    @Override
    protected void applyBaseAttributes(Mob mob) {
        AttributeInstance fr = mob.getAttribute(Attribute.FOLLOW_RANGE);
        if (fr != null) fr.setBaseValue(cfgDouble("follow-range", 50));
    }

    @Override
    protected void onSpawned() {
        cm.announce("<dark_aqua><b>THE FORGOTTEN WARDEN</b> <gray>rises from the sculk…");
        if (entity != null) playAt(entity.getLocation(), "entity.warden.emerge", 1.6f, 0.7f);
        summonAdds(); // an opening pack so it's never a lone-Warden fight
    }

    @Override
    protected void mechanic() {
        if (entity == null) return;
        boolean enraged = hpFraction() < cfgDouble("enrage-below", 0.4);
        if (enraged && !enrageAnnounced) {
            enrageAnnounced = true;
            cm.announce("<dark_aqua>THE FORGOTTEN WARDEN <gray>shrieks in fury!");
        }
        switch (cycle++ % 4) {
            case 0 -> darknessPulse();
            case 1 -> sonicScream();
            case 2 -> tremor();
            default -> summonAdds();   // periodically calls in sculk parasites (capped)
        }
        if (enraged) sonicScream();
    }

    /**
     * Summons a small pack of "sculk parasites" near the Warden so the encounter has adds to manage — kept modest
     * (a concurrent cap + weak default mob) so it never becomes ridiculously hard. Fully configurable via
     * {@code bosses.warden.adds} (a wave spec like {@code SILVERFISH:3,ZOMBIE:1}) + {@code max-adds}.
     */
    private void summonAdds() {
        if (entity == null) return;
        int max = Math.max(0, cfgInt("max-adds", 8));
        if (max == 0 || liveMinionCount() >= max) return;
        World w = entity.getWorld();
        if (w == null) return;
        List<Player> near = nearbyPlayers(cfgDouble("range", 30));
        boolean summonedAny = false;
        for (String token : cfg("adds", "SILVERFISH:3").split(",")) {
            String[] parts = token.trim().split(":");
            if (parts.length == 0 || parts[0].isBlank()) continue;
            EntityType type;
            try {
                type = EntityType.valueOf(parts[0].trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                continue;
            }
            int count = parts.length > 1 ? parseInt(parts[1], 1) : 1;
            for (int i = 0; i < count && liveMinionCount() < max; i++) {
                Location s = entity.getLocation().add(
                        (ThreadLocalRandom.current().nextDouble() - 0.5) * 5, 0.5,
                        (ThreadLocalRandom.current().nextDouble() - 0.5) * 5);
                try {
                    Entity e = w.spawnEntity(s, type);
                    if (e instanceof Mob m) {
                        if (!near.isEmpty()) m.setTarget(near.get(ThreadLocalRandom.current().nextInt(near.size())));
                        trackMinion(m); // base: marks non-persistent/self-despawning + tracks for auto-cleanup
                        summonedAny = true;
                    } else {
                        e.remove();
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        if (summonedAny) {
            cm.announce("<dark_aqua>The sculk writhes — <gray>parasites crawl toward the light!");
            playAt(entity.getLocation(), "entity.warden.dig", 1.2f, 1.2f);
        }
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private void darknessPulse() {
        int dur = cfgInt("darkness-ticks", 200);
        for (Player p : nearbyPlayers(cfgDouble("range", 30))) {
            p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, dur, 0, false, false));
            p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 0, false, true));
        }
        if (entity.getWorld() != null) {
            entity.getWorld().spawnParticle(Particle.SCULK_SOUL, entity.getLocation().add(0, 1, 0), 40, 2, 1, 2, 0.02);
        }
        playAt(entity.getLocation(), "entity.warden.heartbeat", 1.5f, 0.6f);
    }

    private void sonicScream() {
        Location c = entity.getLocation();
        double radius = cfgDouble("sonic-radius", 10);
        double dmg = cfgDouble("sonic-damage", 8);
        for (Player p : nearbyPlayers(radius)) {
            Vector push = p.getLocation().toVector().subtract(c.toVector());
            if (push.lengthSquared() > 0) push.normalize();
            push.multiply(0.8).setY(0.4);
            p.setVelocity(push);
            p.damage(dmg, entity);
            if (p.getWorld() != null) {
                p.getWorld().spawnParticle(Particle.SONIC_BOOM, p.getLocation().add(0, 1, 0), 1);
            }
        }
        playAt(c, "entity.warden.sonic_boom", 1.6f, 1f);
    }

    private void tremor() {
        Location c = entity.getLocation();
        if (c.getWorld() != null) {
            c.getWorld().spawnParticle(Particle.SCULK_CHARGE_POP, c.clone().add(0, 0.5, 0), 60, 4, 0.5, 4, 0.05);
        }
        double dmg = cfgDouble("tremor-damage", 4);
        for (Player p : nearbyPlayers(cfgDouble("tremor-radius", 6))) {
            p.damage(dmg, entity);
            p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 1, false, true));
        }
        playAt(c, "entity.warden.dig", 1.4f, 0.7f);
    }
}
