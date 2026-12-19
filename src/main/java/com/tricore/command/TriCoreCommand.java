package com.tricore.command;

import com.tricore.admin.AdminGui;
import com.tricore.auth.PasswordHasher;
import com.tricore.ban.BanHammer;
import com.tricore.config.Messages;
import com.tricore.faction.command.FactionAdminCommand;
import com.tricore.item.CustomItemDef;
import com.tricore.item.CustomItemRegistry;
import com.tricore.item.command.ItemAdminCommand;
import com.tricore.monument.command.MonumentCommand;
import com.tricore.role.RoleSyncManager;
import com.tricore.storage.MySqlStorage;
import com.tricore.storage.Storage;
import com.tricore.storage.StorageFactory;
import com.tricore.storage.StorageMigrator;
import com.tricore.web.WebDashboard;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/** {@code /tricore <reload|info|rolesync|web|migrate>} — plugin-wide admin command. */
public final class TriCoreCommand implements CommandExecutor, TabCompleter {

    private final JavaPlugin plugin;
    private final Messages messages;
    private final Runnable reloadAll;
    private final RoleSyncManager roleSync;
    private final WebDashboard webDashboard;
    private final Storage storage;
    private final AdminGui adminGui;
    private final MonumentCommand monumentCommand; // nullable when the Monument module is disabled
    private final FactionAdminCommand factionAdmin;
    private final ItemAdminCommand itemAdmin; // nullable when the dungeon item framework (modules.dungeon) is off
    private final CustomItemRegistry itemRegistry; // nullable when modules.dungeon is off — used by `resourcepack debug`
    private final com.tricore.dungeon.command.DungeonAdminCommand dungeonAdmin; // nullable when modules.dungeon is off
    private final BanHammer banHammer;

    public TriCoreCommand(JavaPlugin plugin, Messages messages, Runnable reloadAll, RoleSyncManager roleSync,
                          WebDashboard webDashboard, Storage storage, AdminGui adminGui,
                          MonumentCommand monumentCommand, FactionAdminCommand factionAdmin,
                          CustomItemRegistry itemRegistry, com.tricore.dungeon.DungeonModule dungeonModule) {
        this.plugin = plugin;
        this.messages = messages;
        this.reloadAll = reloadAll;
        this.roleSync = roleSync;
        this.webDashboard = webDashboard;
        this.storage = storage;
        this.adminGui = adminGui;
        this.monumentCommand = monumentCommand;
        this.factionAdmin = factionAdmin;
        this.itemAdmin = itemRegistry != null ? new ItemAdminCommand(itemRegistry) : null;
        this.itemRegistry = itemRegistry;
        this.dungeonAdmin = dungeonModule != null ? dungeonModule.adminCommand() : null;
        this.banHammer = new BanHammer(plugin);
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        String sub = args.length > 0 ? args[0].toLowerCase() : "info";
        switch (sub) {
            case "gui", "admin" -> {
                if (!sender.hasPermission("tricore.admin")) {
                    messages.send(sender, "general.no-permission");
                    return true;
                }
                if (!(sender instanceof Player player)) {
                    messages.send(sender, "general.player-only");
                    return true;
                }
                adminGui.openMain(player);
            }
            case "reload" -> {
                if (!sender.hasPermission("tricore.admin.reload")) {
                    messages.send(sender, "general.no-permission");
                    return true;
                }
                reloadAll.run();
                messages.send(sender, "general.reloaded");
            }
            case "rolesync" -> {
                if (!sender.hasPermission("tricore.admin")) {
                    messages.send(sender, "general.no-permission");
                    return true;
                }
                if (args.length < 2) {
                    sender.sendMessage(Component.text("Usage: /tricore rolesync <player>", NamedTextColor.YELLOW));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    messages.send(sender, "general.player-not-found", Messages.ph("player", args[1]));
                    return true;
                }
                roleSync.syncPlayer(target.getUniqueId());
                sender.sendMessage(messages.prefix()
                        .append(Component.text("Role sync queued for " + target.getName() + ".", NamedTextColor.GREEN)));
            }
            case "web" -> {
                if (!sender.hasPermission("tricore.admin")) {
                    messages.send(sender, "general.no-permission");
                    return true;
                }
                if (args.length >= 2 && args[1].equalsIgnoreCase("password")) {
                    if (args.length < 3) {
                        sender.sendMessage(Component.text("Usage: /tricore web password <new-password>", NamedTextColor.YELLOW));
                        return true;
                    }
                    plugin.getConfig().set("web.password-hash", PasswordHasher.hash(args[2]));
                    plugin.saveConfig();
                    webDashboard.reload();
                    sender.sendMessage(messages.prefix().append(
                            Component.text("Dashboard password updated (stored hashed).", NamedTextColor.GREEN)));
                } else {
                    boolean on = plugin.getConfig().getBoolean("web.enabled", false);
                    sender.sendMessage(messages.prefix().append(Component.text("Web dashboard: "
                            + (on ? "enabled" : "disabled") + " on " + plugin.getConfig().getString("web.bind-address", "0.0.0.0")
                            + ":" + plugin.getConfig().getInt("web.port", 8765), NamedTextColor.AQUA)));
                    sender.sendMessage(Component.text("  /tricore web password <new>  — rotate the login password",
                            NamedTextColor.DARK_GRAY));
                }
            }
            case "migrate" -> handleMigrate(sender, args);
            case "hammer" -> handleHammer(sender, args);
            case "resourcepack", "rp" -> handleResourcePackDebug(sender, args);
            case "monument" -> {
                if (monumentCommand == null) {
                    sender.sendMessage(Component.text("The Monument module is disabled (modules.monument: false).",
                            NamedTextColor.YELLOW));
                    return true;
                }
                monumentCommand.handle(sender, java.util.Arrays.copyOfRange(args, 1, args.length));
            }
            case "faction", "factions" -> factionAdmin.handle(sender, java.util.Arrays.copyOfRange(args, 1, args.length));
            case "item" -> {
                if (itemAdmin == null) {
                    sender.sendMessage(Component.text("The dungeon item framework is disabled (modules.dungeon: false).",
                            NamedTextColor.YELLOW));
                    return true;
                }
                itemAdmin.handle(sender, java.util.Arrays.copyOfRange(args, 1, args.length));
            }
            case "dungeon" -> {
                if (dungeonAdmin == null) {
                    sender.sendMessage(Component.text("The dungeon engine is disabled (modules.dungeon: false).",
                            NamedTextColor.YELLOW));
                    return true;
                }
                dungeonAdmin.handle(sender, java.util.Arrays.copyOfRange(args, 1, args.length));
            }
            case "info" -> {
                String version = plugin.getPluginMeta().getVersion();
                sender.sendMessage(messages.prefix()
                        .append(Component.text("TriCore v" + version, NamedTextColor.AQUA)));
                sender.sendMessage(Component.text("  All-in-one server essentials", NamedTextColor.GRAY));
                sender.sendMessage(Component.text("  /tricore gui · reload · rolesync · web · migrate · hammer · faction"
                        + " · resourcepack" + (itemAdmin != null ? " · item" : "") + (dungeonAdmin != null ? " · dungeon" : ""),
                        NamedTextColor.DARK_GRAY));
            }
            default -> messages.send(sender, "general.unknown-command");
        }
        return true;
    }

    /**
     * {@code /tricore migrate mysql}: copies the live SQLite data into the configured MySQL backend
     * (non-destructive). Runs off the main thread. The admin then switches {@code storage.type: mysql}
     * and restarts to use the copy.
     */
    private void handleMigrate(CommandSender sender, String[] args) {
        if (!sender.hasPermission("tricore.admin")) {
            messages.send(sender, "general.no-permission");
            return;
        }
        if (args.length < 2 || !args[1].equalsIgnoreCase("mysql")) {
            sender.sendMessage(Component.text("Usage: /tricore migrate mysql", NamedTextColor.YELLOW));
            sender.sendMessage(Component.text("  Copies this server's SQLite data into the MySQL backend "
                    + "configured under storage.mysql (non-destructive).", NamedTextColor.DARK_GRAY));
            return;
        }
        if (storage instanceof MySqlStorage) {
            sender.sendMessage(messages.prefix().append(
                    Component.text("Already running on MySQL — nothing to migrate.", NamedTextColor.YELLOW)));
            return;
        }
        sender.sendMessage(messages.prefix().append(
                Component.text("Migrating SQLite → MySQL… (this may take a moment)", NamedTextColor.AQUA)));
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            MySqlStorage target = StorageFactory.createMySql(plugin);
            try {
                target.connect();
            } catch (SQLException e) {
                String msg = e.getMessage();
                Bukkit.getScheduler().runTask(plugin, () -> sender.sendMessage(messages.prefix().append(
                        Component.text("Migration failed to open MySQL: " + msg, NamedTextColor.RED))));
                target.close();
                return;
            }
            Map<String, Integer> counts;
            try {
                counts = StorageMigrator.migrate(storage, target);
            } catch (RuntimeException e) {
                String msg = String.valueOf(e.getMessage());
                Bukkit.getScheduler().runTask(plugin, () -> sender.sendMessage(messages.prefix().append(
                        Component.text("Migration error: " + msg, NamedTextColor.RED))));
                return;
            } finally {
                target.close();
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                sender.sendMessage(messages.prefix().append(
                        Component.text("Migration complete. Copied:", NamedTextColor.GREEN)));
                counts.forEach((table, n) -> sender.sendMessage(
                        Component.text("  " + table + ": " + n, NamedTextColor.GRAY)));
                sender.sendMessage(Component.text("  Now set storage.type: mysql in config.yml and restart.",
                        NamedTextColor.DARK_GRAY));
            });
        });
    }

    /**
     * {@code /tricore hammer <player>}: gives the target the Ban Hammer (a modified mace that bans whoever it
     * kills). The item is unobtainable otherwise, so this command is the only source. Requires {@code tricore.admin}.
     */
    private void handleHammer(CommandSender sender, String[] args) {
        if (!sender.hasPermission("tricore.admin")) {
            messages.send(sender, "general.no-permission");
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(Component.text("Usage: /tricore hammer <player>", NamedTextColor.YELLOW));
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            messages.send(sender, "general.player-not-found", Messages.ph("player", args[1]));
            return;
        }
        var leftover = target.getInventory().addItem(banHammer.create());
        // Full inventory → drop the overflow at the target's feet so the hammer is never lost.
        leftover.values().forEach(stack -> target.getWorld().dropItemNaturally(target.getLocation(), stack));
        sender.sendMessage(messages.prefix().append(
                Component.text("Gave the Ban Hammer to " + target.getName() + ".", NamedTextColor.GREEN)));
        target.sendMessage(messages.prefix()
                .append(Component.text("You have been given the ", NamedTextColor.GRAY))
                .append(BanHammer.displayName())
                .append(Component.text(".", NamedTextColor.GRAY)));
    }

    /**
     * {@code /tricore resourcepack debug <held|itemId>} (op) — the DEV missing-model diagnostic. Reports a custom
     * item's TriCore {@code item_id}, its live {@code item_model} + {@code custom_model_data}, the expected pack asset
     * path ({@code assets/tricore/items/<id>.json}), and whether that asset is present in a local pack directory. Use
     * it to confirm, in-game, that a held/known item's model actually ships in the pack (the R7 breakage class).
     */
    private void handleResourcePackDebug(CommandSender sender, String[] args) {
        if (!sender.hasPermission("tricore.admin")) {
            messages.send(sender, "general.no-permission");
            return;
        }
        if (args.length < 3 || !args[1].equalsIgnoreCase("debug")) {
            sender.sendMessage(Component.text("Usage: /tricore resourcepack debug <held|itemId>", NamedTextColor.YELLOW));
            sender.sendMessage(Component.text("  Reports a custom item's item_id, item_model, and whether the pack "
                    + "ships its asset.", NamedTextColor.DARK_GRAY));
            return;
        }
        String target = args[2];

        // Resolve the item id + item_model + custom_model_data from either the held item or a known registry id.
        String itemId;
        String model;   // "namespace:path" or null
        Integer cmd;    // custom model data or null
        if (target.equalsIgnoreCase("held")) {
            if (!(sender instanceof Player player)) {
                messages.send(sender, "general.player-only");
                return;
            }
            ItemStack held = player.getInventory().getItemInMainHand();
            if (held.getType().isAir()) {
                sender.sendMessage(Component.text("Hold an item in your main hand first.", NamedTextColor.YELLOW));
                return;
            }
            ItemMeta meta = held.getItemMeta();
            itemId = itemRegistry != null ? itemRegistry.factory().itemId(held) : null;
            NamespacedKey mk = meta != null ? meta.getItemModel() : null;
            model = mk != null ? mk.asString() : null;
            cmd = (meta != null && meta.hasCustomModelData()) ? meta.getCustomModelData() : null;
            sender.sendMessage(messages.prefix().append(Component.text("Held: " + held.getType().getKey().asString(),
                    NamedTextColor.AQUA)));
        } else {
            if (itemRegistry == null) {
                sender.sendMessage(Component.text("The dungeon item framework is disabled (modules.dungeon: false) — "
                        + "only `held` inspection is available.", NamedTextColor.YELLOW));
                return;
            }
            CustomItemDef def = itemRegistry.get(target);
            if (def == null) {
                sender.sendMessage(Component.text("No custom item with id '" + target + "'.", NamedTextColor.YELLOW));
                return;
            }
            itemId = def.id();
            model = def.model(); // declared item-model ("tricore:<id>" or null)
            cmd = def.customModelData();
            sender.sendMessage(messages.prefix().append(Component.text("Registry item: " + def.id() + " (base "
                    + def.material().getKey().asString() + ")", NamedTextColor.AQUA)));
        }

        line(sender, "item_id", itemId != null ? itemId : "<not a TriCore item>");
        line(sender, "item_model", model != null ? model : "<none> → renders vanilla base");
        line(sender, "custom_model_data", cmd != null ? String.valueOf(cmd) : "<none>");

        if (model == null || model.isBlank()) {
            sender.sendMessage(Component.text("  This item declares no custom model — it renders as its vanilla base "
                    + "(no pack asset required).", NamedTextColor.GRAY));
            return;
        }
        String ns = model.contains(":") ? model.substring(0, model.indexOf(':')) : "minecraft";
        String path = model.contains(":") ? model.substring(model.indexOf(':') + 1) : model;
        if (!ns.equals("tricore")) {
            sender.sendMessage(Component.text("  Vanilla model namespace (" + ns + ") — renders vanilla, "
                    + "no TriCore pack asset required.", NamedTextColor.GRAY));
            return;
        }
        String defPath = "assets/tricore/items/" + path + ".json";
        line(sender, "expected asset", defPath);

        // Look for the item-definition in a local pack directory (DEV checkout / plugin folder). The live pack is
        // normally hosted remotely, so a "not found locally" is informational, not necessarily a fault.
        File found = null;
        File root = null;
        for (File base : candidatePackRoots()) {
            File f = new File(base, defPath);
            if (f.isFile()) {
                found = f;
                root = base;
                break;
            }
        }
        if (found != null) {
            sender.sendMessage(Component.text("  ✔ asset PRESENT in " + root.getPath(), NamedTextColor.GREEN));
        } else {
            sender.sendMessage(Component.text("  ✖ asset NOT found in any local pack dir (checked: "
                    + candidatePackRoots().size() + "). If the pack is hosted remotely this is expected; otherwise "
                    + "the model would render as the missing-model.", NamedTextColor.RED));
        }
    }

    /** Candidate directories that may contain an unpacked TriCore-Pack (assets/tricore/...). */
    private List<File> candidatePackRoots() {
        List<File> roots = new ArrayList<>();
        File data = plugin.getDataFolder();
        roots.add(new File(data, "TriCore-Pack"));                                  // plugins/TriCore/TriCore-Pack
        File pluginsParent = data.getParentFile() != null ? data.getParentFile().getParentFile() : null; // server root
        if (pluginsParent != null) {
            roots.add(new File(pluginsParent, "TriCore-Pack"));
            roots.add(new File(pluginsParent, "resourcepack/TriCore-Pack"));
        }
        roots.add(new File("resourcepack/TriCore-Pack"));                           // dev checkout / working dir
        roots.add(new File("TriCore-Pack"));
        return roots;
    }

    private void line(CommandSender sender, String key, String value) {
        sender.sendMessage(Component.text("  " + key + ": ", NamedTextColor.GRAY)
                .append(Component.text(value, NamedTextColor.WHITE)));
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                      @NotNull String label, @NotNull String[] args) {
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            Stream<String> subs = Stream.of("gui", "reload", "info", "rolesync", "web", "migrate", "hammer",
                    "faction", "resourcepack");
            if (monumentCommand != null) subs = Stream.concat(subs, Stream.of("monument"));
            if (itemAdmin != null) subs = Stream.concat(subs, Stream.of("item"));
            if (dungeonAdmin != null) subs = Stream.concat(subs, Stream.of("dungeon"));
            return subs.filter(s -> s.startsWith(prefix)).toList();
        }
        if (args[0].equalsIgnoreCase("monument") && monumentCommand != null) {
            return monumentCommand.tabComplete(sender, java.util.Arrays.copyOfRange(args, 1, args.length));
        }
        if (args[0].equalsIgnoreCase("item") && itemAdmin != null) {
            return itemAdmin.tabComplete(sender, java.util.Arrays.copyOfRange(args, 1, args.length));
        }
        if (args[0].equalsIgnoreCase("dungeon") && dungeonAdmin != null) {
            return dungeonAdmin.tabComplete(sender, java.util.Arrays.copyOfRange(args, 1, args.length));
        }
        if (args[0].equalsIgnoreCase("faction") || args[0].equalsIgnoreCase("factions")) {
            return factionAdmin.tabComplete(sender, java.util.Arrays.copyOfRange(args, 1, args.length));
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("migrate")) {
            return Stream.of("mysql").filter(s -> s.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("web")) {
            return Stream.of("password", "info").filter(s -> s.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
        }
        if (args[0].equalsIgnoreCase("resourcepack") || args[0].equalsIgnoreCase("rp")) {
            if (args.length == 2) {
                return Stream.of("debug").filter(s -> s.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
            }
            if (args.length == 3 && args[1].equalsIgnoreCase("debug")) {
                String prefix = args[2].toLowerCase(Locale.ROOT);
                Stream<String> opts = Stream.of("held");
                if (itemRegistry != null) {
                    opts = Stream.concat(opts, itemRegistry.all().stream().map(CustomItemDef::id));
                }
                return opts.filter(s -> s.startsWith(prefix)).limit(50).toList();
            }
            return List.of();
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("rolesync") || args[0].equalsIgnoreCase("hammer"))) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            List<String> names = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) names.add(p.getName());
            }
            return names;
        }
        return List.of();
    }
}
