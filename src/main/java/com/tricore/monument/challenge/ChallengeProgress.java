package com.tricore.monument.challenge;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Persistent, <b>server-wide</b> challenge progress, stored in
 * {@code plugins/TriCore/data/monument-challenges.yml} — kept separate from relic-activation state
 * ({@code data/monument.yml}) and from the editable config ({@code monument.yml}). Everything is namespaced
 * under {@code challenges.<relicId>.*} so each {@link RelicChallenge} owns its own subtree and can store
 * whatever shape of progress it needs (discovered biome sets, kill counters, offering totals, unique-player
 * UUIDs, artifact flags…).
 *
 * <p>Writes flush immediately: losing "the server discovered a biome / finished the offering" to a crash would
 * be a serious regression, and the file is tiny. All access is main-thread (challenges run on the main thread).
 */
public final class ChallengeProgress {

    private final Plugin plugin;
    private final File file;
    private FileConfiguration data;

    public ChallengeProgress(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(new File(plugin.getDataFolder(), "data"), "monument-challenges.yml");
        load();
    }

    public void load() {
        data = file.exists() ? YamlConfiguration.loadConfiguration(file) : new YamlConfiguration();
    }

    public synchronized void save() {
        try {
            File parent = file.getParentFile();
            if (parent != null) parent.mkdirs();
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save monument challenge data: " + e.getMessage());
        }
    }

    private static String base(String relicId) {
        return "challenges." + relicId + ".";
    }

    // ------------------------------------------------------------------ completion / award bookkeeping

    /** True once the server has met this challenge's objective (independent of whether the relic was inserted). */
    public boolean isComplete(String relicId) {
        return data.getBoolean(base(relicId) + "complete", false);
    }

    public void setComplete(String relicId, UUID by, long atEpochMillis) {
        data.set(base(relicId) + "complete", true);
        if (by != null) data.set(base(relicId) + "completedBy", by.toString());
        data.set(base(relicId) + "completedAt", atEpochMillis);
        save();
    }

    /** True once the physical relic has been generated for this challenge (dup-award guard). */
    public boolean isAwarded(String relicId) {
        return data.getBoolean(base(relicId) + "awarded", false);
    }

    public void setAwarded(String relicId, boolean v) {
        data.set(base(relicId) + "awarded", v);
        save();
    }

    // ------------------------------------------------------------------ generic typed accessors (per relic)

    public int getInt(String relicId, String key, int def) {
        return data.getInt(base(relicId) + key, def);
    }

    public void setInt(String relicId, String key, int v) {
        data.set(base(relicId) + key, v);
        save();
    }

    public int addInt(String relicId, String key, int delta) {
        int v = getInt(relicId, key, 0) + delta;
        setInt(relicId, key, v);
        return v;
    }

    public boolean getBoolean(String relicId, String key, boolean def) {
        return data.getBoolean(base(relicId) + key, def);
    }

    public void setBoolean(String relicId, String key, boolean v) {
        data.set(base(relicId) + key, v);
        save();
    }

    public String getString(String relicId, String key, String def) {
        return data.getString(base(relicId) + key, def);
    }

    public void setString(String relicId, String key, String v) {
        data.set(base(relicId) + key, v);
        save();
    }

    // ------------------------------------------------------------------ persisted lists / sets

    public List<String> getList(String relicId, String key) {
        return new ArrayList<>(data.getStringList(base(relicId) + key));
    }

    public void setList(String relicId, String key, List<String> values) {
        data.set(base(relicId) + key, values == null ? null : new ArrayList<>(values));
        save();
    }

    public Set<String> getSet(String relicId, String key) {
        return new LinkedHashSet<>(data.getStringList(base(relicId) + key));
    }

    public boolean setContains(String relicId, String key, String value) {
        return data.getStringList(base(relicId) + key).contains(value);
    }

    public int setSize(String relicId, String key) {
        return data.getStringList(base(relicId) + key).size();
    }

    /** Adds {@code value} to a persisted set; returns true only if it was newly added (i.e. a real discovery). */
    public boolean addToSet(String relicId, String key, String value) {
        List<String> list = data.getStringList(base(relicId) + key);
        if (list.contains(value)) return false;
        list = new ArrayList<>(list);
        list.add(value);
        data.set(base(relicId) + key, list);
        save();
        return true;
    }

    public boolean removeFromSet(String relicId, String key, String value) {
        List<String> list = new ArrayList<>(data.getStringList(base(relicId) + key));
        if (!list.remove(value)) return false;
        data.set(base(relicId) + key, list);
        save();
        return true;
    }

    // ------------------------------------------------------------------ player transfer

    /**
     * Reassign persisted player-UUID references from {@code from} to {@code to} across every challenge subtree:
     * the single {@code completedBy} owner, and the {@code participants} UUID list (source-wins: {@code from} is
     * replaced by {@code to} and the list is de-duplicated). Saves once.
     *
     * @return the number of challenge subtrees changed
     */
    public synchronized int reassign(UUID from, UUID to) {
        if (data.getConfigurationSection("challenges") == null) return 0;
        String f = from.toString(), t = to.toString();
        int changed = 0;
        for (String relicId : data.getConfigurationSection("challenges").getKeys(false)) {
            boolean hit = false;
            if (f.equals(data.getString(base(relicId) + "completedBy"))) {
                data.set(base(relicId) + "completedBy", t);
                hit = true;
            }
            List<String> participants = data.getStringList(base(relicId) + "participants");
            if (participants.contains(f)) {
                List<String> out = new ArrayList<>();
                for (String p : participants) {
                    String v = f.equals(p) ? t : p;
                    if (!out.contains(v)) out.add(v); // de-dup: source-wins merge
                }
                data.set(base(relicId) + "participants", out);
                hit = true;
            }
            if (hit) changed++;
        }
        if (changed > 0) save();
        return changed;
    }

    // ------------------------------------------------------------------ reset

    /** Wipes all progress for one challenge (admin reset). */
    public void reset(String relicId) {
        data.set("challenges." + relicId, null);
        save();
    }

    public void resetAll() {
        data.set("challenges", null);
        save();
    }
}
