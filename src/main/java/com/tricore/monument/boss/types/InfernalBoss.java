package com.tricore.monument.boss.types;

import com.tricore.monument.boss.BossManager;
import com.tricore.monument.boss.MonumentBoss;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.SmallFireball;
import org.bukkit.util.Vector;

import java.util.concurrent.ThreadLocalRandom;

/**
 * THE INFERNAL — the Nether relic boss. A greatly-enhanced Blaze whose danger is its mechanics, not raw HP:
 * fireball volleys, a searing fire ring, Blaze reinforcements, and ground eruptions, escalating into a frenzy
 * below a configurable health threshold. Drops only what {@code bosses.infernal.drops} lists (+ XP); the relic
 * is awarded via the challenge on death.
 */
public final class InfernalBoss extends MonumentBoss {

    private int cycle = 0;
    private boolean enrageAnnounced = false;

    public InfernalBoss(BossManager bm) {
        super(bm, "infernal", "nether");
    }

    @Override
    public EntityType baseType() {
        return EntityType.BLAZE;
    }

    @Override
    public String defaultName() {
        return "<gradient:#FF3300:#FFAA00><b>THE INFERNAL</b></gradient>";
    }

    @Override
    protected BossBar.Color barColor() {
        return BossBar.Color.RED;
    }

    @Override
    protected int mechanicIntervalTicks() {
        return cfgInt("mechanic-interval-ticks", 50);
    }

    @Override
    protected void applyBaseAttributes(Mob mob) {
        AttributeInstance fr = mob.getAttribute(Attribute.FOLLOW_RANGE);
        if (fr != null) fr.setBaseValue(cfgDouble("follow-range", 48));
    }

    @Override
    protected void onSpawned() {
        cm.announce("<dark_red><b>THE INFERNAL</b> <red>rises from the ash!");
        if (entity != null) playAt(entity.getLocation(), "entity.blaze.death", 1.6f, 0.5f);
    }

    @Override
    protected void mechanic() {
        if (entity == null) return;
        boolean enraged = hpFraction() < cfgDouble("enrage-below", 0.33);
        if (enraged && !enrageAnnounced) {
            enrageAnnounced = true;
            cm.announce("<dark_red>THE INFERNAL <red>erupts into a frenzy!");
        }
        switch (cycle++ % 4) {
            case 0 -> fireballVolley();
            case 1 -> fireRing();
            case 2 -> summonBlazes(enraged);
            default -> eruption();
        }
        if (enraged) fireRing(); // extra pressure while enraged
    }

    private void fireballVolley() {
        for (Player p : nearbyPlayers(cfgDouble("range", 30))) {
            SmallFireball fb = entity.launchProjectile(SmallFireball.class);
            Vector dir = p.getEyeLocation().toVector().subtract(entity.getEyeLocation().toVector());
            if (dir.lengthSquared() > 0) fb.setVelocity(dir.normalize().multiply(1.25));
        }
        playAt(entity.getLocation(), "entity.blaze.shoot", 1.5f, 0.8f);
    }

    private void fireRing() {
        Location c = entity.getLocation();
        World w = c.getWorld();
        double radius = cfgDouble("fire-ring-radius", 5);
        double dmg = cfgDouble("fire-ring-damage", 6);
        for (int a = 0; a < 360; a += 12) {
            double rad = Math.toRadians(a);
            double x = c.getX() + radius * Math.cos(rad);
            double z = c.getZ() + radius * Math.sin(rad);
            w.spawnParticle(Particle.FLAME, x, c.getY() + 0.5, z, 3, 0.1, 0.2, 0.1, 0.01);
        }
        for (Player p : nearbyPlayers(radius + 1.5)) {
            if (p.getLocation().distance(c) >= radius - 1.5) {
                p.setFireTicks(60);
                p.damage(dmg, entity);
            }
        }
        playAt(c, "item.firecharge.use", 1.6f, 0.7f);
    }

    private void summonBlazes(boolean enraged) {
        int n = cfgInt("summon-count", 3) + (enraged ? 2 : 0);
        Location c = entity.getLocation();
        for (int i = 0; i < n; i++) {
            Location s = c.clone().add((ThreadLocalRandom.current().nextDouble() - 0.5) * 6, 1,
                    (ThreadLocalRandom.current().nextDouble() - 0.5) * 6);
            c.getWorld().spawnEntity(s, EntityType.BLAZE);
        }
        playAt(c, "entity.blaze.ambient", 1.5f, 0.6f);
    }

    private void eruption() {
        double dmg = cfgDouble("eruption-damage", 5);
        double launch = cfgDouble("eruption-launch", 0.8);
        for (Player p : nearbyPlayers(cfgDouble("range", 30))) {
            Location l = p.getLocation();
            if (l.getWorld() != null) {
                l.getWorld().spawnParticle(Particle.LAVA, l, 20, 0.5, 0.2, 0.5, 0.05);
                l.getWorld().spawnParticle(Particle.FLAME, l, 30, 0.5, 0.5, 0.5, 0.05);
            }
            p.setVelocity(p.getVelocity().setY(launch));
            p.damage(dmg, entity);
            playAt(l, "entity.generic.explode", 1.1f, 0.9f);
        }
    }
}
