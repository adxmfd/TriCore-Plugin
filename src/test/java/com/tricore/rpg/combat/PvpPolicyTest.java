package com.tricore.rpg.combat;

import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.projectiles.ProjectileSource;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link PvpPolicy} — the load-bearing PvP-vs-PvE guard (spine §5). Bukkit entities can't be
 * instantiated headlessly (paper-api is API-only, MockBukkit is banned), so we use JDK dynamic proxies over the
 * entity interfaces — enough for the {@code instanceof} + {@code getShooter} logic the predicate exercises. This
 * mirrors the proxy approach already used by the item PDC tests.
 */
class PvpPolicyTest {

    /** A proxy over {@code iface} whose {@code getShooter()} returns {@code shooter} (for projectiles). */
    private static Object proxy(Class<?> iface, ProjectileSource shooter) {
        return Proxy.newProxyInstance(PvpPolicyTest.class.getClassLoader(), new Class<?>[]{iface},
                (p, m, a) -> switch (m.getName()) {
                    case "getShooter" -> shooter;
                    case "equals" -> p == a[0];
                    case "hashCode" -> System.identityHashCode(p);
                    case "toString" -> iface.getSimpleName() + "-proxy";
                    default -> primitiveDefault(m.getReturnType());
                });
    }

    private static Object primitiveDefault(Class<?> t) {
        if (t == boolean.class) return false;
        if (t == int.class || t == short.class || t == byte.class) return 0;
        if (t == long.class) return 0L;
        if (t == double.class) return 0.0d;
        if (t == float.class) return 0.0f;
        if (t == char.class) return '\0';
        return null;
    }

    private static Player player() { return (Player) proxy(Player.class, null); }
    private static LivingEntity mob() { return (LivingEntity) proxy(LivingEntity.class, null); }
    private static Entity nonLiving() { return (Entity) proxy(Entity.class, null); }
    private static Projectile projectileFrom(ProjectileSource shooter) {
        return (Projectile) proxy(Projectile.class, shooter);
    }

    @Test
    void resolvePlayerFindsDirectPlayer() {
        Player p = player();
        assertSame(p, PvpPolicy.resolvePlayer(p));
    }

    @Test
    void resolvePlayerFindsProjectileShooter() {
        Player p = player();
        assertSame(p, PvpPolicy.resolvePlayer(projectileFrom(p)), "an arrow a player shot resolves to that player");
    }

    @Test
    void resolvePlayerIgnoresMobsAndMobProjectiles() {
        assertNull(PvpPolicy.resolvePlayer(mob()), "a mob is not a player cause");
        assertNull(PvpPolicy.resolvePlayer(projectileFrom(mob())), "a skeleton's arrow is not a player cause");
        assertNull(PvpPolicy.resolvePlayer(projectileFrom(null)), "an ownerless projectile is not a player cause");
    }

    @Test
    void isPlayerTargetOnlyForPlayers() {
        assertTrue(PvpPolicy.isPlayerTarget(player()));
        assertFalse(PvpPolicy.isPlayerTarget(mob()));
        assertFalse(PvpPolicy.isPlayerTarget(nonLiving()));
    }

    @Test
    void eligibleTargetIsLivingNonPlayerOnly() {
        assertTrue(PvpPolicy.eligibleTarget(mob()), "a mob is a valid PvE ability target");
        assertFalse(PvpPolicy.eligibleTarget(player()), "a player is never an ability target (PvE-only)");
        assertFalse(PvpPolicy.eligibleTarget(nonLiving()), "a non-living entity is not an ability target");
    }
}
