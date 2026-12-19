package com.civworld.command;

import com.civworld.CivWorldConfig;
import com.civworld.CivilizationWorldGenPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.util.List;
import java.util.Locale;

/** {@code /civworld reload|info} — reload config (new chunks only) and inspect the configured layout. */
public final class CivWorldCommand implements CommandExecutor, TabCompleter {

    private final CivilizationWorldGenPlugin plugin;

    public CivWorldCommand(CivilizationWorldGenPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        String sub = args.length == 0 ? "info" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "reload" -> {
                plugin.loadConfiguration();
                World w = Bukkit.getWorld(plugin.config().worldName);
                if (w != null) plugin.applyBorder(w);
                msg(sender, NamedTextColor.GREEN, "CivilizationWorldGen config reloaded. "
                        + "Changes apply to NEWLY generated chunks only; existing chunks are unchanged.");
            }
            case "info" -> info(sender);
            default -> msg(sender, NamedTextColor.RED, "Usage: /civworld <reload|info>");
        }
        return true;
    }

    private void info(CommandSender sender) {
        CivWorldConfig c = plugin.config();
        World w = Bukkit.getWorld(c.worldName);
        msg(sender, NamedTextColor.GOLD, "=== CivilizationWorldGen ===");
        msg(sender, NamedTextColor.GRAY, "World: " + c.worldName
                + (w != null ? " (loaded, seed " + w.getSeed() + ")" : " (not loaded)"));
        msg(sender, NamedTextColor.GRAY, "Water level: " + c.waterLevel
                + "  ·  Ocean floor: " + c.floorY + " → " + c.deepOceanY
                + "  ·  Border: " + (c.borderSize > 0 ? (long) c.borderSize + " blocks" : "none"));
        msg(sender, NamedTextColor.GRAY, "Coast transition: " + (long) c.transitionWidth
                + "  ·  min-channel: " + (long) c.minChannel);
        island(sender, "West", c.west);
        island(sender, "East", c.east);
        island(sender, "Neutral", c.neutral);
        if (c.outwardWasClamped()) {
            msg(sender, NamedTextColor.YELLOW, "Note: outward coastline push auto-reduced to keep islands "
                    + "from merging (islands are close relative to their radii).");
        }
    }

    private void island(CommandSender sender, String name, CivWorldConfig.Island i) {
        msg(sender, NamedTextColor.AQUA, name + ": center (" + (long) i.centerX + ", " + (long) i.centerZ
                + ")  radius (" + (long) i.radiusX + " x " + (long) i.radiusZ + ")  "
                + "coast +" + (long) i.maxOutward + "/-" + (long) i.maxInward + " blocks");
    }

    private void msg(CommandSender sender, NamedTextColor color, String text) {
        sender.sendMessage(Component.text(text, color));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (args.length == 1) return List.of("reload", "info");
        return List.of();
    }
}
