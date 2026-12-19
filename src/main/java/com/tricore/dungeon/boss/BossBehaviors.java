package com.tricore.dungeon.boss;

import com.tricore.dungeon.mob.DungeonMobType;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.EntityType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.List;
import java.util.Locale;

/**
 * The five genuinely-distinct dungeon boss fights ({@code same-day} Phase 6). Each {@link BossBehavior} composes its
 * own mechanic set from the shared {@link BossContext} toolbox (telegraphed slams / ground AoEs / field zones / themed
 * adds / pulls / blinks), so the Gravekeeper plays nothing like the Broodmother even though both run on one controller
 * ({@link DungeonBoss}). Cadence tightens with difficulty order; phase changes gate off HP fraction via {@code once()}.
 *
 * <p>All damage is telegraphed + capped (≤18) and routed through the death core; status effects are strictly
 * NON-LETHAL control (slow/weakness/poison/darkness/levitation) so a boss can never kill a player with an uncredited
 * potion tick that bypasses the downed/revive system.
 */
public final class BossBehaviors {

    private BossBehaviors() {}

    /** The behavior for a dungeon family (crypt → Gravekeeper, and the defensive default). */
    public static BossBehavior forDungeon(String dungeonId) {
        String d = dungeonId == null ? "" : dungeonId.toLowerCase(Locale.ROOT);
        return switch (d) {
            case "mines" -> new Broodmother();
            case "bastion" -> new Emberwarden();
            case "catacombs" -> new Hollow();
            case "vault" -> new Voidkeeper();
            default -> new Gravekeeper();
        };
    }

    private static int every(int base, int order, int step, int min) {
        return Math.max(min, base - order * step);
    }

    // ------------------------------------------------------------------ Crypt — The Gravekeeper (death / graves / souls)

    static final class Gravekeeper implements BossBehavior {
        @Override public EntityType entityType() { return EntityType.WITHER_SKELETON; }

        @Override public void tick(BossContext c) {
            int t = c.ticks(), o = c.order();
            double f = c.frac();
            if (t % every(60, o, 6, 30) == 0) { c.say(Sound.ENTITY_IRON_GOLEM_ATTACK, 1.2f, 0.7f); c.telegraphedSlam(4.5, 12, 12, false); }
            if (t % every(140, o, 12, 90) == 0) c.telegraphedSlam(5.5, 16, 20, true);        // tombstone slam
            // Soul siphon: a periodic draining pulse under the group (poison can never kill — area denial + chip).
            if (t % 160 == 80) c.groundBoltsAtMembers(1 + o / 2, 3.0, 6,
                    List.of(new PotionEffect(PotionEffectType.POISON, 80, 0, true, true)), 16);
            if (f <= 0.5 && c.once("adds50")) c.summonAdds(3, DungeonMobType.CRYPT_WALKER);   // grave risen
            if (o >= 3 && f <= 0.25 && c.once("adds25")) c.summonAdds(2 + (o - 3), DungeonMobType.GRAVEGUARD);
        }
    }

    // ------------------------------------------------------------------ Mines — The Broodmother (spider / venom / webs)

    static final class Broodmother implements BossBehavior {
        @Override public EntityType entityType() { return EntityType.SPIDER; }

        @Override public void tick(BossContext c) {
            int t = c.ticks(), o = c.order();
            double f = c.frac();
            // Venom spit — dodgeable ground pools of poison under the group.
            if (t % every(60, o, 6, 34) == 0) c.groundBoltsAtMembers(2 + o / 2, 3.0, 6,
                    List.of(new PotionEffect(PotionEffectType.POISON, 100, 0, true, true)), 15);
            // Leap — reposition onto the group then a slam.
            if (t % every(120, o, 10, 80) == 0) { c.say(Sound.ENTITY_SPIDER_AMBIENT, 1.2f, 0.7f); c.blinkNearMember(); c.telegraphedSlam(4.0, 11, 16, true); }
            // Ongoing broodling pressure.
            if (t % 140 == 40) c.summonAdds(2 + o / 2, DungeonMobType.BROODLING);
            // Below 50%: a web field (root) and a venom burst (once).
            if (f <= 0.5) {
                if (t % 90 == 0) c.zone(c.boss().getLocation(), 4.0, 90, PotionEffectType.SLOWNESS, 1, 0);
                if (c.once("venomBurst")) { c.say(Sound.ENTITY_SPIDER_HURT, 1.4f, 0.6f); c.groundBoltsAtMembers(3 + o, 3.5, 7,
                        List.of(new PotionEffect(PotionEffectType.POISON, 120, 0, true, true)), 18); }
            }
        }
    }

    // ------------------------------------------------------------------ Bastion — Emberwarden (forge / magma / armour)

    static final class Emberwarden implements BossBehavior {
        @Override public EntityType entityType() { return EntityType.WITHER_SKELETON; }

        @Override public void tick(BossContext c) {
            int t = c.ticks(), o = c.order();
            double f = c.frac();
            if (t % every(70, o, 6, 40) == 0) { c.say(Sound.ITEM_MACE_SMASH_GROUND, 1.2f, 0.8f); c.telegraphedSlam(5.0, 14, 18, true); }
            // Molten ground — a lingering fire pool under a member (damage-over-time zone, no status).
            if (t % every(90, o, 8, 55) == 0) {
                var m = c.nearestMember(24);
                if (m != null) { c.say(Sound.ENTITY_BLAZE_SHOOT, 1.0f, 0.7f); c.zone(m.getLocation(), 3.5, 80, null, 0, 4 + o); }
            }
            // Ember cone — ranged fire pools.
            if (t % 55 == 20) c.groundBoltsAtMembers(2, 3.0, 8, List.of(), 15);
            // Forge Ward — periodic defensive stance (a window to reposition, not more HP).
            if (f <= 0.6 && t % 220 == 0) { c.say(Sound.BLOCK_ANVIL_LAND, 1.0f, 0.8f); c.selfBuff(PotionEffectType.RESISTANCE, 1, 60); }
            if (f <= 0.5 && c.once("guards50")) c.summonAdds(3, DungeonMobType.FORGE_SOLDIER);
            if (o >= 3 && f <= 0.25 && c.once("guards25")) c.summonAdds(2, DungeonMobType.ASH_GUARD);
        }
    }

    // ------------------------------------------------------------------ Sculk Catacombs — The Hollow (sculk / echo / sonic)

    static final class Hollow implements BossBehavior {
        @Override public EntityType entityType() { return EntityType.WITHER_SKELETON; } // deliberately NOT a Warden

        @Override public void tick(BossContext c) {
            int t = c.ticks(), o = c.order();
            double f = c.frac();
            // Echo pulse — a resonant slam.
            if (t % every(65, o, 6, 36) == 0) { c.say(Sound.ENTITY_WARDEN_SONIC_BOOM, 1.0f, 1.2f); c.telegraphedSlam(5.0, 12, 16, false); }
            // Resonance zone — a darkness field under a member.
            if (t % every(90, o, 8, 55) == 0) {
                var m = c.nearestMember(24);
                if (m != null) c.zone(m.getLocation(), 4.0, 90, PotionEffectType.DARKNESS, 0, 0);
            }
            // Short blink / reposition.
            if (t % every(120, o, 10, 80) == 0) c.blinkNearMember();
            if (f <= 0.5 && c.once("thralls50")) c.summonAdds(3, DungeonMobType.SCULK_THRALL);
            // Below 40%: telegraphed sonic bursts.
            if (f <= 0.4 && t % 70 == 0) c.groundBoltsAtMembers(3, 4.0, 8,
                    List.of(new PotionEffect(PotionEffectType.DARKNESS, 80, 0, true, true)), 18);
        }
    }

    // ------------------------------------------------------------------ End Vault — The Voidkeeper (void / astral / gravity)

    static final class Voidkeeper implements BossBehavior {
        @Override public EntityType entityType() { return EntityType.WITHER_SKELETON; }

        @Override public void tick(BossContext c) {
            int t = c.ticks(), o = c.order();
            double f = c.frac();
            // Void bolts — ranged ground pools.
            if (t % every(55, o, 5, 32) == 0) c.groundBoltsAtMembers(2 + o / 2, 3.0, 8, List.of(), 14);
            // Gravity well — pull the group in during a slam telegraph, then collapse.
            if (t % every(120, o, 10, 80) == 0) { c.say(Sound.BLOCK_BEACON_DEACTIVATE, 1.0f, 0.6f); c.pullMembers(10, 0.7); c.telegraphedSlam(4.5, 13, 20, true); }
            // Short teleport.
            if (t % every(140, o, 10, 90) == 0) c.blinkNearMember();
            // Levitation zone under a member (arena is enclosed — no void-fling).
            if (t % 100 == 30) {
                var m = c.nearestMember(24);
                if (m != null) c.zone(m.getLocation(), 3.5, 70, PotionEffectType.LEVITATION, 0, 0);
            }
            if (f <= 0.5 && c.once("astral50")) c.summonAdds(3, DungeonMobType.VOID_WALKER);
            // Phase change below 40%: collapse + a rift-brute add.
            if (f <= 0.4 && c.once("collapse40")) { c.say(Sound.ENTITY_ENDER_DRAGON_GROWL, 1.0f, 1.2f); c.pullMembers(12, 0.9); c.summonAdds(1, DungeonMobType.RIFT_BRUTE); c.particle(Particle.EXPLOSION_EMITTER, c.boss().getLocation(), 2, 0.5); }
        }
    }
}
