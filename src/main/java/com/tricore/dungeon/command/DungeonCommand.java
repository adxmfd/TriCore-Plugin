package com.tricore.dungeon.command;

import com.tricore.dungeon.DungeonManager;
import com.tricore.dungeon.def.DifficultyDef;
import com.tricore.dungeon.def.DifficultyRegistry;
import com.tricore.dungeon.def.DungeonDefinition;
import com.tricore.dungeon.key.KeyManager;
import com.tricore.dungeon.party.DungeonParty;
import com.tricore.dungeon.party.DungeonPartyManager;
import com.tricore.dungeon.rng.RngMeterManager;
import com.tricore.dungeon.rng.RngMeterMenu;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /dungeon} ({@code /dg}) — the player-facing dungeon command ({@code dungeons-design.md} P4). Entry (with a
 * key + party ready-check), sanctioned exit, dungeon list + info. Gated by {@code tricore.dungeon.use}. The Gate
 * GUI + physical Gateway are a later polish path over this same entry flow; the RNG-meter menu + HUD toggle land
 * with P6. (Difficulty attunement gating is stubbed open until the P6 records DB exists.)
 */
public final class DungeonCommand implements CommandExecutor, TabCompleter {

    private static final String PREFIX = "§b[Dungeon] §r";

    private final DungeonManager manager;
    private final DungeonPartyManager parties;
    private final KeyManager keys;
    private final RngMeterManager rng;

    public DungeonCommand(DungeonManager manager, DungeonPartyManager parties, KeyManager keys, RngMeterManager rng) {
        this.manager = manager;
        this.parties = parties;
        this.keys = keys;
        this.rng = rng;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Players only.");
            return true;
        }
        String sub = args.length == 0 ? "list" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "enter" -> enter(player, args);
            case "leave" -> {
                if (!manager.leaveInstance(player)) player.sendMessage(PREFIX + "§cYou are not in a dungeon.");
                else player.sendMessage(PREFIX + "§aYou left the dungeon.");
            }
            case "list" -> list(player);
            case "info" -> info(player, args);
            case "rng" -> {
                String d = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : preferredDungeon(player);
                if (manager.definitionOf(d) == null) {
                    player.sendMessage(PREFIX + "§cUnknown dungeon '" + d + "'.");
                    return true;
                }
                if (rng == null || !rng.enabled()) {
                    player.sendMessage(PREFIX + "§cThe RNG Meter is disabled.");
                    return true;
                }
                RngMeterMenu.open(player, rng, d);
            }
            default -> help(player);
        }
        return true;
    }

    private void enter(Player player, String[] args) {
        if (args.length < 2) {
            player.sendMessage(PREFIX + "§cUsage: /dungeon enter <dungeon> [difficulty]");
            return;
        }
        String dungeonId = args[1].toLowerCase(Locale.ROOT);
        String diffId = args.length >= 3 ? args[2].toLowerCase(Locale.ROOT) : "normal";
        DungeonDefinition def = manager.definitionOf(dungeonId);
        if (def == null) {
            player.sendMessage(PREFIX + "§cUnknown dungeon '" + dungeonId + "'. Valid: §f" + String.join(", ", DungeonDefinition.ORDER));
            return;
        }
        DifficultyDef diff = manager.difficulties().get(diffId);
        if (diff == null) {
            player.sendMessage(PREFIX + "§cUnknown difficulty '" + diffId + "'. Valid: §f" + String.join(", ", DifficultyRegistry.ORDER));
            return;
        }

        // Resolve the party (leader-only start) or a solo run.
        List<Player> members = new ArrayList<>();
        DungeonParty party = parties.partyOf(player);
        if (party != null) {
            if (!party.isLeader(player.getUniqueId())) {
                player.sendMessage(PREFIX + "§cOnly the party leader can start the run.");
                return;
            }
            if (party.size() > 1 && parties.requireReady() && !party.allReady()) {
                player.sendMessage(PREFIX + "§cNot everyone is ready. Have the party use §f/dparty ready§c.");
                return;
            }
            for (var m : party.members()) {
                Player mp = Bukkit.getPlayer(m);
                if (mp != null && mp.isOnline()) members.add(mp);
            }
        } else {
            members.add(player);
        }

        for (Player m : members) {
            if (manager.instanceOf(m) != null) {
                player.sendMessage(PREFIX + "§c" + m.getName() + " is already in a dungeon.");
                return;
            }
        }
        if (manager.world() == null) {
            player.sendMessage(PREFIX + "§cThe dungeon world is not ready. Try again shortly.");
            return;
        }
        if (!keys.hasKey(player, dungeonId)) {
            player.sendMessage(PREFIX + "§cYou need a §f" + KeyManager.keyIdFor(dungeonId) + "§c to open " + def.name() + ".");
            return;
        }

        // Consume the key, create, and refund it if creation fails (never eat a key on a failed run) — including an
        // ASYNC abort during the paste (world unloads / admin ends it before ACTIVE), via the onAbort callback.
        keys.consumeOne(player, dungeonId);
        DungeonManager.CreateResult result = manager.createInstance(dungeonId, diff, members,
                () -> { if (player.isOnline()) keys.refund(player, dungeonId); });
        if (!result.ok()) {
            keys.refund(player, dungeonId);
            player.sendMessage(PREFIX + "§cCould not start the run: §f" + result.failure() + " §7(key returned).");
            return;
        }
        int rooms = result.instance().layout() != null ? result.instance().layout().size() : 0;
        for (Player m : members) {
            m.sendMessage(PREFIX + "§aEntering §f" + def.name() + "§a [" + diff.id() + "] — " + rooms
                    + " rooms, " + diff.lives() + " shared lives. Teleporting in…");
        }
    }

    private void list(Player player) {
        player.sendMessage(PREFIX + "§fDungeons §7(each supports every difficulty — enter with "
                + "§f/dungeon enter <name> [difficulty]§7, holding that dungeon's key):");
        String diffs = difficultiesLine();
        for (String id : DungeonDefinition.ORDER) {
            DungeonDefinition d = DungeonDefinition.defaultFor(id);
            if (d == null) continue;
            // NOTE: d.tier() is the FAMILY progression order, NOT a difficulty — deliberately not shown here as one.
            player.sendMessage("  §b" + d.id() + " §7— §f" + d.name() + " §7· key §e" + d.keyId()
                    + " §7· boss §f" + d.boss().displayName());
            player.sendMessage("     §7difficulties: §f" + diffs);
        }
    }

    /** The run difficulties every dungeon offers, capitalized in ladder order (e.g. "Normal / Veteran / … / Mythic"). */
    private String difficultiesLine() {
        StringBuilder sb = new StringBuilder();
        for (DifficultyDef d : manager.difficulties().ordered()) {
            if (sb.length() > 0) sb.append(" §7/ §f");
            sb.append(capitalize(d.id()));
        }
        return sb.toString();
    }

    private static String capitalize(String s) {
        return s == null || s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private void info(Player player, String[] args) {
        if (args.length < 2) {
            player.sendMessage(PREFIX + "§cUsage: /dungeon info <dungeon>");
            return;
        }
        DungeonDefinition d = manager.definitionOf(args[1].toLowerCase(Locale.ROOT));
        if (d == null) {
            player.sendMessage(PREFIX + "§cUnknown dungeon '" + args[1] + "'.");
            return;
        }
        player.sendMessage(PREFIX + "§f" + d.name() + " §7(" + d.id() + ")");
        player.sendMessage("  §7family stage §f" + d.tier() + "§7/5 §8(progression order — NOT the difficulty)");
        player.sendMessage("  §7difficulties §f" + difficultiesLine() + " §8(chosen per run: /dungeon enter "
                + d.id() + " <difficulty>)");
        player.sendMessage("  §7key §f" + d.keyId() + " §7· boss §f" + d.boss().displayName()
                + " §7· featured §f" + d.featuredClass());
        player.sendMessage("  §7materials §f" + String.join(", ", d.commonMaterials()) + ", "
                + String.join(", ", d.eliteMaterials()));
        player.sendMessage("  §7rooms §f" + d.roomPlan().minRooms() + "–" + d.roomPlan().maxRooms()
                + " §7· run ~§f" + d.runLengthMinutes() + "m");
    }

    private void help(Player player) {
        player.sendMessage(PREFIX + "§7/dungeon <enter|leave|list|info|rng>");
    }

    /** The dungeon a player is currently in (for a context-aware RNG menu), else the entry dungeon. */
    private String preferredDungeon(Player player) {
        String d = manager.dungeonIdOf(player);
        return d != null ? d : "crypt";
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : new String[]{"enter", "leave", "list", "info", "rng"}) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(s);
            }
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("enter") || args[0].equalsIgnoreCase("info")
                || args[0].equalsIgnoreCase("rng"))) {
            for (String d : DungeonDefinition.ORDER) if (d.startsWith(args[1].toLowerCase(Locale.ROOT))) out.add(d);
        } else if (args.length == 3 && args[0].equalsIgnoreCase("enter")) {
            for (String d : DifficultyRegistry.ORDER) if (d.startsWith(args[2].toLowerCase(Locale.ROOT))) out.add(d);
        }
        return out;
    }
}
