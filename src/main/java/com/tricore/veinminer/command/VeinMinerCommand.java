package com.tricore.veinminer.command;

import com.tricore.config.Messages;
import com.tricore.veinminer.VeinMinerManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * {@code /veinminer [on|off|status]} (alias {@code /vm}) — toggles the player's personal VeinMiner
 * preference.
 *
 * <p>This exists primarily so <b>Bedrock (Geyser) players can control VeinMiner</b>. The shift +
 * right-click gesture in {@link com.tricore.veinminer.VeinMinerListener} depends on a
 * {@code RIGHT_CLICK_AIR}/{@code RIGHT_CLICK_BLOCK} {@code PlayerInteractEvent} fired while sneaking,
 * which Geyser does not reliably deliver for Bedrock clients — so those players otherwise cannot turn
 * VeinMiner off/on (the vein-mining itself already works cross-platform, since it runs off the
 * server-side {@code BlockBreakEvent}). Commands round-trip perfectly through Geyser, so this gives
 * every player a dependable toggle. It flips the persisted preference and needs no pickaxe in hand.
 */
public final class VeinMinerCommand implements CommandExecutor, TabCompleter {

    private final VeinMinerManager veinMiner;
    private final Messages messages;

    public VeinMinerCommand(VeinMinerManager veinMiner, Messages messages) {
        this.veinMiner = veinMiner;
        this.messages = messages;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            messages.send(sender, "general.player-only");
            return true;
        }
        if (!veinMiner.isToggleAllowed()) {
            player.sendMessage(messages.prefix().append(
                    Component.text("VeinMiner toggling is currently disabled.", NamedTextColor.RED)));
            return true;
        }

        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "toggle";
        boolean disabled;
        switch (sub) {
            case "on", "enable" -> {
                veinMiner.setDisabledFor(player, false);
                disabled = false;
            }
            case "off", "disable" -> {
                veinMiner.setDisabledFor(player, true);
                disabled = true;
            }
            case "toggle" -> {
                disabled = !veinMiner.isDisabledFor(player);
                veinMiner.setDisabledFor(player, disabled);
            }
            case "status" -> {
                boolean off = veinMiner.isDisabledFor(player);
                player.sendMessage(messages.prefix()
                        .append(Component.text("VeinMiner is ", NamedTextColor.GRAY))
                        .append(Component.text(off ? "OFF" : "ON", off ? NamedTextColor.RED : NamedTextColor.GREEN))
                        .append(Component.text(" for you.", NamedTextColor.GRAY)));
                return true;
            }
            default -> {
                player.sendMessage(messages.prefix().append(
                        Component.text("Usage: /veinminer [on|off|status]", NamedTextColor.YELLOW)));
                return true;
            }
        }

        player.sendMessage(messages.prefix()
                .append(Component.text("VeinMiner ", NamedTextColor.GRAY))
                .append(Component.text(disabled ? "disabled" : "enabled",
                        disabled ? NamedTextColor.RED : NamedTextColor.GREEN))
                .append(Component.text(" for you.", NamedTextColor.GRAY)));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            String p = args[0].toLowerCase(Locale.ROOT);
            return Stream.of("on", "off", "status").filter(s -> s.startsWith(p)).toList();
        }
        return List.of();
    }
}
