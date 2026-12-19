package com.tricore.grave;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.TreeMap;

/**
 * Persists all graves to {@code plugins/TriCore/data/graves.yml} (TriCore's data-file pattern — see
 * {@code MonumentDataStore}). Items are stored as Base64 of Paper's {@link ItemStack#serializeAsBytes()} so full
 * item fidelity (components/NBT) survives a restart. Held in memory as a map keyed by grave id; saved after every
 * mutation (the file is small — one entry per active grave).
 */
public final class GraveStore {

    private final Plugin plugin;
    private final File file;
    private final Map<UUID, Grave> graves = new LinkedHashMap<>();

    public GraveStore(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(new File(plugin.getDataFolder(), "data"), "graves.yml");
        load();
    }

    public Map<UUID, Grave> all() {
        return graves;
    }

    public Grave get(UUID id) {
        return graves.get(id);
    }

    public void put(Grave g) {
        graves.put(g.id(), g);
        save();
    }

    public void remove(UUID id) {
        if (graves.remove(id) != null) save();
    }

    /**
     * Reassign every grave <b>owned</b> or <b>dealt</b> (as killer) by {@code from} to {@code to}, stamping
     * {@code toName} as the new owner/killer display name. Graves are id-keyed, so there are no merge collisions
     * (source-wins is inherent). Owner/killer are final, so each affected grave is rebuilt in place. Saves once.
     *
     * @return the number of graves changed
     */
    public synchronized int reassignPlayer(UUID from, UUID to, String toName) {
        int changed = 0;
        for (Grave g : new ArrayList<>(graves.values())) {
            boolean ownerHit = g.owner().equals(from);
            boolean killerHit = from.equals(g.killer());
            if (!ownerHit && !killerHit) continue;
            Grave repl = new Grave(g.id(),
                    ownerHit ? to : g.owner(), ownerHit ? toName : g.ownerName(),
                    g.world(), g.x(), g.y(), g.z(), g.items(), g.xp(), g.createdAt(), g.expiresAt(),
                    killerHit ? to : g.killer(), killerHit ? toName : g.killerName(), g.cause());
            graves.put(g.id(), repl);
            changed++;
        }
        if (changed > 0) save();
        return changed;
    }

    // ------------------------------------------------------------------ persistence

    private void load() {
        graves.clear();
        if (!file.exists()) return;
        FileConfiguration data = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection root = data.getConfigurationSection("graves");
        if (root == null) return;
        for (String key : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(key);
            if (s == null) continue;
            try {
                Grave g = read(key, s);
                if (g != null) graves.put(g.id(), g);
            } catch (Exception e) {
                plugin.getLogger().warning("Skipping unreadable grave '" + key + "': " + e.getMessage());
            }
        }
    }

    public synchronized void save() {
        YamlConfiguration data = new YamlConfiguration();
        for (Grave g : graves.values()) {
            String base = "graves." + g.id();
            data.set(base + ".owner", g.owner().toString());
            data.set(base + ".ownerName", g.ownerName());
            data.set(base + ".world", g.world());
            data.set(base + ".x", g.x());
            data.set(base + ".y", g.y());
            data.set(base + ".z", g.z());
            data.set(base + ".xp", g.xp());
            data.set(base + ".createdAt", g.createdAt());
            data.set(base + ".expiresAt", g.expiresAt());
            data.set(base + ".killer", g.killer() == null ? null : g.killer().toString());
            data.set(base + ".killerName", g.killerName());
            data.set(base + ".cause", g.cause());
            data.set(base + ".items", encodeItems(g.items()));
        }
        try {
            File parent = file.getParentFile();
            if (parent != null) parent.mkdirs();
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save graves: " + e.getMessage());
        }
    }

    private Grave read(String key, ConfigurationSection s) {
        UUID id;
        try {
            id = UUID.fromString(key);
        } catch (IllegalArgumentException e) {
            return null;
        }
        UUID owner = parseUuid(s.getString("owner"));
        if (owner == null) return null;
        String world = s.getString("world");
        if (world == null) return null;
        Map<Integer, ItemStack> items = decodeItems(s.getStringList("items"));
        long expiresAt = s.getLong("expiresAt", Long.MAX_VALUE);
        return new Grave(id, owner, s.getString("ownerName", "?"), world,
                s.getInt("x"), s.getInt("y"), s.getInt("z"),
                items, s.getInt("xp", 0), s.getLong("createdAt", System.currentTimeMillis()),
                expiresAt, parseUuid(s.getString("killer")), s.getString("killerName"),
                s.getString("cause", "death"));
    }

    private static UUID parseUuid(String raw) {
        if (raw == null) return null;
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Serializes each item as {@code slot:base64} so its original inventory slot survives a restart. */
    private static List<String> encodeItems(Map<Integer, ItemStack> items) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<Integer, ItemStack> e : items.entrySet()) {
            ItemStack it = e.getValue();
            if (it == null || it.getType().isAir()) continue;
            out.add(e.getKey() + ":" + Base64.getEncoder().encodeToString(it.serializeAsBytes()));
        }
        return out;
    }

    private Map<Integer, ItemStack> decodeItems(List<String> raw) {
        Map<Integer, ItemStack> out = new TreeMap<>(); // ordered by slot
        for (String s : raw) {
            if (s == null || s.isBlank()) continue;
            int colon = s.indexOf(':');
            if (colon <= 0) continue;
            try {
                int slot = Integer.parseInt(s.substring(0, colon));
                ItemStack it = ItemStack.deserializeBytes(Base64.getDecoder().decode(s.substring(colon + 1)));
                if (it != null && !it.getType().isAir()) out.put(slot, it);
            } catch (Exception e) {
                plugin.getLogger().warning("Dropping unreadable grave item: " + e.getMessage());
            }
        }
        return out;
    }
}
