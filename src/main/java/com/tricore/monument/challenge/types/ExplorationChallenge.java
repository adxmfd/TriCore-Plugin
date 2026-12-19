package com.tricore.monument.challenge.types;

import com.tricore.monument.challenge.ChallengeManager;
import com.tricore.monument.challenge.RelicChallenge;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Biome;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Relic of Exploration — a server-wide biome-discovery challenge. Whenever ANY player is the first on the
 * server to stand in one of the required biomes, that biome is permanently discovered <em>for everyone</em>,
 * announced, and the shared counter advances. When enough biomes are found the relic is awarded.
 *
 * <p>Performance: we sample each online player's biome on a slow timer (default every 2s) rather than doing a
 * lookup per {@link org.bukkit.event.player.PlayerMoveEvent}, cache the discovered set in the persisted store,
 * and the manager {@link #disable()}s this challenge (cancelling the timer) the moment it completes — so no
 * exploration work happens once the relic is done.
 */
public final class ExplorationChallenge implements RelicChallenge {

    public static final String RELIC = "exploration";
    private static final String KEY_BIOMES = "biomes";

    /** Default required biomes (~half common, half uncommon). Stored as lowercase minecraft biome paths. */
    private static final List<String> DEFAULT_BIOMES = List.of(
            // common / easy
            "plains", "forest", "birch_forest", "taiga", "desert", "savanna", "swamp", "snowy_plains",
            "ocean", "dark_forest",
            // uncommon / harder
            "badlands", "jungle", "bamboo_jungle", "cherry_grove", "mangrove_swamp", "mushroom_fields",
            "ice_spikes", "pale_garden", "warm_ocean", "deep_dark");

    private final ChallengeManager cm;
    private BukkitTask task;

    public ExplorationChallenge(ChallengeManager cm) {
        this.cm = cm;
    }

    @Override
    public String relicId() {
        return RELIC;
    }

    @Override
    public String displayName() {
        return "Exploration";
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void enable() {
        if (task != null) return;
        int interval = Math.max(20, cfgInt("check-interval-ticks", 40));
        task = Bukkit.getScheduler().runTaskTimer(cm.plugin(), this::sample, interval, interval);
    }

    @Override
    public void disable() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private void sample() {
        if (isObjectiveComplete()) {
            disable();
            return;
        }
        List<String> required = requiredList();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (ChallengeManager.ignore(p)) continue; // spectators don't discover biomes
            String biome = biomeIdAt(p.getLocation());
            if (biome == null || !required.contains(biome)) continue;
            if (cm.progress().setContains(RELIC, KEY_BIOMES, biome)) continue; // already found
            discover(biome, p);
        }
    }

    private void discover(String biome, Player finder) {
        if (!cm.progress().addToSet(RELIC, KEY_BIOMES, biome)) return; // lost a race — someone else logged it
        cm.progress().setString(RELIC, "log." + biome, finder.getUniqueId() + "@" + System.currentTimeMillis());
        int count = cm.progress().setSize(RELIC, KEY_BIOMES);
        int target = target();

        String fmt = cfg("discover-announce",
                "<newline><gradient:#55FFFF:#FFFFFF>✦ NEW BIOME DISCOVERED ✦</gradient><newline>"
                        + "<white><player></white> <gray>discovered</gray> <aqua><biome></aqua><gray>!</gray><newline>"
                        + "<yellow>Exploration Progress: <white><current></white> / <white><target></white><newline>");
        cm.announce(fmt,
                Placeholder.unparsed("player", finder.getName()),
                Placeholder.unparsed("biome", pretty(biome)),
                Placeholder.unparsed("current", Integer.toString(count)),
                Placeholder.unparsed("target", Integer.toString(target)));
        for (Player p : Bukkit.getOnlinePlayers()) {
            try {
                p.playSound(net.kyori.adventure.sound.Sound.sound(
                        net.kyori.adventure.key.Key.key("entity.experience_orb.pickup"),
                        net.kyori.adventure.sound.Sound.Source.MASTER, 0.7f, 1.3f));
            } catch (Throwable ignored) {
            }
        }
        cm.refreshDisplay(RELIC);

        if (count >= target) {
            cm.onObjectiveComplete(RELIC, finder); // manager announces completion + awards the relic
        }
    }

    // ------------------------------------------------------------------ status

    @Override
    public boolean isObjectiveComplete() {
        return cm.progress().isComplete(RELIC) || cm.progress().setSize(RELIC, KEY_BIOMES) >= target();
    }

    @Override
    public void forceComplete() {
        for (String b : requiredList()) cm.progress().addToSet(RELIC, KEY_BIOMES, b);
        cm.onObjectiveComplete(RELIC, null);
    }

    @Override
    public void reset() {
        // Progress is wiped by the manager (progress.reset). Nothing cached here.
    }

    @Override
    public int progressCurrent() {
        return Math.min(cm.progress().setSize(RELIC, KEY_BIOMES), target());
    }

    @Override
    public int progressTarget() {
        return target();
    }

    @Override
    public List<Component> statusLines(boolean reveal) {
        boolean revealNames = reveal || cfgBool("reveal-undiscovered", false);
        List<String> required = requiredList();
        var found = cm.progress().getSet(RELIC, KEY_BIOMES);
        int count = Math.min(found.size(), target());
        int target = target();

        List<Component> out = new ArrayList<>();
        out.add(cm.mm().deserialize("<gray>" + cm.howTo(RELIC)));
        out.add(cm.mm().deserialize("<white>Biomes Discovered: <aqua>" + count + "</aqua> / <aqua>" + target + "</aqua>"));
        out.add(cm.mm().deserialize(bar(count, target, 20)));

        List<String> discovered = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (String b : required) {
            if (found.contains(b)) discovered.add(b);
            else missing.add(b);
        }
        for (String b : discovered) out.add(cm.mm().deserialize("<green>✓ " + pretty(b)));
        int hidden = 0;
        for (String b : missing) {
            if (revealNames) out.add(cm.mm().deserialize("<dark_gray>✗ " + pretty(b)));
            else hidden++;
        }
        if (hidden > 0) out.add(cm.mm().deserialize("<dark_gray>? " + hidden + " biome(s) still hidden — go find them!"));
        return out;
    }

    // ------------------------------------------------------------------ helpers

    private List<String> requiredList() {
        ConfigurationSection c = cm.challengeConfig(RELIC);
        List<String> raw = (c != null && c.isList("biomes")) ? c.getStringList("biomes") : DEFAULT_BIOMES;
        List<String> out = new ArrayList<>(raw.size());
        for (String b : raw) {
            String n = normalize(b);
            if (!n.isEmpty() && !out.contains(n)) out.add(n);
        }
        return out.isEmpty() ? DEFAULT_BIOMES : out;
    }

    private int target() {
        int size = requiredList().size();
        int t = cfgInt("target", size);
        if (t <= 0 || t > size) t = size;
        return t;
    }

    private String biomeIdAt(Location loc) {
        try {
            Biome b = loc.getBlock().getBiome();
            NamespacedKey key = b.getKey();
            return key != null ? key.getKey().toLowerCase(Locale.ROOT) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String normalize(String s) {
        if (s == null) return "";
        String v = s.trim().toLowerCase(Locale.ROOT);
        int colon = v.indexOf(':');
        if (colon >= 0) v = v.substring(colon + 1);
        return v;
    }

    private static String pretty(String biomeId) {
        String[] parts = biomeId.split("_");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return sb.toString();
    }

    private static String bar(int cur, int max, int width) {
        int filled = max <= 0 ? width : (int) Math.round((double) cur / max * width);
        filled = Math.max(0, Math.min(width, filled));
        return "<aqua>" + "█".repeat(filled) + "<dark_gray>" + "░".repeat(width - filled);
    }

    private ConfigurationSection cfgSection() {
        return cm.challengeConfig(RELIC);
    }

    private String cfg(String key, String def) {
        ConfigurationSection c = cfgSection();
        return c == null ? def : c.getString(key, def);
    }

    private int cfgInt(String key, int def) {
        ConfigurationSection c = cfgSection();
        return c == null ? def : c.getInt(key, def);
    }

    private boolean cfgBool(String key, boolean def) {
        ConfigurationSection c = cfgSection();
        return c == null ? def : c.getBoolean(key, def);
    }
}
