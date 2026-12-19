package com.tricore.monument.command;

import com.tricore.config.Messages;
import com.tricore.monument.MonumentModule;
import com.tricore.monument.MonumentManager;
import com.tricore.monument.blessing.Blessing;
import com.tricore.monument.blessing.BlessingManager;
import com.tricore.monument.challenge.ChallengeManager;
import com.tricore.monument.challenge.ChallengeStatus;
import com.tricore.monument.challenge.RelicChallenge;
import com.tricore.monument.challenge.types.AncientChallenge;
import com.tricore.monument.challenge.types.NetherChallenge;
import com.tricore.monument.challenge.types.TrialChallenge;
import org.bukkit.inventory.ItemStack;
import com.tricore.monument.config.MonumentConfig;
import com.tricore.monument.config.Pedestal;
import com.tricore.monument.config.RelicDefinition;
import com.tricore.monument.setup.MonumentWand;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Handles {@code /tricore monument <...>} — status, reload/save, the coordinate-free setup tools
 * (setup/path/lights), admin activation, and debug. Requires {@code tricore.monument.admin}. The setup
 * commands write straight into {@code monument.yml} and reload the module, so no manual coordinate entry is
 * needed. (Programmatic YAML saves strip comments — the bundled defaults document every key.)
 */
public final class MonumentCommand {

    public static final String PERMISSION = "tricore.monument.admin";

    private final MonumentModule module;
    private final MonumentManager manager;
    private final Messages messages;
    private final MonumentWand wand;
    private final MiniMessage mm = MiniMessage.miniMessage();

    public MonumentCommand(MonumentModule module, MonumentManager manager, Messages messages, MonumentWand wand) {
        this.module = module;
        this.manager = manager;
        this.messages = messages;
        this.wand = wand;
    }

    /** @param a the arguments after {@code monument} (a[0] is the monument subcommand). */
    public void handle(CommandSender sender, String[] a) {
        // Player-facing, informational, no permission required: show the active Monument Blessings.
        if (a.length > 0 && a[0].equalsIgnoreCase("blessings")) {
            showBlessings(sender);
            return;
        }
        if (!sender.hasPermission(PERMISSION)) {
            messages.send(sender, "general.no-permission");
            return;
        }
        String sub = a.length > 0 ? a[0].toLowerCase(Locale.ROOT) : "status";
        switch (sub) {
            case "status", "info" -> status(sender);
            case "reload" -> {
                module.reload();
                ok(sender, "Monument reloaded.");
            }
            case "save" -> {
                module.saveData();
                ok(sender, "Monument state saved.");
            }
            case "debug" -> debug(sender, a);
            case "wand" -> giveWand(sender, a);
            case "setbeacon" -> setBeacon(sender, a);
            case "unlight" -> unlight(sender);
            case "testfinale" -> {
                java.util.Set<String> set = manager.getActivatedRelics();
                if (set.isEmpty()) {
                    set = new java.util.LinkedHashSet<>();
                    for (String id : manager.getRelicIds()) {
                        Pedestal p = manager.config().pedestal(id);
                        if (p != null && p.isSetUp()) set.add(id);
                    }
                }
                module.animation().playCompletion(set);
                ok(sender, "Replaying the completion cinematic (visual only — progression unchanged).");
            }
            case "clearpreviews" -> {
                manager.clearPreviews();
                ok(sender, "Cleared all setup preview displays.");
            }
            case "setup" -> setup(sender, a);
            case "path" -> path(sender, a);
            case "lights" -> lights(sender, a);
            case "activate" -> activate(sender, a);
            case "deactivate" -> deactivate(sender, a);
            case "reset" -> reset(sender, a);
            case "resetall" -> resetAll(sender);
            case "resetpodiums" -> resetPodiums(sender);
            case "resetchallenges" -> resetChallenges(sender);
            case "resetbosses" -> resetBosses(sender, true);
            case "resetunity" -> resetUnity(sender);
            case "stage" -> stage(sender, a);
            case "challenge" -> challenge(sender, a);
            case "blessing" -> blessingCmd(sender, a);
            case "boss" -> boss(sender, a);
            case "unity" -> unity(sender, a);
            case "fortune" -> fortune(sender, a);
            case "nature" -> natureCmd(sender, a);
            case "trial" -> trialTotem(sender, a);
            case "fragment" -> fragment(sender, a);
            case "artifact" -> artifact(sender, a);
            case "freesummon" -> freeSummon(sender, a);
            default -> err(sender, "Unknown: /tricore monument <status|reload|save|debug|wand|clearpreviews|setup|"
                    + "path|lights|activate|deactivate|reset|resetall|resetpodiums|resetchallenges|resetbosses|"
                    + "resetunity|stage|challenge|blessing|blessings|boss|unity|fortune|nature|trial|fragment|artifact|freesummon>");
        }
    }

    // ------------------------------------------------------------------ player-facing blessings info

    /** {@code /tricore monument blessings} — an informational list of every Monument Blessing + live status. */
    private void showBlessings(CommandSender sender) {
        BlessingManager bm = module.blessingManager();
        sender.sendMessage(mm.deserialize("<dark_gray><strikethrough>                                "));
        sender.sendMessage(mm.deserialize("<gradient:#FFD700:#FFFFFF><b>MONUMENT BLESSINGS</b></gradient>"));
        sender.sendMessage(mm.deserialize("<dark_gray><i>Permanent survival buffs — active while the relic is placed.</i>"));
        sender.sendMessage(Component.empty());
        for (RelicDefinition def : manager.config().relics().values()) {
            Blessing b = Blessing.forRelic(def.id());
            if (b == null) continue; // e.g. the Final relic grants no blessing yet
            boolean active = bm.isActive(def.id());
            sender.sendMessage(mm.deserialize((active ? "<green>✓ <white><b>" : "<dark_gray>✗ <gray><b>")
                    + b.displayName() + "</b>" + (active ? "" : " <dark_gray>(relic not yet placed)")));
            for (String line : bm.describe(def.id())) {
                sender.sendMessage(mm.deserialize((active ? "<gray>" : "<dark_gray>") + "    " + line));
            }
        }
        sender.sendMessage(mm.deserialize("<dark_gray><strikethrough>                                "));
    }

    // ------------------------------------------------------------------ trial totem

    /** {@code /tricore monument trial [totem] [player]} — gives a Trial Totem (begins The Final Trial anywhere). */
    private void trialTotem(CommandSender sender, String[] a) {
        String targetName = null;
        if (a.length >= 3) targetName = a[2];
        else if (a.length == 2 && !a[1].equalsIgnoreCase("totem")) targetName = a[1];
        Player target;
        if (targetName != null) {
            target = Bukkit.getPlayerExact(targetName);
            if (target == null) {
                err(sender, "Player not found: " + targetName);
                return;
            }
        } else if (sender instanceof Player p) {
            target = p;
        } else {
            err(sender, "Usage: /tricore monument trial totem <player>");
            return;
        }
        RelicChallenge rc = module.challengeManager().challenge("trial");
        if (!(rc instanceof TrialChallenge tc)) {
            err(sender, "The Trial challenge is unavailable.");
            return;
        }
        target.getInventory().addItem(tc.createTotem()).values()
                .forEach(rest -> target.getWorld().dropItemNaturally(target.getLocation(), rest));
        ok(sender, "Gave a Trial Totem to " + target.getName() + " (use it anywhere to begin The Final Trial).");
    }

    /** {@code /tricore monument fragment <fortress|bastion> [player]} — gives an Infernal Gauntlet fragment. */
    private void fragment(CommandSender sender, String[] a) {
        if (a.length < 2 || !(a[1].equalsIgnoreCase("fortress") || a[1].equalsIgnoreCase("bastion"))) {
            err(sender, "Usage: /tricore monument fragment <fortress|bastion> [player]");
            return;
        }
        String id = a[1].toLowerCase(Locale.ROOT);
        Player target;
        if (a.length >= 3) {
            target = Bukkit.getPlayerExact(a[2]);
            if (target == null) {
                err(sender, "Player not found: " + a[2]);
                return;
            }
        } else if (sender instanceof Player p) {
            target = p;
        } else {
            err(sender, "Usage: /tricore monument fragment <fortress|bastion> <player>");
            return;
        }
        RelicChallenge rc = module.challengeManager().challenge("nether");
        if (!(rc instanceof NetherChallenge nc)) {
            err(sender, "The Nether challenge is unavailable.");
            return;
        }
        ItemStack frag = nc.createFragmentItem(id);
        if (frag == null) {
            err(sender, "Unknown fragment: " + id);
            return;
        }
        target.getInventory().addItem(frag).values()
                .forEach(rest -> target.getWorld().dropItemNaturally(target.getLocation(), rest));
        ok(sender, "Gave a " + (id.equals("fortress") ? "Fortress" : "Bastion") + " Fragment to " + target.getName()
                + " (hold BOTH fragments in the Nether and right-click to summon THE INFERNAL).");
    }

    /** {@code /tricore monument artifact <id|all> [player]} — gives Ancient artifact(s) (Relic of the Artifacts). */
    private void artifact(CommandSender sender, String[] a) {
        RelicChallenge rc = module.challengeManager().challenge("ancient");
        if (!(rc instanceof AncientChallenge ac)) {
            err(sender, "The Ancient challenge is unavailable.");
            return;
        }
        Map<String, String> names = ac.artifactNames();
        if (a.length < 2) {
            err(sender, "Usage: /tricore monument artifact <" + String.join("|", names.keySet()) + "|all> [player]");
            return;
        }
        String id = a[1].toLowerCase(Locale.ROOT);
        Player target;
        if (a.length >= 3) {
            target = Bukkit.getPlayerExact(a[2]);
            if (target == null) {
                err(sender, "Player not found: " + a[2]);
                return;
            }
        } else if (sender instanceof Player p) {
            target = p;
        } else {
            err(sender, "Usage: /tricore monument artifact <id|all> <player>");
            return;
        }
        if (id.equals("all")) {
            int n = 0;
            for (String aid : names.keySet()) {
                ItemStack it = ac.createArtifactItem(aid);
                if (it == null) continue;
                target.getInventory().addItem(it).values()
                        .forEach(rest -> target.getWorld().dropItemNaturally(target.getLocation(), rest));
                n++;
            }
            ok(sender, "Gave all " + n + " Ancient artifacts to " + target.getName()
                    + " (deposit each at the Ancient pedestal).");
            return;
        }
        ItemStack art = ac.createArtifactItem(id);
        if (art == null) {
            err(sender, "Unknown artifact: " + id + " (valid: " + String.join(", ", names.keySet()) + ", all)");
            return;
        }
        target.getInventory().addItem(art).values()
                .forEach(rest -> target.getWorld().dropItemNaturally(target.getLocation(), rest));
        ok(sender, "Gave " + names.get(id) + " to " + target.getName() + " (deposit it at the Ancient pedestal).");
    }

    // ------------------------------------------------------------------ wand

    private void giveWand(CommandSender sender, String[] a) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "general.player-only");
            return;
        }
        // Unity has its own dedicated setup wand (separate wand per system).
        if (a.length >= 2 && a[1].equalsIgnoreCase("unity")) {
            player.getInventory().addItem(module.unityWand().create());
            ok(sender, "Gave you the Unity Setup Wand. Right-click to add a Unity spot; shift+right-click to add a Bond Point.");
            return;
        }
        // The Nature Sanctuary has its own marker wand (the region itself is the WorldGuard region 'sanctuary').
        if (a.length >= 2 && a[1].equalsIgnoreCase("sanctuary")) {
            player.getInventory().addItem(module.sanctuaryWand().create());
            ok(sender, "Gave you the Sanctuary Marker Wand. Right-click a block to place the Sanctuary hologram (Nature relic).");
            return;
        }
        // The Fortune Great Offering has its own wand: left-click a block to set the Vault (e.g. the plaza centre).
        if (a.length >= 2 && (a[1].equalsIgnoreCase("vault") || a[1].equalsIgnoreCase("offering"))) {
            player.getInventory().addItem(module.offeringWand().create());
            ok(sender, "Gave you the Great Offering Wand. Left-click a block to set the Vault (Fortune relic).");
            return;
        }
        String relic;
        if (a.length >= 2) {
            relic = a[1].equalsIgnoreCase("core") ? MonumentWand.CORE : a[1].toLowerCase(Locale.ROOT);
            if (!relic.equals(MonumentWand.CORE) && !knownRelic(relic)) {
                err(sender, "Unknown relic: " + a[1]);
                return;
            }
        } else {
            var it = manager.getRelicIds().iterator();
            relic = it.hasNext() ? it.next() : MonumentWand.CORE;
        }
        player.getInventory().addItem(wand.create(relic));
        ok(sender, "Gave you the Monument Setup Wand (bound to "
                + (relic.equals(MonumentWand.CORE) ? "the Core" : relic)
                + "). Right-click a block to set it; right-click air to cycle.");
    }

    /**
     * Removes any configured Monument light (relic or Core) at the block you're looking at, and restores that
     * block to its dormant material — the recovery for "the plugin turned my block into a sea lantern".
     */
    private void unlight(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "general.player-only");
            return;
        }
        Block target = player.getTargetBlockExact(6);
        if (target == null) {
            err(sender, "Look at the block you want to clear of a Monument light.");
            return;
        }
        var raw = module.raw();
        List<String> keys = new ArrayList<>();
        for (String id : manager.getRelicIds()) keys.add("relics." + id + ".lights");
        for (int i = 1; i <= 4; i++) keys.add("core.stage-" + i + ".lights");

        int removed = 0;
        String dormant = null;
        for (String key : keys) {
            List<Map<?, ?>> list = new ArrayList<>(raw.getMapList(key));
            boolean changed = false;
            for (var it = list.iterator(); it.hasNext(); ) {
                Map<?, ?> m = it.next();
                if (!(m.get("location") instanceof Map<?, ?> lm)) continue;
                if (matchesBlock(lm, target)) {
                    Object d = m.get("dormant");
                    if (d != null) dormant = String.valueOf(d);
                    it.remove();
                    removed++;
                    changed = true;
                }
            }
            if (changed) raw.set(key, list);
        }
        if (removed == 0) {
            err(sender, "No configured Monument light at that block.");
            return;
        }
        module.saveConfigChanges();
        // The block is currently in its "active" state — put it back.
        if (dormant != null) {
            try {
                target.setType(Material.valueOf(dormant.toUpperCase(Locale.ROOT)), false);
            } catch (IllegalArgumentException ignored) {
            }
        } else if (target.getType() == Material.LIGHT) {
            target.setType(Material.AIR, false);
        }
        ok(sender, "Removed " + removed + " Monument light(s) here"
                + (dormant != null ? " and restored the block to " + dormant : "") + ".");
    }

    private static boolean matchesBlock(Map<?, ?> loc, Block b) {
        Object w = loc.get("world");
        return w != null && String.valueOf(w).equals(b.getWorld().getName())
                && intOf(loc.get("x")) == b.getX()
                && intOf(loc.get("y")) == b.getY()
                && intOf(loc.get("z")) == b.getZ();
    }

    private static int intOf(Object o) {
        return o instanceof Number n ? n.intValue() : Integer.MIN_VALUE;
    }

    /** Points a REAL vanilla beacon's stained-glass block at the block you're looking at (for a tinted beam). */
    private void setBeacon(CommandSender sender, String[] a) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "general.player-only");
            return;
        }
        if (a.length >= 2 && a[1].equalsIgnoreCase("none")) {
            module.raw().set("core.beam.glass-block", null);
            module.saveConfigChanges();
            ok(sender, "Cleared the real-beacon glass block (the particle beam still works).");
            return;
        }
        Block target = player.getTargetBlockExact(6);
        if (target == null) {
            err(sender, "Look at the stained-glass block above your beacon, then run this.");
            return;
        }
        var raw = module.raw();
        raw.set("core.beam.enabled", true);
        raw.set("core.beam.glass-block.world", target.getWorld().getName());
        raw.set("core.beam.glass-block.x", target.getX());
        raw.set("core.beam.glass-block.y", target.getY());
        raw.set("core.beam.glass-block.z", target.getZ());
        module.saveConfigChanges();
        ok(sender, "Set the beacon glass at " + target.getX() + "," + target.getY() + "," + target.getZ()
                + " — its colour cycles to tint a real beacon beam once the Core is at its beam stage.");
    }

    // ------------------------------------------------------------------ status

    private void status(CommandSender sender) {
        MonumentConfig cfg = manager.config();
        int count = manager.getActivatedRelicCount();
        int total = cfg.relicCount();
        sender.sendMessage(messages.prefix().append(Component.text("Monument — " + count + "/" + total
                + " relics, stage " + manager.getCurrentStage() + (manager.isCompleted() ? " (COMPLETE)" : ""),
                NamedTextColor.AQUA)));
        for (RelicDefinition def : cfg.relics().values()) {
            Pedestal p = cfg.pedestal(def.id());
            boolean on = manager.isRelicActivated(def.id());
            boolean setUp = p != null && p.isSetUp();
            NamedTextColor c = on ? NamedTextColor.GREEN : (setUp ? NamedTextColor.GRAY : NamedTextColor.RED);
            String state = on ? "placed" : (setUp ? "empty" : "NOT SET UP");
            sender.sendMessage(Component.text("  #" + def.slot() + " " + def.id() + " — " + state, c));
        }
    }

    // ------------------------------------------------------------------ debug

    private void debug(CommandSender sender, String[] a) {
        boolean on = a.length >= 2 && (a[1].equalsIgnoreCase("on") || a[1].equalsIgnoreCase("true"));
        boolean off = a.length >= 2 && (a[1].equalsIgnoreCase("off") || a[1].equalsIgnoreCase("false"));
        if (!on && !off) {
            err(sender, "Usage: /tricore monument debug <on|off>");
            return;
        }
        module.setDebug(on);
        ok(sender, "Monument debug " + (on ? "enabled — component outlines are now visible." : "disabled."));
    }

    // ------------------------------------------------------------------ setup <relic> <display|particle|regionpos1|regionpos2>

    private void setup(CommandSender sender, String[] a) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "general.player-only");
            return;
        }
        if (a.length < 3) {
            err(sender, "Usage: /tricore monument setup <relic> <display|particle|regionpos1|regionpos2|progressdisplay>");
            return;
        }
        String relic = a[1].toLowerCase(Locale.ROOT);
        if (!knownRelic(relic)) {
            err(sender, "Unknown relic: " + relic);
            return;
        }
        String what = a[2].toLowerCase(Locale.ROOT);
        YamlConfiguration raw = module.raw();
        String base = "relics." + relic + ".";
        switch (what) {
            case "progressdisplay" -> {
                var loc = player.getLocation();
                String key = "challenges." + relic + ".progress-display.";
                raw.set(key + "enabled", true);
                raw.set(key + "location.world", loc.getWorld().getName());
                raw.set(key + "location.x", round(loc.getX()));
                raw.set(key + "location.y", round(loc.getY()));
                raw.set(key + "location.z", round(loc.getZ()));
                module.saveConfigChanges();
                ok(sender, "Set " + relic + " progress display to your position (a floating progress hologram).");
            }
            case "display", "particle" -> {
                var loc = player.getLocation();
                String key = what.equals("display") ? "display-location" : "particle-location";
                raw.set(base + key + ".world", loc.getWorld().getName());
                raw.set(base + key + ".x", round(loc.getX()));
                raw.set(base + key + ".y", round(loc.getY()));
                raw.set(base + key + ".z", round(loc.getZ()));
                module.saveConfigChanges();
                ok(sender, "Set " + relic + " " + key + " to your position.");
            }
            case "regionpos1", "regionpos2" -> {
                Block target = player.getTargetBlockExact(6);
                var b = target != null ? target : player.getLocation().getBlock();
                String corner = what.equals("regionpos1") ? "min" : "max";
                raw.set(base + "interaction-region.world", b.getWorld().getName());
                raw.set(base + "interaction-region." + corner + ".x", b.getX());
                raw.set(base + "interaction-region." + corner + ".y", b.getY());
                raw.set(base + "interaction-region." + corner + ".z", b.getZ());
                module.saveConfigChanges();
                ok(sender, "Set " + relic + " region " + corner + " corner to "
                        + b.getX() + "," + b.getY() + "," + b.getZ() + ".");
            }
            default -> err(sender, "Unknown target: " + what);
        }
    }

    // ------------------------------------------------------------------ path <relic> <add|clear|preview>

    private void path(CommandSender sender, String[] a) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "general.player-only");
            return;
        }
        if (a.length < 3) {
            err(sender, "Usage: /tricore monument path <relic> <add|clear|preview>");
            return;
        }
        String relic = a[1].toLowerCase(Locale.ROOT);
        if (!knownRelic(relic)) {
            err(sender, "Unknown relic: " + relic);
            return;
        }
        String op = a[2].toLowerCase(Locale.ROOT);
        String key = "relics." + relic + ".energy-path";
        YamlConfiguration raw = module.raw();
        switch (op) {
            case "add" -> {
                List<Map<?, ?>> list = new ArrayList<>(raw.getMapList(key));
                var loc = player.getLocation();
                Map<String, Object> point = new LinkedHashMap<>();
                point.put("world", loc.getWorld().getName());
                point.put("x", round(loc.getX()));
                point.put("y", round(loc.getY()));
                point.put("z", round(loc.getZ()));
                list.add(point);
                raw.set(key, list);
                module.saveConfigChanges();
                ok(sender, "Added waypoint #" + list.size() + " for " + relic + ".");
            }
            case "clear" -> {
                raw.set(key, new ArrayList<>());
                module.saveConfigChanges();
                ok(sender, "Cleared the energy path for " + relic + ".");
            }
            case "preview" -> {
                Pedestal p = manager.config().pedestal(relic);
                RelicDefinition def = manager.config().relic(relic);
                if (p == null) {
                    err(sender, "No pedestal for " + relic + ".");
                    return;
                }
                module.animation().playEnergyPath(p, def != null ? def.primary() : null);
                ok(sender, "Previewing the energy path for " + relic + ".");
            }
            default -> err(sender, "Unknown: /tricore monument path <relic> <add|clear|preview>");
        }
    }

    // ------------------------------------------------------------------ lights <relic> <add|remove>

    private void lights(CommandSender sender, String[] a) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "general.player-only");
            return;
        }
        if (a.length < 3) {
            err(sender, "Usage: /tricore monument lights <relic> <add|remove>  (look at the block)");
            return;
        }
        String relic = a[1].toLowerCase(Locale.ROOT);
        if (!knownRelic(relic)) {
            err(sender, "Unknown relic: " + relic);
            return;
        }
        Block target = player.getTargetBlockExact(6);
        if (target == null) {
            err(sender, "Look at the block you want to add/remove as a light.");
            return;
        }
        String op = a[2].toLowerCase(Locale.ROOT);
        String key = "relics." + relic + ".lights";
        YamlConfiguration raw = module.raw();
        List<Map<?, ?>> list = new ArrayList<>(raw.getMapList(key));
        boolean same;
        switch (op) {
            case "add" -> {
                Map<String, Object> loc = new LinkedHashMap<>();
                loc.put("world", target.getWorld().getName());
                loc.put("x", target.getX());
                loc.put("y", target.getY());
                loc.put("z", target.getZ());
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("location", loc);
                entry.put("dormant", target.getType().name());
                entry.put("active", "SEA_LANTERN");
                entry.put("light-level", 0);
                list.add(entry);
                raw.set(key, list);
                module.saveConfigChanges();
                ok(sender, "Added light block at " + target.getX() + "," + target.getY() + "," + target.getZ()
                        + " (dormant " + target.getType().name() + " → active SEA_LANTERN). Edit monument.yml to change.");
            }
            case "remove" -> {
                same = list.removeIf(m -> {
                    Object l = m.get("location");
                    if (!(l instanceof Map<?, ?> lm)) return false;
                    return String.valueOf(lm.get("world")).equals(target.getWorld().getName())
                            && num(lm.get("x")) == target.getX()
                            && num(lm.get("y")) == target.getY()
                            && num(lm.get("z")) == target.getZ();
                });
                raw.set(key, list);
                module.saveConfigChanges();
                ok(sender, same ? "Removed the light block you're looking at." : "No configured light block there.");
            }
            default -> err(sender, "Unknown: /tricore monument lights <relic> <add|remove>");
        }
    }

    // ------------------------------------------------------------------ activate / deactivate / reset / stage

    private void activate(CommandSender sender, String[] a) {
        if (a.length < 2 || !knownRelic(a[1].toLowerCase(Locale.ROOT))) {
            err(sender, "Usage: /tricore monument activate <relic>");
            return;
        }
        String relic = a[1].toLowerCase(Locale.ROOT);
        Player src = sender instanceof Player p ? p : null;
        if (manager.activateRelic(relic, src)) ok(sender, "Activated " + relic + ".");
        else err(sender, relic + " is already activated (or unknown).");
    }

    private void deactivate(CommandSender sender, String[] a) {
        if (a.length < 2 || !knownRelic(a[1].toLowerCase(Locale.ROOT))) {
            err(sender, "Usage: /tricore monument deactivate <relic>");
            return;
        }
        String relic = a[1].toLowerCase(Locale.ROOT);
        if (manager.deactivate(relic)) ok(sender, "Deactivated " + relic + ".");
        else err(sender, relic + " is not activated.");
    }

    private void reset(CommandSender sender, String[] a) {
        if (a.length < 2 || !knownRelic(a[1].toLowerCase(Locale.ROOT))) {
            err(sender, "Usage: /tricore monument reset <relic>");
            return;
        }
        String relic = a[1].toLowerCase(Locale.ROOT);
        manager.deactivate(relic);
        ok(sender, "Reset " + relic + ".");
    }

    // ------------------------------------------------------------------ reset* (full + granular)

    /** Full wipe: clears every podium, wipes all challenge progress, and despawns all bosses. */
    private void resetAll(CommandSender sender) {
        int bosses = despawnBosses();
        ChallengeManager cm = module.challengeManager();
        if (cm != null) {
            cm.resetAllChallenges();
            cm.displays().removeAll(); // clear any how-to holograms
        }
        manager.resetAll(); // clears all relics/podiums, lights and Core stage
        ok(sender, "Full Monument reset: all podiums cleared, all challenge progress wiped, "
                + bosses + " boss(es) despawned. (Run /tricore monument reload to bring holograms back.)");
    }

    /** Clears every podium (all inserted relics + their displays), lights and Core — the physical monument only. */
    private void resetPodiums(CommandSender sender) {
        manager.resetAll();
        ChallengeManager cm = module.challengeManager();
        if (cm != null) cm.displays().removeAll(); // also clear the floating how-to holograms
        ok(sender, "Reset all podiums — every relic removed, holograms cleared and the Core reset. (Challenge progress kept; /tricore monument reload restores holograms.)");
    }

    /** Resets every relic's challenge progress so all challenges can be earned again (podiums untouched). */
    private void resetChallenges(CommandSender sender) {
        ChallengeManager cm = module.challengeManager();
        if (cm == null) {
            err(sender, "Challenge system unavailable.");
            return;
        }
        cm.resetAllChallenges();
        ok(sender, "Reset all challenge progress — every relic can be earned again.");
    }

    /** Despawns every live Monument boss without awarding any relic. */
    private void resetBosses(CommandSender sender, boolean announce) {
        int n = despawnBosses();
        if (announce) ok(sender, "Despawned " + n + " active boss(es) (no relics awarded).");
    }

    /** Resets the Trial of Unity: clears ALL configured Unity spots + Bond Points (and their holograms) + progress. */
    private void resetUnity(CommandSender sender) {
        ChallengeManager cm = module.challengeManager();
        if (cm == null) {
            err(sender, "Challenge system unavailable.");
            return;
        }
        YamlConfiguration raw = module.raw();
        int spots = raw.getMapList("challenges.unity.spots").size();
        int bonds = raw.getMapList("challenges.unity.bond-points").size();
        raw.set("challenges.unity.spots", new ArrayList<Map<String, Object>>());
        raw.set("challenges.unity.bond-points", new ArrayList<Map<String, Object>>());
        module.saveConfigChanges(); // reload → setup-marker reconcile removes the spot/bond holograms in loaded chunks
        boolean reset = cm.adminReset("unity");
        ok(sender, "Reset the Trial of Unity: cleared " + spots + " Unity spot(s) + " + bonds
                + " Bond Point(s). Their holograms clear now (or as each area loads)"
                + (reset ? " and progress was wiped." : " (progress reset failed)."));
    }

    /** Despawns all live Monument bosses; returns how many were removed. */
    private int despawnBosses() {
        var bm = module.bossManager();
        return bm != null ? bm.despawnAll() : 0;
    }

    private void stage(CommandSender sender, String[] a) {
        if (a.length < 2) {
            err(sender, "Usage: /tricore monument stage <0|1|2|3|4>");
            return;
        }
        int stage;
        try {
            stage = Integer.parseInt(a[1]);
        } catch (NumberFormatException e) {
            err(sender, "Stage must be a number 0–4.");
            return;
        }
        manager.forceStage(stage);
        ok(sender, "Forced Core stage to " + Math.max(0, Math.min(4, stage))
                + " (visual only — relic activation unchanged).");
    }

    // ------------------------------------------------------------------ challenge <relic> <status|complete|reset>

    private void challenge(CommandSender sender, String[] a) {
        ChallengeManager cm = module.challengeManager();
        if (cm == null) {
            err(sender, "Challenge system unavailable.");
            return;
        }
        if (a.length < 2 || !knownRelic(a[1].toLowerCase(Locale.ROOT))) {
            err(sender, "Usage: /tricore monument challenge <relic> <status|complete|reset>");
            return;
        }
        String relic = a[1].toLowerCase(Locale.ROOT);
        String op = a.length >= 3 ? a[2].toLowerCase(Locale.ROOT) : "status";
        switch (op) {
            case "status" -> {
                ChallengeStatus st = cm.statusOf(relic);
                sender.sendMessage(messages.prefix().append(Component.text(relic + " — " + st
                        + (cm.prerequisitesMet(relic) ? "" : " (prereqs unmet: " + String.join(",", cm.prerequisites(relic)) + ")"),
                        NamedTextColor.AQUA)));
                for (Component line : cm.statusLines(relic, true)) {
                    sender.sendMessage(Component.text("  ").append(line));
                }
            }
            case "complete" -> {
                if (cm.adminComplete(relic)) ok(sender, "Force-completed the " + relic + " challenge (relic awarded).");
                else err(sender, "Could not complete " + relic + ".");
            }
            case "reset" -> {
                if (cm.adminReset(relic)) ok(sender, "Reset the " + relic + " challenge's progress.");
                else err(sender, "Could not reset " + relic + ".");
            }
            default -> err(sender, "Usage: /tricore monument challenge <relic> <status|complete|reset>");
        }
    }

    // ------------------------------------------------------------------ blessing <relic> <enable|disable>

    private void blessingCmd(CommandSender sender, String[] a) {
        if (a.length < 3 || !knownRelic(a[1].toLowerCase(Locale.ROOT))) {
            err(sender, "Usage: /tricore monument blessing <relic> <enable|disable>");
            return;
        }
        String relic = a[1].toLowerCase(Locale.ROOT);
        String op = a[2].toLowerCase(Locale.ROOT);
        boolean enable = op.equals("enable") || op.equals("on") || op.equals("true");
        boolean disable = op.equals("disable") || op.equals("off") || op.equals("false");
        if (!enable && !disable) {
            err(sender, "Usage: /tricore monument blessing <relic> <enable|disable>");
            return;
        }
        module.raw().set("blessings." + relic + ".enabled", enable);
        module.saveConfigChanges(); // reloads → blessing manager re-applies effects
        ok(sender, "Blessing for " + relic + " " + (enable ? "enabled" : "disabled")
                + " (active only while its relic is inserted).");
    }

    // ------------------------------------------------------------------ boss <boss> <spawn|kill>

    private void boss(CommandSender sender, String[] a) {
        var bm = module.bossManager();
        if (bm == null) {
            err(sender, "Boss system unavailable.");
            return;
        }
        String known = String.join(", ", bm.bossIds());
        if (a.length < 2 || !bm.isKnown(a[1].toLowerCase(Locale.ROOT))) {
            err(sender, "Usage: /tricore monument boss <" + (known.isEmpty() ? "id" : known) + "> <spawn|kill>");
            return;
        }
        String id = a[1].toLowerCase(Locale.ROOT);
        String op = a.length >= 3 ? a[2].toLowerCase(Locale.ROOT) : "spawn";
        switch (op) {
            case "spawn" -> {
                if (!(sender instanceof Player player)) {
                    messages.send(sender, "general.player-only");
                    return;
                }
                int nearby = (int) player.getWorld().getNearbyEntities(player.getLocation(), 30, 30, 30).stream()
                        .filter(e -> e instanceof Player).count();
                if (bm.spawn(id, player.getLocation(), Math.max(1, nearby)) != null) {
                    ok(sender, "Spawned boss '" + id + "' at your location.");
                } else {
                    err(sender, "Could not spawn '" + id + "' (check bosses." + id + " config).");
                }
            }
            case "kill" -> {
                int n = bm.kill(id);
                ok(sender, "Killed " + n + " '" + id + "' boss(es).");
            }
            default -> err(sender, "Usage: /tricore monument boss <" + (known.isEmpty() ? "id" : known) + "> <spawn|kill>");
        }
    }

    // ------------------------------------------------------------------ freesummon <relic> (soft-lock backstop)

    /**
     * Admin backstop for the rare case a boss-summon item is lost with no removal event (e.g. deleted by another
     * plugin) and its one-at-a-time lock is stuck. Frees the lock so a fresh item can be earned. Normal losses
     * (despawn/lava/void) free themselves automatically via the item-removal listeners.
     */
    private void freeSummon(CommandSender sender, String[] a) {
        ChallengeManager cm = module.challengeManager();
        if (cm == null) {
            err(sender, "Challenge system unavailable.");
            return;
        }
        if (a.length < 2) {
            err(sender, "Usage: /tricore monument freesummon <ocean|depths|trial|nether>");
            return;
        }
        String relic = a[1].toLowerCase(Locale.ROOT);
        if (!relic.equals("ocean") && !relic.equals("depths") && !relic.equals("trial") && !relic.equals("nether")) {
            err(sender, "Usage: /tricore monument freesummon <ocean|depths|trial|nether>");
            return;
        }
        cm.notifyBossFailed(relic); // clears the one-at-a-time lock (and re-opens Nether's fragment phases)
        ok(sender, "Freed the summon-item lock for '" + relic + "' — a new summon item can now be earned.");
    }

    // ------------------------------------------------------------------ unity <status|spot|bond|start|reset|stage|complete>

    private void unity(CommandSender sender, String[] a) {
        ChallengeManager cm = module.challengeManager();
        if (cm == null) {
            err(sender, "Challenge system unavailable.");
            return;
        }
        String op = a.length >= 2 ? a[1].toLowerCase(Locale.ROOT) : "status";
        switch (op) {
            case "status" -> {
                sender.sendMessage(messages.prefix().append(Component.text("Unity — " + cm.statusOf("unity"),
                        NamedTextColor.LIGHT_PURPLE)));
                for (Component line : cm.statusLines("unity", true)) {
                    sender.sendMessage(Component.text("  ").append(line));
                }
            }
            case "spot" -> spotOrBond(sender, a, "spots", "Unity spot");
            case "bond" -> spotOrBond(sender, a, "bond-points", "Bond Point");
            case "start" -> {
                if (cm.challenge("unity") instanceof com.tricore.monument.challenge.types.UnityChallenge uc) {
                    uc.adminStart();
                    ok(sender, "Attempting to start the Trial of Unity (spots must be occupied).");
                } else err(sender, "Unity challenge unavailable.");
            }
            case "reset" -> {
                if (cm.adminReset("unity")) ok(sender, "Unity attempt + progress reset.");
                else err(sender, "Could not reset Unity.");
            }
            case "stage" -> {
                if (a.length < 3) {
                    err(sender, "Usage: /tricore monument unity stage <1|2|3>");
                    return;
                }
                int s;
                try {
                    s = Integer.parseInt(a[2]);
                } catch (NumberFormatException e) {
                    err(sender, "Stage must be 1, 2 or 3.");
                    return;
                }
                if (cm.challenge("unity") instanceof com.tricore.monument.challenge.types.UnityChallenge uc) {
                    uc.adminStage(s);
                    ok(sender, "Forced Unity to stage " + s + " (testing).");
                } else err(sender, "Unity challenge unavailable.");
            }
            case "complete" -> {
                if (cm.adminComplete("unity")) ok(sender, "Force-completed Unity (relic awarded).");
                else err(sender, "Could not complete Unity.");
            }
            default -> err(sender, "Usage: /tricore monument unity <status|spot|bond|start|reset|stage|complete>");
        }
    }

    /** Shared handler for {@code unity spot|bond <add|remove|list|preview>}, writing to challenges.unity.<key>. */
    private void spotOrBond(CommandSender sender, String[] a, String key, String label) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "general.player-only");
            return;
        }
        String sub = a.length >= 3 ? a[2].toLowerCase(Locale.ROOT) : "list";
        String path = "challenges.unity." + key;
        YamlConfiguration raw = module.raw();
        List<Map<?, ?>> list = new ArrayList<>(raw.getMapList(path));
        switch (sub) {
            case "add" -> {
                var loc = player.getLocation();
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("world", loc.getWorld().getName());
                m.put("x", round(loc.getX()));
                m.put("y", round(loc.getY()));
                m.put("z", round(loc.getZ()));
                list.add(m);
                raw.set(path, list);
                module.saveConfigChanges();
                ok(sender, "Added " + label + " #" + list.size() + " at your position.");
            }
            case "remove" -> {
                if (a.length < 4) {
                    err(sender, "Usage: /tricore monument unity " + a[1] + " remove <number>");
                    return;
                }
                int n;
                try {
                    n = Integer.parseInt(a[3]);
                } catch (NumberFormatException e) {
                    err(sender, "Number required.");
                    return;
                }
                if (n < 1 || n > list.size()) {
                    err(sender, "No " + label + " #" + n + " (there are " + list.size() + ").");
                    return;
                }
                list.remove(n - 1);
                raw.set(path, list);
                module.saveConfigChanges();
                ok(sender, "Removed " + label + " #" + n + ".");
            }
            case "list" -> {
                sender.sendMessage(messages.prefix().append(Component.text(label + "s (" + list.size() + "):",
                        NamedTextColor.AQUA)));
                for (int i = 0; i < list.size(); i++) {
                    Map<?, ?> m = list.get(i);
                    sender.sendMessage(Component.text("  #" + (i + 1) + " " + m.get("world") + " "
                            + m.get("x") + "," + m.get("y") + "," + m.get("z"), NamedTextColor.GRAY));
                }
            }
            case "preview" -> {
                int shown = 0;
                for (Map<?, ?> m : list) {
                    var w = org.bukkit.Bukkit.getWorld(String.valueOf(m.get("world")));
                    if (w == null) continue;
                    var loc = new org.bukkit.Location(w, num(m.get("x")) + 0.5, num(m.get("y")) + 1,
                            num(m.get("z")) + 0.5);
                    w.spawnParticle(org.bukkit.Particle.HAPPY_VILLAGER, loc, 30, 0.3, 0.6, 0.3, 0.1);
                    shown++;
                }
                ok(sender, "Previewing " + shown + " " + label + "(s).");
            }
            default -> err(sender, "Usage: /tricore monument unity " + a[1] + " <add|remove|list|preview>");
        }
    }

    // ------------------------------------------------------------------ fortune setvault / nature pos1|pos2

    private void fortune(CommandSender sender, String[] a) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "general.player-only");
            return;
        }
        if (a.length < 2 || !a[1].equalsIgnoreCase("setvault")) {
            err(sender, "Usage: /tricore monument fortune setvault  (look at the Vault block)");
            return;
        }
        Block t = player.getTargetBlockExact(6);
        if (t == null) {
            err(sender, "Look at the block you want to be the Great Offering Vault.");
            return;
        }
        var raw = module.raw();
        raw.set("challenges.fortune.vault.world", t.getWorld().getName());
        raw.set("challenges.fortune.vault.x", t.getX());
        raw.set("challenges.fortune.vault.y", t.getY());
        raw.set("challenges.fortune.vault.z", t.getZ());
        module.saveConfigChanges();
        ok(sender, "Set the Great Offering Vault to " + t.getX() + "," + t.getY() + "," + t.getZ()
                + ". Players right-click it holding the required materials to contribute.");
    }

    private void natureCmd(CommandSender sender, String[] a) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "general.player-only");
            return;
        }
        if (a.length < 2 || (!a[1].equalsIgnoreCase("pos1") && !a[1].equalsIgnoreCase("pos2"))) {
            err(sender, "Usage: /tricore monument nature <pos1|pos2>  (look at the corner block)");
            return;
        }
        Block t = player.getTargetBlockExact(6);
        Block b = t != null ? t : player.getLocation().getBlock();
        String corner = a[1].equalsIgnoreCase("pos1") ? "min" : "max";
        var raw = module.raw();
        raw.set("challenges.nature.region.world", b.getWorld().getName());
        raw.set("challenges.nature.region." + corner + ".x", b.getX());
        raw.set("challenges.nature.region." + corner + ".y", b.getY());
        raw.set("challenges.nature.region." + corner + ".z", b.getZ());
        module.saveConfigChanges();
        ok(sender, "Set Sanctuary " + corner + " corner to " + b.getX() + "," + b.getY() + "," + b.getZ() + ".");
    }

    // ------------------------------------------------------------------ tab completion

    public List<String> tabComplete(CommandSender sender, String[] a) {
        // "blessings" is the one player-facing (no-permission) subcommand.
        if (!sender.hasPermission(PERMISSION)) {
            return a.length == 1 ? filter(a[0], Stream.of("blessings")) : List.of();
        }
        // a[0] = monument subcommand
        if (a.length == 1) {
            return filter(a[0], Stream.of("status", "reload", "save", "debug", "wand", "setbeacon", "unlight",
                    "testfinale", "clearpreviews", "setup", "path", "lights", "activate", "deactivate", "reset",
                    "resetall", "resetpodiums", "resetchallenges", "resetbosses", "resetunity",
                    "stage", "challenge", "blessing", "blessings", "boss", "unity", "fortune", "nature", "trial",
                    "fragment", "artifact", "freesummon"));
        }
        String sub = a[0].toLowerCase(Locale.ROOT);
        if (a.length == 2) {
            switch (sub) {
                case "debug" -> {
                    return filter(a[1], Stream.of("on", "off"));
                }
                case "stage" -> {
                    return filter(a[1], Stream.of("0", "1", "2", "3", "4"));
                }
                case "setup", "path", "lights", "activate", "deactivate", "reset", "challenge", "blessing" -> {
                    return filter(a[1], manager.getRelicIds().stream());
                }
                case "wand" -> {
                    return filter(a[1], Stream.concat(manager.getRelicIds().stream(), Stream.of("core", "unity", "sanctuary", "vault")));
                }
                case "setbeacon" -> {
                    return filter(a[1], Stream.of("none"));
                }
                case "unity" -> {
                    return filter(a[1], Stream.of("status", "spot", "bond", "start", "reset", "stage", "complete"));
                }
                case "fortune" -> {
                    return filter(a[1], Stream.of("setvault"));
                }
                case "nature" -> {
                    return filter(a[1], Stream.of("pos1", "pos2"));
                }
                case "trial" -> {
                    return filter(a[1], Stream.of("totem"));
                }
                case "fragment" -> {
                    return filter(a[1], Stream.of("fortress", "bastion"));
                }
                case "artifact" -> {
                    RelicChallenge rc = module.challengeManager().challenge("ancient");
                    if (rc instanceof AncientChallenge ac) {
                        return filter(a[1], Stream.concat(ac.artifactNames().keySet().stream(), Stream.of("all")));
                    }
                    return List.of();
                }
                case "freesummon" -> {
                    return filter(a[1], Stream.of("ocean", "depths", "trial", "nether"));
                }
                case "boss" -> {
                    return filter(a[1], module.bossManager() != null
                            ? module.bossManager().bossIds().stream() : Stream.of());
                }
                default -> {
                    return List.of();
                }
            }
        }
        if (a.length == 3) {
            switch (sub) {
                case "setup" -> {
                    return filter(a[2], Stream.of("display", "particle", "regionpos1", "regionpos2", "progressdisplay"));
                }
                case "path" -> {
                    return filter(a[2], Stream.of("add", "clear", "preview"));
                }
                case "lights" -> {
                    return filter(a[2], Stream.of("add", "remove"));
                }
                case "challenge" -> {
                    return filter(a[2], Stream.of("status", "complete", "reset"));
                }
                case "blessing" -> {
                    return filter(a[2], Stream.of("enable", "disable"));
                }
                case "unity" -> {
                    if (a[1].equalsIgnoreCase("spot") || a[1].equalsIgnoreCase("bond")) {
                        return filter(a[2], Stream.of("add", "remove", "list", "preview"));
                    }
                    if (a[1].equalsIgnoreCase("stage")) {
                        return filter(a[2], Stream.of("1", "2", "3"));
                    }
                    return List.of();
                }
                case "boss" -> {
                    return filter(a[2], Stream.of("spawn", "kill"));
                }
                default -> {
                    return List.of();
                }
            }
        }
        return List.of();
    }

    // ------------------------------------------------------------------ helpers

    private boolean knownRelic(String id) {
        return manager.config().relic(id) != null;
    }

    private static List<String> filter(String prefix, Stream<String> options) {
        String p = prefix.toLowerCase(Locale.ROOT);
        return options.filter(s -> s.toLowerCase(Locale.ROOT).startsWith(p)).sorted().toList();
    }

    private static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static int num(Object o) {
        return o instanceof Number n ? n.intValue() : Integer.MIN_VALUE;
    }

    private void ok(CommandSender sender, String msg) {
        sender.sendMessage(messages.prefix().append(Component.text(msg, NamedTextColor.GREEN)));
    }

    private void err(CommandSender sender, String msg) {
        sender.sendMessage(messages.prefix().append(Component.text(msg, NamedTextColor.YELLOW)));
    }
}
