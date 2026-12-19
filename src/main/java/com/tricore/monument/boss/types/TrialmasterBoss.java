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
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * THE TRIALMASTER — the Trial relic's final boss (after the wave gauntlet). A relentless armored duelist:
 * summons elites, unleashes wind bursts that fling attackers skyward, dashes to the farthest player, and raises
 * a temporary shield phase. Escalates when enraged. PvE-only drops; relic awarded on death.
 */
public final class TrialmasterBoss extends MonumentBoss {

    private int cycle = 0;
    private boolean enrageAnnounced = false;

    public TrialmasterBoss(BossManager bm) {
        super(bm, "trialmaster", "trial");
    }

    @Override
    public EntityType baseType() {
        return EntityType.VINDICATOR;
    }

    @Override
    public String defaultName() {
        return "<gradient:#AA00FF:#FF66FF><b>THE TRIALMASTER</b></gradient>";
    }

    @Override
    protected BossBar.Color barColor() {
        return BossBar.Color.PURPLE;
    }

    @Override
    protected int mechanicIntervalTicks() {
        return cfgInt("mechanic-interval-ticks", 45);
    }

    @Override
    protected void applyBaseAttributes(Mob mob) {
        AttributeInstance fr = mob.getAttribute(Attribute.FOLLOW_RANGE);
        if (fr != null) fr.setBaseValue(cfgDouble("follow-range", 48));
        AttributeInstance ms = mob.getAttribute(Attribute.MOVEMENT_SPEED);
        if (ms != null) ms.setBaseValue(ms.getBaseValue() * cfgDouble("speed-multiplier", 1.15));
    }

    @Override
    protected void onSpawned() {
        cm.announce("<light_purple><b>THE TRIALMASTER</b> <white>steps into the arena. Prove yourselves.");
        if (entity != null) playAt(entity.getLocation(), "entity.evoker.prepare_attack", 1.4f, 0.8f);
    }

    @Override
    protected void mechanic() {
        if (entity == null) return;
        boolean enraged = hpFraction() < cfgDouble("enrage-below", 0.3);
        if (enraged && !enrageAnnounced) {
            enrageAnnounced = true;
            cm.announce("<light_purple>THE TRIALMASTER <white>fights without mercy!");
        }
        switch (cycle++ % 4) {
            case 0 -> windBurst();
            case 1 -> summonElites(enraged);
            case 2 -> dash();
            default -> shieldPhase();
        }
        if (enraged) windBurst();
    }

    private void windBurst() {
        Location c = entity.getLocation();
        double radius = cfgDouble("wind-radius", 7);
        double dmg = cfgDouble("wind-damage", 4);
        if (c.getWorld() != null) c.getWorld().spawnParticle(Particle.GUST, c.clone().add(0, 1, 0), 6, 1, 0.5, 1, 0);
        for (Player p : nearbyPlayers(radius)) {
            p.setVelocity(p.getVelocity().add(new Vector(0, cfgDouble("wind-launch", 1.1), 0)));
            p.damage(dmg, entity);
        }
        playAt(c, "entity.breeze.wind_burst", 1.4f, 0.9f);
    }

    private void summonElites(boolean enraged) {
        int n = cfgInt("summon-count", 2) + (enraged ? 1 : 0);
        Location c = entity.getLocation();
        EntityType[] pool = {EntityType.BREEZE, EntityType.VINDICATOR, EntityType.PILLAGER};
        for (int i = 0; i < n; i++) {
            Location s = c.clone().add((ThreadLocalRandom.current().nextDouble() - 0.5) * 6, 0,
                    (ThreadLocalRandom.current().nextDouble() - 0.5) * 6);
            EntityType t = pool[ThreadLocalRandom.current().nextInt(pool.length)];
            try {
                c.getWorld().spawnEntity(s, t);
            } catch (Throwable ignored) {
            }
        }
        playAt(c, "entity.evoker.summon_spell", 1.3f, 0.9f);
    }

    private void dash() {
        List<Player> players = nearbyPlayers(cfgDouble("range", 30));
        if (players.isEmpty()) return;
        Player far = players.get(0);
        double best = -1;
        for (Player p : players) {
            double d = p.getLocation().distanceSquared(entity.getLocation());
            if (d > best) {
                best = d;
                far = p;
            }
        }
        Location tp = far.getLocation().clone();
        if (entity.getWorld().equals(tp.getWorld())) {
            entity.teleport(tp.add(far.getLocation().getDirection().multiply(-1.5)));
            if (tp.getWorld() != null) tp.getWorld().spawnParticle(Particle.SWEEP_ATTACK, tp, 3);
            playAt(tp, "entity.player.attack.sweep", 1.3f, 0.8f);
        }
    }

    private void shieldPhase() {
        int dur = cfgInt("shield-ticks", 80);
        int amp = cfgInt("shield-amplifier", 2);
        entity.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, dur, amp, false, true));
        if (entity.getWorld() != null) {
            entity.getWorld().spawnParticle(Particle.ENCHANTED_HIT, entity.getLocation().add(0, 1, 0), 30, 0.5, 1, 0.5, 0.1);
        }
        cm.announce("<light_purple>THE TRIALMASTER <white>raises a shield — break through!");
        playAt(entity.getLocation(), "item.shield.block", 1.4f, 0.6f);
    }
}
