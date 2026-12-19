package com.tricore.monument.blessing;

import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Ghast;
import org.bukkit.entity.Hoglin;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Phantom;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Shulker;
import org.bukkit.entity.Slime;
import org.bukkit.entity.Wither;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerExpChangeEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Merchant;
import org.bukkit.inventory.MerchantInventory;
import org.bukkit.inventory.MerchantRecipe;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.projectiles.ProjectileSource;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The event-driven Monument Blessing effects, all gated by {@link BlessingManager#isActive(String)} so they apply
 * only while the matching relic is inserted. Every effect is a natural gameplay buff (no commands involved):
 * <ul>
 *   <li><b>Fortune's Favor</b> — a small chance of one bonus drop when mining a <em>naturally-generated</em> ore.
 *       Player-placed ores are tracked and excluded, so place→break→repeat can't farm it.</li>
 *   <li><b>Nature's Blessing</b> — a chance to advance a growing crop an extra stage (hooked into growth events,
 *       never a block scan).</li>
 *   <li><b>Strength in Numbers</b> (Unity) — small PvE/environmental damage resistance that scales with the number
 *       of nearby real players. Never reduces PvP damage.</li>
 *   <li><b>Wanderer's Bargain</b> — cheaper villager trades (adjusts the trade's special price on open; no Hero of
 *       the Village effect, no permanent rewrite of trade data).</li>
 *   <li><b>Ancient Wisdom</b> — +% experience from natural gameplay (hooked into {@link PlayerExpChangeEvent}).</li>
 *   <li><b>Hero's Blessing</b> (Trial) — +% damage vs hostile mobs and +% mob-damage resistance. Never affects PvP.</li>
 * </ul>
 */
public final class BlessingEffectsListener implements Listener {

    private final JavaPlugin plugin;
    private final BlessingManager blessings;

    /** Ore blocks placed by players (world:x:y:z), excluded from Fortune's bonus. In-memory (per session). */
    private final Set<String> placedOres = new HashSet<>();

    private static final Set<Material> DEFAULT_ORES = defaultOres();

    public BlessingEffectsListener(JavaPlugin plugin, BlessingManager blessings) {
        this.plugin = plugin;
        this.blessings = blessings;
    }

    // ------------------------------------------------------------------ Fortune's Favor

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        Material m = event.getBlock().getType();
        if (eligibleOres().contains(m)) placedOres.add(key(event.getBlock()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        boolean wasPlaced = placedOres.remove(key(block));
        if (!blessings.isActive(Blessing.FORTUNE)) return;
        if (!eligibleOres().contains(block.getType())) return;
        if (wasPlaced) return; // player-placed — no bonus (exploit guard)
        if (!event.isDropItems()) return; // silk-touch/instabreak-into-inventory handled by vanilla; bonus real drops only
        double chance = blessings.frac("fortune", "bonus-drop-chance", null, 0.05);
        if (ThreadLocalRandom.current().nextDouble() >= chance) return;

        ItemStack tool = event.getPlayer().getInventory().getItemInMainHand();
        for (ItemStack drop : block.getDrops(tool, event.getPlayer())) { // respects Silk Touch / Fortune → normal result
            if (drop == null || drop.getType().isAir()) continue;
            ItemStack bonus = drop.clone();
            bonus.setAmount(1); // one additional normal drop
            block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 0.5, 0.5), bonus);
            break;
        }
    }

    // ------------------------------------------------------------------ Nature's Blessing

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGrow(BlockGrowEvent event) {
        if (!blessings.isActive(Blessing.NATURE)) return;
        Set<Material> only = eligibleCrops();
        if (!only.isEmpty() && !only.contains(event.getBlock().getType())
                && !only.contains(event.getNewState().getType())) return;
        double bonus = blessings.frac("nature", "crop-growth", "crop-growth-bonus", 0.15);
        if (ThreadLocalRandom.current().nextDouble() >= bonus) return;
        if (event.getNewState().getBlockData() instanceof Ageable age && age.getAge() < age.getMaximumAge()) {
            age.setAge(age.getAge() + 1); // an extra growth stage this tick
            event.getNewState().setBlockData(age);
        }
    }

    // ------------------------------------------------------------------ Strength in Numbers (Unity) — PvE only

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onUnityDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        if (!blessings.isActive(Blessing.UNITY)) return;
        // Exclude PvP entirely: any damage a player caused — melee, projectile, or primed TNT — gets no resistance.
        if (event instanceof EntityDamageByEntityEvent byEntity && playerCause(byEntity.getDamager()) != null) return;

        double radius = Math.max(1, blessings.d("unity", "radius", 16));
        int nearby = nearbyRealPlayers(victim, radius);
        if (nearby <= 0) return;

        double resist = nearby == 1 ? blessings.frac("unity", "resistance-one", null, 0.03)
                : nearby == 2 ? blessings.frac("unity", "resistance-two", null, 0.04)
                : blessings.frac("unity", "resistance-three-plus", null, 0.05);
        double cap = blessings.frac("unity", "max-resistance", null, 0.05);
        resist = Math.max(0, Math.min(cap, resist));
        if (resist > 0) event.setDamage(event.getDamage() * (1 - resist));
    }

    // ------------------------------------------------------------------ Wanderer's Bargain — villager trade discounts

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMerchantOpen(InventoryOpenEvent event) {
        if (!(event.getInventory() instanceof MerchantInventory inv)) return;
        boolean active = blessings.isActive(Blessing.COMBAT);
        double discount = active ? Math.max(0, Math.min(0.9, blessings.frac("combat", "trade-discount", null, 0.20))) : 0;

        Merchant merchant = inv.getMerchant();
        List<MerchantRecipe> recipes = merchant.getRecipes();
        if (recipes.isEmpty()) return;
        List<MerchantRecipe> updated = new ArrayList<>(recipes.size());
        boolean changed = false;
        for (MerchantRecipe r : recipes) {
            int special;
            if (discount > 0) {
                int baseCost = r.getIngredients().isEmpty() ? 0 : r.getIngredients().get(0).getAmount();
                special = -(int) Math.floor(baseCost * discount);
                if (baseCost + special < 1) special = 1 - baseCost; // never below one of the first ingredient
            } else {
                // Blessing inactive: clear only OUR (negative) discount, leaving vanilla demand surcharges alone —
                // so removing the relic self-heals lingering discounts (incl. wandering traders) without rewriting data.
                special = Math.max(0, r.getSpecialPrice());
            }
            if (r.getSpecialPrice() != special) {
                r.setSpecialPrice(special);
                changed = true;
            }
            updated.add(r);
        }
        if (changed) merchant.setRecipes(updated);
    }

    // ------------------------------------------------------------------ Ancient Wisdom — +% experience

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExp(PlayerExpChangeEvent event) {
        if (!blessings.isActive(Blessing.ANCIENT)) return;
        int amount = event.getAmount();
        if (amount <= 0) return;
        double bonus = Math.max(0, blessings.frac("ancient", "xp-bonus", null, 0.10));
        if (bonus <= 0) return;
        double raw = amount * (1 + bonus);
        int newAmount = (int) Math.floor(raw);
        if (ThreadLocalRandom.current().nextDouble() < (raw - newAmount)) newAmount++; // fair fractional rounding
        event.setAmount(newAmount);
    }

    // ------------------------------------------------------------------ Hero's Blessing (Trial) — PvE only

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCombat(EntityDamageByEntityEvent event) {
        if (!blessings.isActive(Blessing.TRIAL)) return;
        Entity victim = event.getEntity();

        // Offensive: player hitting a hostile mob → +% damage. NEVER player-vs-player.
        Player attacker = resolvePlayer(event.getDamager());
        if (attacker != null && !(victim instanceof Player) && offensiveEligible(victim)) {
            double bonus = blessings.frac("trial", "pve-damage", "pve-damage-bonus", 0.10);
            if (bonus > 0) event.setDamage(event.getDamage() * (1 + bonus));
            return;
        }

        // Defensive: hostile mob hitting a player → -% damage, incl. its ranged projectiles (skeleton arrows, blaze
        // fireballs, etc). NEVER reduces PvP damage — resolvePlayer(...)==null excludes any player-shot projectile.
        if (victim instanceof Player && resolvePlayer(event.getDamager()) == null && isHostileSource(event.getDamager())) {
            double resist = Math.max(0, Math.min(0.9, blessings.frac("trial", "pve-resistance", "mob-resistance", 0.10)));
            if (resist > 0) event.setDamage(event.getDamage() * (1 - resist));
        }
    }

    // ------------------------------------------------------------------ helpers

    /** Trial's offensive bonus applies to hostile mobs; passive mobs only if explicitly enabled. */
    private boolean offensiveEligible(Entity victim) {
        if (isHostile(victim)) return true;
        return blessings.b("trial", "include-passive-mobs", false)
                && victim instanceof LivingEntity && !(victim instanceof Player);
    }

    /** Counts genuine online survival/adventure players (excluding the victim, spectators, NPCs) within {@code radius}. */
    private int nearbyRealPlayers(Player victim, double radius) {
        int count = 0;
        for (Entity e : victim.getNearbyEntities(radius, radius, radius)) {
            if (!(e instanceof Player other)) continue;
            if (other.equals(victim) || other.isDead() || !other.isValid()) continue;
            GameMode gm = other.getGameMode();
            if (gm != GameMode.SURVIVAL && gm != GameMode.ADVENTURE) continue; // no spectators/creative
            if (other.hasMetadata("NPC")) continue; // defensive: exclude NPC/fake players
            count++;
        }
        return count;
    }

    private Set<Material> eligibleOres() {
        return materialSet(blessings != null ? blessings.stringList("fortune", "ores") : null, DEFAULT_ORES);
    }

    /** Optional crop whitelist for Nature's Blessing; empty = every growable plant (BlockGrowEvent already scopes it). */
    private Set<Material> eligibleCrops() {
        return materialSet(blessings != null ? blessings.stringList("nature", "crops") : null, Set.of());
    }

    private static Set<Material> materialSet(List<String> names, Set<Material> fallback) {
        if (names == null || names.isEmpty()) return fallback;
        Set<Material> out = new HashSet<>();
        for (String s : names) {
            try {
                out.add(Material.valueOf(s.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return out.isEmpty() ? fallback : out;
    }

    private static Player resolvePlayer(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile proj) {
            ProjectileSource src = proj.getShooter();
            if (src instanceof Player p) return p;
        }
        return null;
    }

    /** The player responsible for {@code damager}: a direct hit, a projectile they shot, or TNT they primed. */
    private static Player playerCause(Entity damager) {
        Player direct = resolvePlayer(damager);
        if (direct != null) return direct;
        if (damager instanceof org.bukkit.entity.TNTPrimed tnt && tnt.getSource() instanceof Player src) return src;
        return null;
    }

    /** True if the damage comes from a hostile mob directly OR its projectile — never from a player projectile. */
    private static boolean isHostileSource(Entity damager) {
        if (isHostile(damager)) return true;
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Entity src) return isHostile(src);
        return false;
    }

    private static boolean isHostile(Entity e) {
        return e instanceof Monster || e instanceof Slime || e instanceof Ghast || e instanceof Phantom
                || e instanceof Hoglin || e instanceof Shulker || e instanceof EnderDragon || e instanceof Wither;
    }

    private static String key(Block b) {
        return b.getWorld().getName() + ":" + b.getX() + ":" + b.getY() + ":" + b.getZ();
    }

    private static Set<Material> defaultOres() {
        Set<Material> out = new HashSet<>();
        String[] names = {
                "COAL_ORE", "DEEPSLATE_COAL_ORE", "IRON_ORE", "DEEPSLATE_IRON_ORE", "COPPER_ORE",
                "DEEPSLATE_COPPER_ORE", "GOLD_ORE", "DEEPSLATE_GOLD_ORE", "REDSTONE_ORE", "DEEPSLATE_REDSTONE_ORE",
                "LAPIS_ORE", "DEEPSLATE_LAPIS_ORE", "DIAMOND_ORE", "DEEPSLATE_DIAMOND_ORE", "EMERALD_ORE",
                "DEEPSLATE_EMERALD_ORE", "NETHER_QUARTZ_ORE", "NETHER_GOLD_ORE", "ANCIENT_DEBRIS"};
        for (String n : names) {
            try {
                out.add(Material.valueOf(n));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return out;
    }
}
