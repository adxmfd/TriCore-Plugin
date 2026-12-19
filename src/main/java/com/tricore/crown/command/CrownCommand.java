package com.tricore.crown.command;

import com.tricore.crown.CrownManager;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** {@code /crown} — list crown variants, give one (admin), or reload the crown config (admin). */
public final class CrownCommand implements CommandExecutor, TabCompleter {

    private final CrownManager crowns;
    private final Runnable reloadAll;
    private final MiniMessage mm = MiniMessage.miniMessage();

    public CrownCommand(CrownManager crowns, Runnable reloadAll) {
        this.crowns = crowns;
        this.reloadAll = reloadAll;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!crowns.enabled()) {
            sender.sendMessage(mm.deserialize("<red>The crowns module is disabled."));
            return true;
        }
        String sub = args.length == 0 ? "list" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "reload" -> {
                if (!sender.hasPermission("tricore.crown.admin")) {
                    sender.sendMessage(mm.deserialize("<red>You don't have permission."));
                    return true;
                }
                reloadAll.run();
                sender.sendMessage(mm.deserialize("<green>TriCore config reloaded."));
            }
            case "give" -> {
                if (!sender.hasPermission("tricore.crown.admin")) {
                    sender.sendMessage(mm.deserialize("<red>You don't have permission."));
                    return true;
                }
                if (args.length < 2) {
                    sender.sendMessage(mm.deserialize("<red>Usage: /crown give <material> [player]"));
                    return true;
                }
                CrownManager.CrownDef def = crowns.def(args[1]);
                if (def == null) {
                    sender.sendMessage(mm.deserialize("<red>Unknown crown '" + args[1] + "'. Try /crown list."));
                    return true;
                }
                Player target;
                if (args.length >= 3) {
                    target = Bukkit.getPlayerExact(args[2]);
                    if (target == null) {
                        sender.sendMessage(mm.deserialize("<red>Player '" + args[2] + "' is not online."));
                        return true;
                    }
                } else if (sender instanceof Player p) {
                    target = p;
                } else {
                    sender.sendMessage(mm.deserialize("<red>Specify a player from console: /crown give <material> <player>"));
                    return true;
                }
                ItemStack crown = crowns.create(def.id());
                if (crown == null) {
                    sender.sendMessage(mm.deserialize("<red>Could not create that crown."));
                    return true;
                }
                var overflow = target.getInventory().addItem(crown);
                overflow.values().forEach(it -> target.getWorld().dropItemNaturally(target.getLocation(), it));
                target.sendMessage(mm.deserialize("<gray>You received a ").append(crowns.name(def.id()))
                        .append(mm.deserialize("<gray>.")));
                if (!target.equals(sender)) {
                    sender.sendMessage(mm.deserialize("<green>Gave ").append(crowns.name(def.id()))
                            .append(mm.deserialize("<green> to <white>" + target.getName() + "<green>.")));
                }
            }
            case "recipe" -> {
                if (args.length < 2) {
                    sender.sendMessage(mm.deserialize("<red>Usage: /crown recipe <material>"));
                    return true;
                }
                CrownManager.CrownDef d = crowns.def(args[1]);
                CrownManager.RecipeSpec spec = crowns.recipe(args[1]);
                if (d == null || spec == null) {
                    sender.sendMessage(mm.deserialize("<red>Unknown crown '" + args[1] + "'. Try /crown list."));
                    return true;
                }
                sender.sendMessage(mm.deserialize("<dark_gray>Recipe for ").append(crowns.name(d.id())).append(mm.deserialize("<dark_gray>:")));
                for (net.kyori.adventure.text.Component row : renderGrid(spec)) sender.sendMessage(row);
                for (var e : legend(spec).entrySet()) {
                    sender.sendMessage(mm.deserialize("<dark_gray>  " + e.getKey() + " = <gray>" + pretty(e.getValue().name())));
                }
            }
            default -> { // "list" and anything else
                sender.sendMessage(mm.deserialize("<gold><bold>Crowns</bold> <gray>(craft the matching material into a crown; each gives +armor when worn):"));
                for (CrownManager.CrownDef d : crowns.definitions()) {
                    CrownManager.RecipeSpec spec = crowns.recipe(d.id());
                    sender.sendMessage(mm.deserialize("<dark_gray>• ").append(crowns.name(d.id()))
                            .append(mm.deserialize("<dark_gray> — <gray>" + (spec == null ? pretty(d.ingredient().name()) : craftSummary(spec)))));
                }
                sender.sendMessage(mm.deserialize("<dark_gray>See a layout with <gray>/crown recipe <material><dark_gray>."));
                if (sender.hasPermission("tricore.crown.admin")) {
                    sender.sendMessage(mm.deserialize("<dark_gray>Admin: <gray>/crown give <material> [player]"));
                }
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : List.of("list", "recipe", "give", "reload")) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(s);
            }
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("give") || args[0].equalsIgnoreCase("recipe"))) {
            for (CrownManager.CrownDef d : crowns.definitions()) {
                if (d.id().startsWith(args[1].toLowerCase(Locale.ROOT))) out.add(d.id());
            }
        } else if (args.length == 3 && args[0].equalsIgnoreCase("give")) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT))) out.add(p.getName());
            }
        }
        return out;
    }

    /** Draws the 3-row crafting grid: a filled cell = white square, empty = faint square. */
    private List<net.kyori.adventure.text.Component> renderGrid(CrownManager.RecipeSpec spec) {
        List<net.kyori.adventure.text.Component> rows = new ArrayList<>();
        for (String row : spec.shape()) {
            StringBuilder sb = new StringBuilder("<gray>  ");
            String padded = (row + "   ").substring(0, 3);
            for (char ch : padded.toCharArray()) {
                sb.append(ch == ' ' ? "<dark_gray>▢ " : "<white>▣ ");
            }
            rows.add(mm.deserialize(sb.toString()));
        }
        return rows;
    }

    /** char -> material for the recipe's legend (only characters actually used in the shape). */
    private java.util.Map<Character, org.bukkit.Material> legend(CrownManager.RecipeSpec spec) {
        java.util.Map<Character, org.bukkit.Material> used = new java.util.LinkedHashMap<>();
        for (String row : spec.shape()) {
            for (char ch : row.toCharArray()) {
                if (ch != ' ' && spec.ingredients().containsKey(ch)) used.put(ch, spec.ingredients().get(ch));
            }
        }
        return used;
    }

    /** e.g. "5x Gold Ingot" or "2x Diamond, 3x Gold Ingot". */
    private String craftSummary(CrownManager.RecipeSpec spec) {
        java.util.Map<org.bukkit.Material, Integer> counts = new java.util.LinkedHashMap<>();
        for (String row : spec.shape()) {
            for (char ch : row.toCharArray()) {
                org.bukkit.Material m = spec.ingredients().get(ch);
                if (m != null) counts.merge(m, 1, Integer::sum);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (var e : counts.entrySet()) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(e.getValue()).append("x ").append(pretty(e.getKey().name()));
        }
        return sb.toString();
    }

    private static String pretty(String enumName) {
        String[] parts = enumName.toLowerCase(Locale.ROOT).split("_");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return sb.toString();
    }
}
