package com.tricore.monument.boss.types;

import com.tricore.monument.boss.BossManager;
import com.tricore.monument.boss.MonumentBoss;
import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Trident;
import org.bukkit.util.Vector;

import java.util.concurrent.ThreadLocalRandom;

/**
 * THE DROWNED ADMIRAL — the Ocean relic boss (Monument Siege finale). An enhanced Drowned with trident volleys,
 * tidal knockback waves, and Drowned reinforcements, enraging below a configurable health threshold. PvE-only
 * drops; the relic is awarded on death via the challenge.
 */
public final class DrownedAdmiralBoss extends MonumentBoss {

    private int cycle = 0;
    private boolean enrageAnnounced = false;

    public DrownedAdmiralBoss(BossManager bm) {
        super(bm, "admiral", "ocean");
    }

    @Override
    public EntityType baseType() {
        return EntityType.DROWNED;
    }

    @Override
    public String defaultName() {
        return "<gradient:#00CCCC:#3366FF><b>THE DROWNED ADMIRAL</b></gradient>";
    }

    @Override
    protected BossBar.Color barColor() {
        return BossBar.Color.BLUE;
    }

    @Override
    protected double defaultScale() {
        return 1.6; // a towering Drowned, not a normal (or baby) one — tunable via bosses.admiral.scale
    }

    @Override
    protected int mechanicIntervalTicks() {
        return cfgInt("mechanic-interval-ticks", 45);
    }

    @Override
    protected void applyBaseAttributes(Mob mob) {
        AttributeInstance fr = mob.getAttribute(Attribute.FOLLOW_RANGE);
        if (fr != null) fr.setBaseValue(cfgDouble("follow-range", 40));
    }

    @Override
    protected void onSpawned() {
        cm.announce("<blue><b>THE DROWNED ADMIRAL</b> <aqua>surges from the depths!");
        if (entity != null) playAt(entity.getLocation(), "entity.elder_guardian.curse", 1.4f, 0.8f);
    }

    @Override
    protected void mechanic() {
        if (entity == null) return;
        boolean enraged = hpFraction() < cfgDouble("enrage-below", 0.33);
        if (enraged && !enrageAnnounced) {
            enrageAnnounced = true;
            cm.announce("<blue>THE DROWNED ADMIRAL <aqua>calls the tide!");
        }
        switch (cycle++ % 3) {
            case 0 -> tridentVolley();
            case 1 -> tidalKnockback();
            default -> summonDrowned(enraged);
        }
        if (enraged) tridentVolley();
    }

    private void tridentVolley() {
        for (Player p : nearbyPlayers(cfgDouble("range", 32))) {
            try {
                Trident t = entity.launchProjectile(Trident.class);
                Vector dir = p.getEyeLocation().toVector().subtract(entity.getEyeLocation().toVector());
                if (dir.lengthSquared() > 0) t.setVelocity(dir.normalize().multiply(1.6));
            } catch (Throwable t) {
                p.damage(cfgDouble("trident-damage", 5), entity); // fallback if tridents can't be launched
            }
        }
        playAt(entity.getLocation(), "item.trident.throw", 1.4f, 0.9f);
    }

    private void tidalKnockback() {
        Location c = entity.getLocation();
        double radius = cfgDouble("tidal-radius", 6);
        double dmg = cfgDouble("tidal-damage", 5);
        double power = cfgDouble("tidal-power", 1.3);
        if (c.getWorld() != null) {
            c.getWorld().spawnParticle(Particle.SPLASH, c.clone().add(0, 1, 0), 80, radius / 2, 0.5, radius / 2, 0.1);
            c.getWorld().spawnParticle(Particle.BUBBLE_POP, c.clone().add(0, 1, 0), 60, radius / 2, 0.5, radius / 2, 0.1);
        }
        for (Player p : nearbyPlayers(radius)) {
            Vector push = p.getLocation().toVector().subtract(c.toVector());
            if (push.lengthSquared() > 0) push.normalize();
            push.multiply(power).setY(0.5);
            p.setVelocity(push);
            p.damage(dmg, entity);
        }
        playAt(c, "entity.elder_guardian.hurt", 1.4f, 0.7f);
    }

    private void summonDrowned(boolean enraged) {
        int n = cfgInt("summon-count", 3) + (enraged ? 2 : 0);
        Location c = entity.getLocation();
        for (int i = 0; i < n; i++) {
            Location s = c.clone().add((ThreadLocalRandom.current().nextDouble() - 0.5) * 6, 0,
                    (ThreadLocalRandom.current().nextDouble() - 0.5) * 6);
            c.getWorld().spawnEntity(s, EntityType.DROWNED);
        }
        playAt(c, "entity.drowned.ambient", 1.4f, 0.7f);
    }
}
