package com.tricore.dungeon.mob;

import com.tricore.dungeon.DungeonManager;
import com.tricore.dungeon.instance.DungeonInstance;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Zombie;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * The single authoritative dungeon-mob spawner ({@code dungeon-combat} spec Part 1). Every room enemy is created here
 * so its attributes (HP/damage/armour/toughness/speed/knockback-resistance/scale), visible presentation, PDC identity
 * (run + room + type + class), instance mob-tracking, and anti-farm invariants are applied in exactly one place — no
 * scattered per-listener attribute edits. HP is scaled via {@link MobScaling} and set through the vanilla
 * MAX_HEALTH attribute's EFFECTIVE (1024-clamped) value, so an elite/miniboss whose scaled HP exceeds the cap can
 * never abort its own spawn (the guard that keeps a run from hanging — the same pattern the boss uses).
 */
public final class DungeonMobFactory {

    private final JavaPlugin plugin;
    private final DungeonManager manager;
    private volatile PartyScaling party;

    // PDC identity (the run/instance tag is applied via DungeonManager.tagEntity — shared with boss/purge/geofence).
    private final NamespacedKey dungeonMobKey; // BYTE 1 — "this is an engine-spawned dungeon mob" (anti-farm marker)
    private final NamespacedKey mobTypeKey;    // STRING — the DungeonMobType id
    private final NamespacedKey mobClassKey;   // STRING — normal/elite/miniboss
    private final NamespacedKey mobRoomKey;    // INTEGER — the run-room index this mob belongs to
    private final NamespacedKey ehpFactorKey;  // DOUBLE — effective-HP damage factor (see EFFECTIVE-HP note)

    public DungeonMobFactory(JavaPlugin plugin, DungeonManager manager, PartyScaling party) {
        this.plugin = plugin;
        this.manager = manager;
        this.party = party != null ? party : PartyScaling.defaults();
        this.dungeonMobKey = new NamespacedKey(plugin, "dungeon_mob");
        this.mobTypeKey = new NamespacedKey(plugin, "dungeon_mob_type");
        this.mobClassKey = new NamespacedKey(plugin, "dungeon_mob_class");
        this.mobRoomKey = new NamespacedKey(plugin, "dungeon_mob_room");
        this.ehpFactorKey = new NamespacedKey(plugin, "dungeon_ehp_factor");
    }

    /** Swap in reloaded party-scaling tables (called from {@code DungeonMobManager.reloadConfig}). */
    public void setPartyScaling(PartyScaling party) {
        if (party != null) this.party = party;
    }

    public PartyScaling partyScaling() {
        return party;
    }

    /**
     * Spawn one fully-configured dungeon mob of {@code type} at {@code at}, scaled for {@code inst}'s difficulty +
     * {@code partySize}, tagged for {@code inst}/{@code roomIndex}, and registered into the instance's room-mob set.
     * Returns the live {@link Mob}, or null if the entity could not be created. Never throws.
     */
    public Mob spawn(DungeonInstance inst, int roomIndex, DungeonMobType type, Location at, int partySize) {
        return build(inst, roomIndex, type, at, partySize, true);
    }

    /**
     * Spawn a family-themed BOSS ADD: fully configured like a room mob (attributes / armour / PDC identity / anti-farm)
     * but NOT registered into any room's mob set — a boss room completes on boss death, never on room-clear, so adds must
     * not gate progression (the boss tracks them for cleanup + {@code isAdd} room-clear exclusion). Returns the Mob or null.
     */
    public Mob spawnBossAdd(DungeonInstance inst, DungeonMobType type, Location at, int partySize) {
        return build(inst, -1, type, at, partySize, false);
    }

    private Mob build(DungeonInstance inst, int roomIndex, DungeonMobType type, Location at, int partySize, boolean trackInRoom) {
        if (inst == null || type == null || at == null) return null;
        World world = at.getWorld();
        if (world == null || !manager.isDungeonWorld(world)) return null; // never spawn a dungeon mob outside the void world
        MobSpec spec = MobScaling.resolve(type, inst.difficulty(), party, Math.max(1, partySize));

        Entity e = world.spawnEntity(at, type.entity());
        if (!(e instanceof Mob m)) {
            e.remove();
            return null;
        }
        m.setPersistent(false);        // instance-scoped: reconcile/teardown removes it, never a save-file orphan
        m.setRemoveWhenFarAway(false); // the party may range across a room without despawning the pack
        manager.tagEntity(inst, m);    // run tag (shared purge/geofence key)
        try {
            var pdc = m.getPersistentDataContainer();
            pdc.set(dungeonMobKey, PersistentDataType.BYTE, (byte) 1);
            pdc.set(mobTypeKey, PersistentDataType.STRING, type.id());
            pdc.set(mobClassKey, PersistentDataType.STRING, type.mobClass().id());
            pdc.set(mobRoomKey, PersistentDataType.INTEGER, roomIndex);

            if (m instanceof Zombie z) {
                z.setBaby(false);
                // The dungeon void world runs at noon and one authored room (the crossroads) has an open ceiling, so
                // exposed zombies/husks would otherwise burn. Dungeon mobs never burn in daylight (Husk extends Zombie).
                try {
                    z.setShouldBurnInDay(false);
                } catch (Throwable ignored) {
                }
            } else if (m instanceof Ageable ag) ag.setAdult();
            // Every family's ranged unit is a plain SKELETON (a separate hierarchy from Zombie) — it must not ignite in
            // an open-ceiling authored room either, or the ranged threat burns to death before the party arrives.
            if (m instanceof org.bukkit.entity.AbstractSkeleton sk) {
                try {
                    sk.setShouldBurnInDay(false);
                } catch (Throwable ignored) {
                }
            }

            applyName(m, type);
            applyAttributes(m, spec);
            applyEquipment(m, spec);
        } catch (Throwable t) {
            plugin.getLogger().warning("[Dungeon] mob setup failed for " + type.id() + ": " + t);
        }
        if (trackInRoom) inst.addRoomMob(roomIndex, m.getUniqueId());
        return m;
    }

    // ------------------------------------------------------------------ presentation

    private void applyName(Mob m, DungeonMobType type) {
        switch (type.mobClass()) {
            case ELITE -> {
                m.customName(Component.text("✦ " + type.displayName(), NamedTextColor.GOLD));
                m.setCustomNameVisible(true);
                m.setGlowing(true);
            }
            case MINIBOSS -> {
                m.customName(Component.text("☠ " + type.displayName(), NamedTextColor.DARK_PURPLE));
                m.setCustomNameVisible(true);
                m.setGlowing(true);
            }
            default -> {
                m.customName(Component.text(type.displayName()));
                m.setCustomNameVisible(false); // no giant hologram clutter on basic mobs (spec Part 12)
            }
        }
    }

    // ------------------------------------------------------------------ attributes

    private void applyAttributes(Mob m, MobSpec spec) {
        // MAX_HEALTH: set base, then read the EFFECTIVE (1024-clamped) value and set health to it. setHealth(>max)
        // throws — which would abort the spawn and leave a room un-clearable — so we never pass the raw scaled value.
        // EFFECTIVE-HP: the vanilla attribute caps at 1024, so a big elite/miniboss (e.g. mythic-5p miniboss ≈2870)
        // would otherwise be indistinguishable from any other clamped tier and party-scaling above the cap would be a
        // no-op. When the intended HP exceeds the cap we stamp a damage FACTOR (eff/intended, <1); DungeonMobManager's
        // damage listener scales incoming damage by it so the mob's true effective HP equals the intended value.
        AttributeInstance hp = m.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null) {
            double intended = Math.max(1, spec.hp());
            hp.setBaseValue(intended);
            double eff = hp.getValue();
            try {
                m.setHealth(eff > 0 ? eff : 1);
            } catch (Throwable ignored) {
            }
            if (intended > eff + 0.5) {
                m.getPersistentDataContainer().set(ehpFactorKey, PersistentDataType.DOUBLE, eff / intended);
            }
        }
        setBase(m, Attribute.ATTACK_DAMAGE, Math.max(0, spec.damage()));
        mult(m, Attribute.MOVEMENT_SPEED, spec.speedMult());
        AttributeInstance kb = m.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        if (kb != null) kb.setBaseValue(clamp01(spec.knockbackResist()));
        AttributeInstance fr = m.getAttribute(Attribute.FOLLOW_RANGE);
        if (fr != null && fr.getBaseValue() < 40) fr.setBaseValue(40); // engage across a full room
        if (spec.sizeScale() != 1.0) setBase(m, Attribute.SCALE, spec.sizeScale());
        // Armour: worn plate supplies it for armoured kits (set only toughness there to avoid double-counting); the
        // ARMOR attribute is used only for mobs with no worn armour.
        if (spec.armorKit() == MobArmorKit.NONE && spec.armor() > 0) {
            setBase(m, Attribute.ARMOR, spec.armor());
        }
        if (spec.armorToughness() > 0) setBase(m, Attribute.ARMOR_TOUGHNESS, spec.armorToughness());
    }

    private static void setBase(Mob m, Attribute attr, double value) {
        AttributeInstance a = m.getAttribute(attr);
        if (a != null) a.setBaseValue(value);
    }

    private static void mult(Mob m, Attribute attr, double factor) {
        if (factor == 1.0) return;
        AttributeInstance a = m.getAttribute(attr);
        if (a != null) a.setBaseValue(a.getBaseValue() * factor);
    }

    private static double clamp01(double v) {
        return Math.max(0, Math.min(1, v));
    }

    // ------------------------------------------------------------------ equipment (visible armour + archer bow)

    private void applyEquipment(Mob m, MobSpec spec) {
        EntityEquipment eq = m.getEquipment();
        if (eq == null) return;
        // Anti-farm: nothing a dungeon mob holds ever drops — this covers vanilla default weapons populated at spawn
        // (a wither skeleton's stone sword, any skeleton's bow) as well as anything we set below. Done up front so it
        // applies even to mobs that take an early return in the armour switch (MobArmorKit.NONE).
        eq.setItemInMainHandDropChance(0f);
        eq.setItemInOffHandDropChance(0f);
        // Bone Archer needs a bow to shoot (its melee ATTACK_DAMAGE stays low; ranged is the threat).
        if (spec.ability() == MobAbility.CURSED_ARROW && spec.type().entity().name().contains("SKELETON")) {
            eq.setItemInMainHand(new ItemStack(Material.BOW));
            eq.setItemInMainHandDropChance(0f);
        }
        switch (spec.armorKit()) {
            case IRON_PARTIAL -> {
                eq.setHelmet(new ItemStack(Material.IRON_HELMET));
                eq.setChestplate(new ItemStack(Material.IRON_CHESTPLATE));
            }
            case IRON_FULL -> {
                eq.setHelmet(new ItemStack(Material.IRON_HELMET));
                eq.setChestplate(new ItemStack(Material.IRON_CHESTPLATE));
                eq.setLeggings(new ItemStack(Material.IRON_LEGGINGS));
                eq.setBoots(new ItemStack(Material.IRON_BOOTS));
            }
            case NONE -> {
                return;
            }
        }
        // Anti-farm: no equipped piece ever drops.
        eq.setHelmetDropChance(0f);
        eq.setChestplateDropChance(0f);
        eq.setLeggingsDropChance(0f);
        eq.setBootsDropChance(0f);
    }

    // ------------------------------------------------------------------ identity read-back (mobinfo / debug)

    public boolean isDungeonMob(Entity e) {
        return e != null && e.getPersistentDataContainer().has(dungeonMobKey, PersistentDataType.BYTE);
    }

    public String typeId(Entity e) {
        return e == null ? null : e.getPersistentDataContainer().get(mobTypeKey, PersistentDataType.STRING);
    }

    public DungeonMobType type(Entity e) {
        return DungeonMobType.byId(typeId(e));
    }

    public MobClass mobClass(Entity e) {
        return MobClass.fromId(e == null ? null : e.getPersistentDataContainer().get(mobClassKey, PersistentDataType.STRING));
    }

    public int roomIndex(Entity e) {
        if (e == null) return -1;
        Integer r = e.getPersistentDataContainer().get(mobRoomKey, PersistentDataType.INTEGER);
        return r == null ? -1 : r;
    }

    /**
     * The effective-HP damage factor stamped on an over-1024-HP mob/boss (eff/intended, in (0,1)); 1.0 for any entity
     * without the tag. DungeonMobManager's damage listener multiplies incoming damage by this so a clamped mob still
     * takes its full intended effective HP to kill. Reads any entity, so it also covers the boss (which stamps the
     * same key).
     */
    public double effectiveHpFactor(Entity e) {
        if (e == null) return 1.0;
        Double f = e.getPersistentDataContainer().get(ehpFactorKey, PersistentDataType.DOUBLE);
        return (f == null || f <= 0 || f >= 1.0) ? 1.0 : f;
    }
}
