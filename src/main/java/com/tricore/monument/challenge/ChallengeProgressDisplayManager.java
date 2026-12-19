package com.tricore.monument.challenge;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Persistent {@link TextDisplay}s that float above each pedestal, naming the relic that goes there and its live
 * progress (e.g. {@code EXPLORATION / 13 / 20}) — the detailed how-to-obtain stays in chat (right-click the
 * pedestal). Each is tagged with TriCore PDC and reconciled on startup exactly like the relic ItemDisplays: one
 * per relic, no duplicates after a restart. <b>On by default</b> for every set-up pedestal; an admin can hide one
 * relic's label with {@code challenges.<relicId>.progress-display.enabled: false}, override its text/position
 * under the same section, or move it in-game with {@code /tricore monument setup <relic> progressdisplay}. A
 * HIDDEN relic never shows a label.
 */
public final class ChallengeProgressDisplayManager {

    private final Plugin plugin;
    private final ChallengeManager cm;
    private final MiniMessage mm = MiniMessage.miniMessage();

    private final NamespacedKey entityKey; // marks our display entities
    private final NamespacedKey relicKey;  // which relic it belongs to

    // When true (after an admin reset) no how-to holograms are shown until a reload/restart restores them.
    private volatile boolean suppressed;

    public ChallengeProgressDisplayManager(Plugin plugin, ChallengeManager cm) {
        this.plugin = plugin;
        this.cm = cm;
        this.entityKey = new NamespacedKey(plugin, "monument_challenge_display");
        this.relicKey = new NamespacedKey(plugin, "monument_challenge_display_relic");
    }

    /** Re-enables how-to holograms after a reset suppressed them (called on reload/restart). */
    public void setSuppressed(boolean value) {
        this.suppressed = value;
    }

    /** Reconciles the progress display for every challenge that has one configured. */
    public void reconcileAll() {
        for (String relicId : cm.relicIds()) reconcile(relicId);
    }

    /**
     * Hard-removes every challenge how-to hologram from the world (used by the admin reset commands). Scans each
     * relic's display chunk as well as every loaded world for any stray tagged {@link TextDisplay}, so orphans are
     * cleared too. If displays are still auto-enabled they will be recreated fresh by the next reconcile.
     */
    public void removeAll() {
        suppressed = true; // stay cleared until a reload/restart restores them
        for (String relicId : cm.relicIds()) {
            Location loc = displayLocation(relicId);
            if (loc != null && loc.getWorld() != null
                    && loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) {
                find(relicId, loc).forEach(Entity::remove);
            }
        }
        // Sweep loaded worlds for any stray/orphaned challenge displays regardless of tracked position.
        for (World w : plugin.getServer().getWorlds()) {
            for (Entity e : w.getEntitiesByClass(TextDisplay.class)) {
                if ("true".equals(e.getPersistentDataContainer().get(entityKey, PersistentDataType.STRING))) e.remove();
            }
        }
    }

    /**
     * Reconciles only the displays whose location falls in the just-loaded chunk. Called from a ChunkLoadEvent
     * so a hologram that was cleared (chunk churn, a third-party entity-clear plugin) reappears the instant a
     * player returns to it, instead of waiting for the slow self-heal pass.
     */
    public void reconcileChunk(World w, int chunkX, int chunkZ) {
        for (String relicId : cm.relicIds()) {
            Location loc = displayLocation(relicId);
            if (loc == null || !w.equals(loc.getWorld())) continue;
            if ((loc.getBlockX() >> 4) == chunkX && (loc.getBlockZ() >> 4) == chunkZ) reconcile(relicId);
        }
    }

    /** Spawns/repositions/updates (or removes) the progress display for one relic. */
    public void reconcile(String relicId) {
        Location loc = displayLocation(relicId);
        boolean wanted = loc != null && displayEnabled(relicId);
        if (loc == null || loc.getWorld() == null) return; // world not loaded yet — try again on next reconcile
        World w = loc.getWorld();
        if (!w.isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) return; // chunk not loaded — skip safely

        List<TextDisplay> existing = find(relicId, loc);
        if (!wanted || suppressed) {
            existing.forEach(Entity::remove);
            return;
        }
        TextDisplay display;
        if (existing.isEmpty()) {
            display = spawn(relicId, loc);
        } else {
            display = existing.get(0);
            for (int i = 1; i < existing.size(); i++) existing.get(i).remove(); // kill duplicates
            display.teleport(loc);
        }
        style(display, relicId);
        display.text(renderText(relicId));
    }

    /** Just refreshes the text of an already-present display (cheap; used on progress changes). */
    public void refreshText(String relicId) {
        Location loc = displayLocation(relicId);
        if (loc == null || loc.getWorld() == null) return;
        if (!loc.getWorld().isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) return;
        List<TextDisplay> existing = find(relicId, loc);
        if (existing.isEmpty()) {
            reconcile(relicId);
            return;
        }
        existing.get(0).text(renderText(relicId));
    }

    // ------------------------------------------------------------------ rendering

    private Component renderText(String relicId) {
        ConfigurationSection s = displaySection(relicId);
        RelicChallenge c = cm.challenge(relicId);
        int current = c != null ? c.progressCurrent() : 0;
        int target = c != null ? Math.max(1, c.progressTarget()) : 1;
        ChallengeStatus status = cm.statusOf(relicId);
        Component title = titleComponent(relicId);      // the relic's own colourful name (gradient from config)
        Component bar = progressBar(current, target, status);

        String fmt;
        if (status == ChallengeStatus.HIDDEN) {
            // A mysterious, undesigned relic (the Final Relic): never reveal its name or how-to.
            fmt = get(s, "text-hidden", "<gradient:#AA00AA:#FFFFFF><b><obf>???</obf></b></gradient>\n<dark_purple>Its time has not yet come...");
        } else if (status == ChallengeStatus.ACTIVATED) {
            fmt = get(s, "text-awakened", "<title>\n<gold><b>✦ AWAKENED ✦</b>");
        } else if (status == ChallengeStatus.COMPLETE) {
            fmt = get(s, "text-complete", "<title>\n<bar>\n<green>COMPLETE — carry the relic here");
        } else if (status == ChallengeStatus.LOCKED) {
            // Label = the relic that goes here + its state. The how-to-unlock lives in chat (right-click).
            fmt = get(s, "text-locked",
                    "<title>\n<red><b>LOCKED</b>\n<dark_gray><i>Right-click for how to unlock</i>");
        } else {
            // Label = the relic name + a live progress bar. The full how-to stays in chat (right-click).
            fmt = get(s, "text-inprogress", "<title>\n<bar>\n<dark_gray><i>Right-click for details</i>");
        }
        return mm.deserialize(fmt,
                Placeholder.component("title", title),
                Placeholder.component("bar", bar),
                Placeholder.unparsed("current", Integer.toString(current)),
                Placeholder.unparsed("target", Integer.toString(target)),
                Placeholder.unparsed("howto", cm.howTo(relicId)));
    }

    /** The pedestal title: an explicit {@code progress-display.title}, else the relic's own coloured name. */
    private Component titleComponent(String relicId) {
        ConfigurationSection s = displaySection(relicId);
        String override = s != null ? s.getString("title") : null;
        if (override != null) return mm.deserialize(override);
        com.tricore.monument.config.RelicDefinition def = cm.config().relic(relicId);
        if (def != null && def.nameMini() != null && !def.nameMini().isBlank()) {
            return mm.deserialize("<b>" + def.nameMini() + "</b>"); // config name already carries a gradient
        }
        RelicChallenge c = cm.challenge(relicId);
        String name = (c != null ? c.displayName() : relicId).toUpperCase(Locale.ROOT);
        return mm.deserialize("<gradient:#55FFFF:#FFFFFF><b>" + name + "</b></gradient>");
    }

    /** A compact 10-cell bar ({@code ▰▰▰▱▱▱▱▱▱▱}) plus the numeric fraction, coloured by status. */
    private Component progressBar(int current, int target, ChallengeStatus status) {
        int cells = 10;
        int filled = target <= 0 ? cells
                : Math.max(0, Math.min(cells, Math.round((float) current / target * cells)));
        String fill = status == ChallengeStatus.COMPLETE ? "#55FF55" : "#55FFFF";
        StringBuilder sb = new StringBuilder("<color:").append(fill).append('>');
        sb.append("▰".repeat(filled)).append("<dark_gray>").append("▰".repeat(cells - filled));
        sb.append(" <white>").append(current).append(" <gray>/ <white>").append(target);
        return mm.deserialize(sb.toString());
    }

    private void style(TextDisplay d, String relicId) {
        ConfigurationSection s = displaySection(relicId);
        d.setBillboard(billboard(s != null ? s.getString("billboard", "center") : "center"));
        d.setSeeThrough(true);
        d.setDefaultBackground(false);
        d.setBackgroundColor(org.bukkit.Color.fromARGB(0, 0, 0, 0));
        d.setAlignment(TextDisplay.TextAlignment.CENTER);
        d.setBrightness(new Display.Brightness(15, 15));
        d.setInvulnerable(true);
        d.setPersistent(true);
        float scale = (float) (s != null ? s.getDouble("scale", 1.0) : 1.0);
        d.setTransformation(new Transformation(
                new Vector3f(), new AxisAngle4f(), new Vector3f(scale, scale, scale), new AxisAngle4f()));
        // Keep it readable from a good distance (default ~2x range) so it doesn't wink out when players step back.
        d.setViewRange((float) (s != null ? s.getDouble("view-range", 2.0) : 2.0));
    }

    private TextDisplay spawn(String relicId, Location loc) {
        World w = loc.getWorld();
        return w.spawn(loc, TextDisplay.class, d -> {
            var pdc = d.getPersistentDataContainer();
            pdc.set(entityKey, PersistentDataType.STRING, "true");
            pdc.set(relicKey, PersistentDataType.STRING, relicId);
        });
    }

    private List<TextDisplay> find(String relicId, Location near) {
        List<TextDisplay> out = new ArrayList<>();
        World w = near.getWorld();
        if (w == null || !w.isChunkLoaded(near.getBlockX() >> 4, near.getBlockZ() >> 4)) return out;
        for (Entity e : w.getChunkAt(near).getEntities()) {
            if (!(e instanceof TextDisplay d)) continue;
            var pdc = d.getPersistentDataContainer();
            if (!"true".equals(pdc.get(entityKey, PersistentDataType.STRING))) continue;
            if (relicId.equals(pdc.get(relicKey, PersistentDataType.STRING))) out.add(d);
        }
        return out;
    }

    // ------------------------------------------------------------------ config helpers

    private ConfigurationSection displaySection(String relicId) {
        ConfigurationSection c = cm.challengeConfig(relicId);
        return c == null ? null : c.getConfigurationSection("progress-display");
    }

    private boolean displayEnabled(String relicId) {
        // On by default: every set-up pedestal floats a compact label naming the relic that goes there plus its
        // live progress. The detailed how-to-obtain stays in chat (right-click the pedestal). An admin can still
        // hide one relic's label with challenges.<relic>.progress-display.enabled: false. The undesigned Final
        // Relic DOES show a label too — a mysterious "???" rendered via the text-hidden format (see renderText).
        ConfigurationSection s = displaySection(relicId);
        return s == null || s.getBoolean("enabled", true);
    }

    private Location displayLocation(String relicId) {
        // An explicit progress-display.location (set via /tricore monument setup <relic> progressdisplay) wins.
        ConfigurationSection s = displaySection(relicId);
        if (s != null) {
            ConfigurationSection l = s.getConfigurationSection("location");
            if (l != null) {
                String world = l.getString("world");
                if (world != null) {
                    World w = plugin.getServer().getWorld(world);
                    if (w != null) return new Location(w, l.getDouble("x"), l.getDouble("y"), l.getDouble("z"));
                }
                return null; // configured but its world isn't loaded yet — don't fall back and spawn elsewhere
            }
        }
        // Otherwise float the label above the pedestal's relic-display spot automatically.
        Location base = pedestalDisplayLocation(relicId);
        if (base == null) return null;
        double yOffset = s != null ? s.getDouble("y-offset", 0.9) : 0.9;
        return base.clone().add(0, yOffset, 0);
    }

    /** The pedestal's floating-relic spot for {@code relicId}, or null if the relic has no set-up pedestal. */
    private Location pedestalDisplayLocation(String relicId) {
        var pedestal = cm.config().pedestal(relicId);
        if (pedestal == null) return null;
        Location loc = pedestal.displayLocation();
        return (loc != null && loc.getWorld() != null) ? loc : null;
    }

    private static Display.Billboard billboard(String s) {
        if (s == null) return Display.Billboard.CENTER;
        try {
            return Display.Billboard.valueOf(s.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return Display.Billboard.CENTER;
        }
    }

    private static String get(ConfigurationSection s, String key, String def) {
        return s != null ? s.getString(key, def) : def;
    }
}
