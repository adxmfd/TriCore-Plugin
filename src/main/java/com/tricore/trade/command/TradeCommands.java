package com.tricore.trade.command;

import com.tricore.auth.AuthManager;
import com.tricore.config.Messages;
import com.tricore.trade.TradeManager;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.tricore.config.Messages.ph;

/**
 * {@code /trade <player|accept|deny|cancel> [player]} and {@code /tradeaccept [player]}. Validation,
 * the player-only gate, and the auth gate live here (mirroring {@link com.tricore.tpa.command.TpaCommands});
 * the region gate and all trade logic live in {@link TradeManager}.
 */
public final class TradeCommands implements CommandExecutor, TabCompleter {

    private static final List<String> SUBS = List.of("accept", "deny", "cancel");

    private final TradeManager trade;
    private final Messages messages;
    private final AuthManager auth;

    public TradeCommands(TradeManager trade, Messages messages, AuthManager auth) {
        this.trade = trade;
        this.messages = messages;
        this.auth = auth;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "general.player-only");
            return true;
        }
        if (auth.isEnabled() && !auth.isAuthenticated(player)) {
            messages.send(player, "general.must-authenticate");
            return true;
        }

        String name = command.getName().toLowerCase(Locale.ROOT);
        if (name.equals("tradeaccept")) {
            trade.accept(player, args.length > 0 ? args[0] : null);
            return true;
        }

        if (args.length == 0) {
            messages.send(player, "trade.usage");
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "accept" -> trade.accept(player, args.length > 1 ? args[1] : null);
            case "deny" -> trade.deny(player, args.length > 1 ? args[1] : null);
            case "cancel" -> trade.cancelFor(player);
            default -> {
                Player target = Bukkit.getPlayerExact(args[0]);
                if (target == null) {
                    messages.send(player, "general.player-not-found", ph("player", args[0]));
                    return true;
                }
                trade.request(player, target);
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        if (name.equals("tradeaccept")) {
            if (args.length == 1) addPlayers(out, args[0]);
            return out;
        }
        if (args.length == 1) {
            String p = args[0].toLowerCase(Locale.ROOT);
            for (String s : SUBS) if (s.startsWith(p)) out.add(s);
            addPlayers(out, args[0]);
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("accept") || args[0].equalsIgnoreCase("deny"))) {
            addPlayers(out, args[1]);
        }
        return out;
    }

    private void addPlayers(List<String> out, String prefix) {
        String p = prefix.toLowerCase(Locale.ROOT);
        for (Player pl : Bukkit.getOnlinePlayers()) {
            if (pl.getName().toLowerCase(Locale.ROOT).startsWith(p)) out.add(pl.getName());
        }
    }
}
