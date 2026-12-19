package com.tricore.rpg.socket;

import com.destroystokyo.paper.event.player.PlayerArmorChangeEvent;
import com.tricore.item.ItemKeys;
import com.tricore.rpg.ability.AbilityCooldownService;
import com.tricore.rpg.ability.AbilityRegistry;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The worn-set <b>Stone</b> engine (R8). It recomputes a player's Stone loadout on any armour change (Paper
 * {@link PlayerArmorChangeEvent}), join, respawn, and world-change, sums each {@link StoneStat} across the (up to
 * four) worn pieces, hard-caps the total to each Stone's ceiling, and:
 * <ul>
 *   <li><b>Attribute Stones</b> — writes ONE keyed {@link AttributeModifier} of the capped sum per stat (movement,
 *       health, knockback-resistance, attack-knockback, block-break, oxygen, water-movement, burning-time), always
 *       <b>fully cleared and re-applied</b> so swapping armour can never stack a value past its cap.</li>
 *   <li><b>Combat / Regen / Cooldown Stones</b> — stored in a per-player snapshot that {@link StoneCombatListener}
 *       (Guard/Feather/Ward/Fortitude/Precision/Recovery) and this service's ticker (Ability = Tome-cooldown
 *       recovery, behind a STRICT global ceiling) read live.</li>
 * </ul>
 *
 * <p>Mirrors {@code BlessingManager}'s keyed-modifier reconcile discipline (remove-by-key then re-add) and health
 * clamp, so removing a Vitality Stone can never leave current health above the new maximum.
 */
public final class StoneEffectService implements Listener {

    private final JavaPlugin plugin;
    private final ItemKeys keys;
    private final AbilityCooldownService abilityCooldowns; // the SHARED tome-ability cooldowns (Ability Stone accelerates)
    private final AbilityRegistry abilities;

    /** Per-player capped Stone totals (every stat, so the combat listener + ticker can read one snapshot). */
    private final Map<UUID, Map<StoneStat, Double>> loadouts = new HashMap<>();
    /** One stable modifier key per attribute-backed Stone (namespaced {@code tricore:socket_stone_<id>}). */
    private final Map<StoneStat, NamespacedKey> attrKeys = new EnumMap<>(StoneStat.class);

    private BukkitTask ticker;
    private RuneEffectService runeEffects; // for PASSIVE rune re-application on the shared ticker (injected)
    private RuneHud hud;                    // for the rune HUD refresh on the shared ticker (injected)

    public StoneEffectService(JavaPlugin plugin, ItemKeys keys, AbilityCooldownService abilityCooldowns,
                              AbilityRegistry abilities) {
        this.plugin = plugin;
        this.keys = keys;
        this.abilityCooldowns = abilityCooldowns;
        this.abilities = abilities;
        for (StoneStat s : StoneStat.values()) {
            if (s.kind() == StoneStat.Kind.ATTRIBUTE) {
                attrKeys.put(s, new NamespacedKey(plugin, "socket_" + s.id()));
            }
        }
    }

    /** Wire the shared-ticker consumers (called by RpgModule after all socket services exist). */
    public void setRuneHooks(RuneEffectService runeEffects, RuneHud hud) {
        this.runeEffects = runeEffects;
        this.hud = hud;
    }

    // ------------------------------------------------------------------ snapshot read API

    /** The capped total for {@code stat} on {@code player} (0 when none worn). Read by the combat listener + ticker. */
    public double value(Player player, StoneStat stat) {
        Map<StoneStat, Double> m = loadouts.get(player.getUniqueId());
        if (m == null) return 0.0;
        Double v = m.get(stat);
        return v == null ? 0.0 : v;
    }

    // ------------------------------------------------------------------ recompute

    /** Read the config per-piece / cap for a Stone (in-code defaults from the enum). */
    private double perPiece(StoneStat s) {
        return Math.max(0, plugin.getConfig().getDouble("dungeon.rpg.socket.stone." + s.id() + ".per-piece", s.defPerPiece()));
    }

    private double cap(StoneStat s) {
        double cap = Math.max(0, plugin.getConfig().getDouble("dungeon.rpg.socket.stone." + s.id() + ".cap", s.defCap()));
        if (s == StoneStat.ABILITY) cap = Math.min(cap, StoneStat.ABILITY_HARD_CAP); // STRICT global ceiling
        return cap;
    }

    /**
     * Recompute {@code player}'s Stone loadout from their worn pieces: sum per-piece × count, hard-cap each stat,
     * store the snapshot, then reconcile every attribute-backed Stone's keyed modifier to exactly match (removing
     * any stale copy first) and clamp health. Idempotent — safe to call as often as needed.
     */
    public void recompute(Player player) {
        if (player == null) return;
        Map<StoneStat, Integer> counts = SocketItems.wornStoneCounts(player, keys);
        Map<StoneStat, Double> totals = new EnumMap<>(StoneStat.class);
        for (StoneStat s : StoneStat.values()) {
            int c = counts.getOrDefault(s, 0);
            if (c <= 0) continue;
            double total = Math.min(cap(s), perPiece(s) * c);
            if (total > 0) totals.put(s, total);
        }
        loadouts.put(player.getUniqueId(), totals);

        // Attribute Stones — reconcile each keyed modifier (remove-by-key, then add the capped sum).
        for (StoneStat s : StoneStat.values()) {
            if (s.kind() != StoneStat.Kind.ATTRIBUTE) continue;
            double v = totals.getOrDefault(s, 0.0);
            setModifier(player, s.attribute(), attrKeys.get(s), s.operation(), v * s.sign());
        }
        clampHealth(player);
    }

    /** Idempotently set (or clear) a single keyed modifier of {@code amount} on {@code attribute}. */
    private void setModifier(Player p, Attribute attribute, NamespacedKey key,
                            AttributeModifier.Operation op, double amount) {
        AttributeInstance inst = p.getAttribute(attribute);
        if (inst == null) return;
        for (AttributeModifier m : new ArrayList<>(inst.getModifiers())) {
            if (key.equals(m.getKey())) inst.removeModifier(m);
        }
        if (amount != 0.0) {
            inst.addModifier(new AttributeModifier(key, amount, op));
        }
    }

    /** Clamp current health to the (possibly reduced) maximum so removing a Vitality Stone can't over-heal. */
    private void clampHealth(Player p) {
        AttributeInstance hp = p.getAttribute(Attribute.MAX_HEALTH);
        if (hp != null && p.getHealth() > hp.getValue()) p.setHealth(hp.getValue());
    }

    // ------------------------------------------------------------------ events

    @EventHandler
    public void onArmorChange(PlayerArmorChangeEvent e) {
        recompute(e.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        recompute(e.getPlayer());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent e) {
        recompute(e.getPlayer());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        // Re-assert a tick after the respawned entity's attributes settle (mirrors BlessingManager).
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (e.getPlayer().isOnline()) recompute(e.getPlayer());
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        loadouts.remove(id);              // transient — attributes reset on relog; nothing to strip offline
        if (hud != null) hud.remove(id);  // drop the player's rune HUD boss bar so it never leaks in the bars map
    }

    // ------------------------------------------------------------------ lifecycle + shared ticker

    public void start() {
        for (Player p : Bukkit.getOnlinePlayers()) recompute(p); // pick up anyone already online (reload)
        if (ticker == null) {
            int interval = Math.max(1, plugin.getConfig().getInt("dungeon.rpg.socket.tick-interval-ticks", 10));
            ticker = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(interval), interval, interval);
        }
    }

    private void tick(int intervalTicks) {
        long intervalMs = intervalTicks * 50L;
        int passiveDur = intervalTicks + 40;
        for (Player p : Bukkit.getOnlinePlayers()) {
            // Ability Stone — accelerate Tome-ability cooldown recovery (STRICT capped), skimming a slice each tick.
            double cdr = value(p, StoneStat.ABILITY);
            if (cdr > 0) {
                long skim = Math.round(intervalMs * Math.min(StoneStat.ABILITY_HARD_CAP, cdr));
                if (skim > 0) {
                    for (var a : abilities.all()) abilityCooldowns.reduce(p.getUniqueId(), a.id(), skim);
                }
            }
            // Rune PASSIVE effects (ambient potions) + rune HUD, folded onto this one ticker (no extra schedulers).
            if (runeEffects != null) runeEffects.tickPassives(p, passiveDur);
            if (hud != null) hud.update(p);
        }
    }

    /** Strip every keyed Stone modifier from all online players + clear snapshots + stop the ticker (module disable). */
    public void disable() {
        if (ticker != null) {
            ticker.cancel();
            ticker = null;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            for (StoneStat s : StoneStat.values()) {
                if (s.kind() == StoneStat.Kind.ATTRIBUTE) {
                    setModifier(p, s.attribute(), attrKeys.get(s), s.operation(), 0.0);
                }
            }
            clampHealth(p);
        }
        loadouts.clear();
    }
}
