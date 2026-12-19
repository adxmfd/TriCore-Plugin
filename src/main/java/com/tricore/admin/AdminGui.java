package com.tricore.admin;

import com.tricore.faction.Faction;
import com.tricore.faction.FactionManager;
import com.tricore.gui.Items;
import com.tricore.gui.Menu;
import com.tricore.veinminer.VeinMinerManager;
import com.tricore.gui.ChatPrompt;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * An in-game admin GUI to edit (almost) every TriCore setting — booleans toggle, numbers nudge on click,
 * strings are typed via a chat prompt, and a couple of actions (give a VeinMiner pickaxe) run directly.
 * Every change writes {@code config.yml} and runs a full {@code reloadAll} so it takes effect immediately.
 *
 * <p>Discord is intentionally excluded — it stays config-file-only (tokens, channel IDs, and relay
 * routing are not GUI-friendly).
 */
public final class AdminGui {

    /** A group of settings shown as one icon on the main menu. */
    private record Category(String title, Material icon, List<Setting> settings) {}

    private static final int PAGE_SIZE = 45; // top 5 rows; bottom row is navigation
    private static final Material FILLER = Material.GRAY_STAINED_GLASS_PANE;

    private final JavaPlugin plugin;
    private final Runnable reloadAll;
    private final ChatPrompt prompt;
    private final VeinMinerManager veinMiner;
    private final FactionManager factions; // always constructed today; the null-guard below is just defensive
    private final List<Category> categories;

    public AdminGui(JavaPlugin plugin, Runnable reloadAll, ChatPrompt prompt, VeinMinerManager veinMiner,
                    FactionManager factions) {
        this.plugin = plugin;
        this.reloadAll = reloadAll;
        this.prompt = prompt;
        this.veinMiner = veinMiner;
        this.factions = factions;
        this.categories = buildCategories();
    }

    // ------------------------------------------------------------------ menus

    public void openMain(Player player) {
        Menu menu = new Menu(Component.text("TriCore Admin", NamedTextColor.AQUA), 6);
        for (int i = 0; i < categories.size(); i++) {
            Category cat = categories.get(i);
            final int index = i;
            menu.set(i, Items.of(cat.icon(),
                            Component.text(cat.title(), NamedTextColor.YELLOW),
                            Component.text(cat.settings().size() + " setting(s)", NamedTextColor.GRAY),
                            Component.text("Click to open", NamedTextColor.DARK_GRAY)),
                    e -> openCategory(player, index, 0));
        }
        // Live faction management (ender chests + members) — a dynamic tool, not a config category.
        if (factions != null) {
            menu.set(45, Items.of(Material.ENDER_CHEST,
                            Component.text("Manage Factions", NamedTextColor.GOLD),
                            Component.text("View faction ender chests", NamedTextColor.GRAY),
                            Component.text("Add / remove members", NamedTextColor.GRAY),
                            Component.text("Click to open", NamedTextColor.DARK_GRAY)),
                    e -> openFactionList(player, 0));
        }
        menu.set(49, Items.of(Material.BARRIER, Component.text("Close", NamedTextColor.RED)),
                e -> player.closeInventory());
        menu.fillEmpty(Items.of(FILLER, Component.empty()));
        menu.open(player);
    }

    // ------------------------------------------------------------------ faction management (live, not config)

    /** Paged list of every faction — click one to manage its ender chest + members. */
    private void openFactionList(Player player, int page) {
        List<Faction> all = factions.getFactions();
        int pages = Math.max(1, (all.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        page = Math.max(0, Math.min(page, pages - 1));

        Menu menu = new Menu(Component.text("TriCore · Factions", NamedTextColor.AQUA), 6);
        int start = page * PAGE_SIZE;
        for (int slot = 0; slot < PAGE_SIZE && start + slot < all.size(); slot++) {
            Faction f = all.get(start + slot);
            menu.set(slot, Items.of(Material.SHIELD,
                            Component.text(f.name(), NamedTextColor.YELLOW),
                            Component.text("Tag: ", NamedTextColor.GRAY).append(Component.text("[" + f.tag() + "]", NamedTextColor.WHITE)),
                            Component.text("Members: ", NamedTextColor.GRAY).append(Component.text(f.size() + "/" + factions.maxMembers(), NamedTextColor.WHITE)),
                            Component.text("Leader: ", NamedTextColor.GRAY).append(Component.text(nameOf(f.leader()), NamedTextColor.WHITE)),
                            Component.text("Click to manage", NamedTextColor.DARK_GRAY)),
                    e -> openFactionManage(player, f.name()));
        }
        if (all.isEmpty()) {
            menu.set(22, Items.of(Material.BARRIER, Component.text("No factions exist yet", NamedTextColor.RED)));
        }
        menu.set(45, Items.of(Material.ARROW, Component.text("Back", NamedTextColor.YELLOW)), e -> openMain(player));
        if (page > 0) {
            final int prev = page - 1;
            menu.set(48, Items.of(Material.PAPER, Component.text("Previous page", NamedTextColor.YELLOW)),
                    e -> openFactionList(player, prev));
        }
        if (page < pages - 1) {
            final int next = page + 1;
            menu.set(50, Items.of(Material.PAPER, Component.text("Next page", NamedTextColor.YELLOW)),
                    e -> openFactionList(player, next));
        }
        menu.set(49, Items.of(Material.BOOK, Component.text("Page " + (page + 1) + "/" + pages, NamedTextColor.GRAY)));
        menu.fillEmpty(Items.of(FILLER, Component.empty()));
        menu.open(player);
    }

    /** A single faction's management hub: view its ender chest, add a member, or manage members. */
    private void openFactionManage(Player player, String factionName) {
        Faction f = factions.getFaction(factionName);
        if (f == null) { // disbanded while the menu was open
            player.sendMessage(Component.text("That faction no longer exists.", NamedTextColor.RED));
            openFactionList(player, 0);
            return;
        }
        Menu menu = new Menu(Component.text("TriCore · " + f.name(), NamedTextColor.AQUA), 3);
        menu.set(4, Items.of(Material.SHIELD,
                Component.text(f.name() + " [" + f.tag() + "]", NamedTextColor.YELLOW),
                Component.text("Members: ", NamedTextColor.GRAY).append(Component.text(f.size() + "/" + factions.maxMembers(), NamedTextColor.WHITE)),
                Component.text("Leader: ", NamedTextColor.GRAY).append(Component.text(nameOf(f.leader()), NamedTextColor.WHITE))));

        menu.set(11, Items.of(Material.ENDER_CHEST,
                        Component.text("View / Edit Ender Chest", NamedTextColor.LIGHT_PURPLE),
                        Component.text("Opens this faction's shared ender", NamedTextColor.GRAY),
                        Component.text("chest — edits are saved on close.", NamedTextColor.GRAY),
                        Component.text("Click to open", NamedTextColor.DARK_GRAY)),
                e -> {
                    FactionManager.Result r = factions.adminOpenEchest(player, f.name());
                    if (r != FactionManager.Result.OK) {
                        player.sendMessage(Component.text("Could not open ender chest: " + r.name().toLowerCase(Locale.ROOT), NamedTextColor.RED));
                        openFactionManage(player, factionName);
                    }
                });

        menu.set(13, Items.of(Material.LIME_DYE,
                        Component.text("Add Player", NamedTextColor.GREEN),
                        Component.text("Force-add a player to this faction", NamedTextColor.GRAY),
                        Component.text("(bypasses invites; respects the cap).", NamedTextColor.GRAY),
                        Component.text("Click to type a player name", NamedTextColor.DARK_GRAY)),
                e -> promptAddPlayer(player, f.name()));

        menu.set(15, Items.of(Material.PLAYER_HEAD,
                        Component.text("Manage Members", NamedTextColor.YELLOW),
                        Component.text(f.size() + " member(s)", NamedTextColor.GRAY),
                        Component.text("Click to view + remove members", NamedTextColor.DARK_GRAY)),
                e -> openFactionMembers(player, f.name(), 0));

        menu.set(18, Items.of(Material.ARROW, Component.text("Back", NamedTextColor.YELLOW)), e -> openFactionList(player, 0));
        menu.fillEmpty(Items.of(FILLER, Component.empty()));
        menu.open(player);
    }

    /** Paged member list — left-click a non-leader head to force-remove them from the faction. */
    private void openFactionMembers(Player player, String factionName, int page) {
        Faction f = factions.getFaction(factionName);
        if (f == null) {
            player.sendMessage(Component.text("That faction no longer exists.", NamedTextColor.RED));
            openFactionList(player, 0);
            return;
        }
        List<UUID> members = new ArrayList<>(f.members());
        members.sort((a, b) -> {
            if (a.equals(f.leader())) return -1; // leader first
            if (b.equals(f.leader())) return 1;
            return nameOf(a).compareToIgnoreCase(nameOf(b));
        });
        int pages = Math.max(1, (members.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        page = Math.max(0, Math.min(page, pages - 1));
        final int shownPage = page;

        Menu menu = new Menu(Component.text("TriCore · " + f.name() + " members", NamedTextColor.AQUA), 6);
        int start = page * PAGE_SIZE;
        for (int slot = 0; slot < PAGE_SIZE && start + slot < members.size(); slot++) {
            UUID uuid = members.get(start + slot);
            boolean leader = uuid.equals(f.leader());
            OfflinePlayer op = Bukkit.getOfflinePlayer(uuid);
            List<Component> lore = new ArrayList<>();
            if (leader) {
                lore.add(Component.text("Leader", NamedTextColor.GOLD));
                lore.add(Component.text("Transfer or disband to remove.", NamedTextColor.DARK_GRAY));
            } else {
                lore.add(Component.text("Member", NamedTextColor.GRAY));
                lore.add(Component.text("Left-click to REMOVE from faction", NamedTextColor.RED));
            }
            menu.set(slot, Items.head(op,
                            Component.text(nameOf(uuid), leader ? NamedTextColor.GOLD : NamedTextColor.YELLOW), lore),
                    e -> {
                        if (leader) {
                            player.sendMessage(Component.text("Can't remove the leader — transfer leadership or disband first.", NamedTextColor.RED));
                            return;
                        }
                        FactionManager.Result r = factions.adminKick(f.name(), uuid);
                        if (r == FactionManager.Result.OK) {
                            player.sendMessage(Component.text("Removed " + nameOf(uuid) + " from " + f.name() + ".", NamedTextColor.GREEN));
                        } else {
                            player.sendMessage(Component.text("Couldn't remove: " + r.name().toLowerCase(Locale.ROOT), NamedTextColor.RED));
                        }
                        openFactionMembers(player, factionName, shownPage);
                    });
        }
        menu.set(45, Items.of(Material.ARROW, Component.text("Back", NamedTextColor.YELLOW)), e -> openFactionManage(player, factionName));
        if (page > 0) {
            final int prev = page - 1;
            menu.set(48, Items.of(Material.PAPER, Component.text("Previous page", NamedTextColor.YELLOW)),
                    e -> openFactionMembers(player, factionName, prev));
        }
        if (page < pages - 1) {
            final int next = page + 1;
            menu.set(50, Items.of(Material.PAPER, Component.text("Next page", NamedTextColor.YELLOW)),
                    e -> openFactionMembers(player, factionName, next));
        }
        menu.set(49, Items.of(Material.BOOK, Component.text("Page " + (page + 1) + "/" + pages, NamedTextColor.GRAY)));
        menu.fillEmpty(Items.of(FILLER, Component.empty()));
        menu.open(player);
    }

    /** Close the GUI and capture the next chat line as the player name to force-add to {@code factionName}. */
    private void promptAddPlayer(Player player, String factionName) {
        player.closeInventory();
        player.sendMessage(Component.text("Type the player name to add to " + factionName + " (or 'cancel'):", NamedTextColor.AQUA));
        prompt.await(player, input -> {
            String name = input.trim();
            // Resolve off-thread (an offline name is a synchronized SQLite read) — the callback returns on the main
            // thread, where it is safe to mutate faction state + reopen the menu.
            factions.resolvePlayerUuidAsync(name, uuid -> {
                if (uuid == null) {
                    player.sendMessage(Component.text("No known player named '" + name + "'. They must have joined the server at least once.", NamedTextColor.RED));
                    openFactionManage(player, factionName);
                    return;
                }
                FactionManager.Result r = factions.adminAdd(factionName, uuid);
                switch (r) {
                    case OK -> player.sendMessage(Component.text("Added " + nameOf(uuid) + " to " + factionName + ".", NamedTextColor.GREEN));
                    case TARGET_IN_FACTION -> player.sendMessage(Component.text(nameOf(uuid) + " is already in a faction (remove them first).", NamedTextColor.RED));
                    case FULL -> player.sendMessage(Component.text(factionName + " is full (" + factions.maxMembers() + " members).", NamedTextColor.RED));
                    case NOT_FOUND -> player.sendMessage(Component.text("That faction no longer exists.", NamedTextColor.RED));
                    default -> player.sendMessage(Component.text("Couldn't add player: " + r.name().toLowerCase(Locale.ROOT), NamedTextColor.RED));
                }
                openFactionManage(player, factionName);
            });
        });
    }

    /** A player name for a UUID (cached offline name, else a short UUID). */
    private static String nameOf(UUID uuid) {
        if (uuid == null) return "(none)";
        String name = Bukkit.getOfflinePlayer(uuid).getName();
        return name != null ? name : uuid.toString().substring(0, 8);
    }

    private void openCategory(Player player, int categoryIndex, int page) {
        Category cat = categories.get(categoryIndex);
        List<Setting> all = cat.settings();
        int pages = Math.max(1, (all.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        page = Math.max(0, Math.min(page, pages - 1));
        final int shownPage = page;

        Menu menu = new Menu(Component.text("TriCore · " + cat.title(), NamedTextColor.AQUA), 6);
        int start = page * PAGE_SIZE;
        for (int slot = 0; slot < PAGE_SIZE && start + slot < all.size(); slot++) {
            Setting s = all.get(start + slot);
            menu.set(slot, render(s), e -> edit(player, categoryIndex, shownPage, s, e.isRightClick(), e.isShiftClick()));
        }
        // Navigation row.
        menu.set(45, Items.of(Material.ARROW, Component.text("Back", NamedTextColor.YELLOW)),
                e -> openMain(player));
        if (page > 0) {
            final int prev = page - 1;
            menu.set(48, Items.of(Material.PAPER, Component.text("Previous page", NamedTextColor.YELLOW)),
                    e -> openCategory(player, categoryIndex, prev));
        }
        if (page < pages - 1) {
            final int next = page + 1;
            menu.set(50, Items.of(Material.PAPER, Component.text("Next page", NamedTextColor.YELLOW)),
                    e -> openCategory(player, categoryIndex, next));
        }
        menu.set(49, Items.of(Material.BOOK, Component.text("Page " + (page + 1) + "/" + pages, NamedTextColor.GRAY)));
        menu.fillEmpty(Items.of(FILLER, Component.empty()));
        menu.open(player);
    }

    // ------------------------------------------------------------------ rendering

    private org.bukkit.inventory.ItemStack render(Setting s) {
        FileConfiguration c = plugin.getConfig();
        return switch (s.type) {
            case TOGGLE -> {
                boolean on = c.getBoolean(s.path);
                yield Items.of(on ? Material.LIME_DYE : Material.GRAY_DYE,
                        Component.text(s.label, NamedTextColor.YELLOW),
                        Component.text("Value: ", NamedTextColor.GRAY)
                                .append(Component.text(on ? "on" : "off", on ? NamedTextColor.GREEN : NamedTextColor.RED)),
                        Component.text("Click to toggle", NamedTextColor.DARK_GRAY),
                        Component.text(s.path, NamedTextColor.DARK_GRAY));
            }
            case NUMBER -> Items.of(Material.COMPARATOR,
                    Component.text(s.label, NamedTextColor.YELLOW),
                    Component.text("Value: ", NamedTextColor.GRAY).append(
                            Component.text(numberStr(c, s), NamedTextColor.WHITE)),
                    Component.text("Left +" + stepStr(s) + " · Right -" + stepStr(s), NamedTextColor.DARK_GRAY),
                    Component.text("Shift = ×10", NamedTextColor.DARK_GRAY),
                    Component.text(s.path, NamedTextColor.DARK_GRAY));
            case TEXT -> Items.of(Material.NAME_TAG,
                    Component.text(s.label, NamedTextColor.YELLOW),
                    Component.text("Value: ", NamedTextColor.GRAY).append(
                            Component.text(shorten(c.getString(s.path, "")), NamedTextColor.WHITE)),
                    Component.text("Click to type a new value", NamedTextColor.DARK_GRAY),
                    Component.text(s.path, NamedTextColor.DARK_GRAY));
            case ACTION -> Items.of(actionIcon(s.path),
                    Component.text(s.label, NamedTextColor.GREEN),
                    Component.text("Click to run", NamedTextColor.DARK_GRAY));
        };
    }

    private static Material actionIcon(String id) {
        return switch (id) {
            case "veinminer.remove" -> Material.GRINDSTONE;
            case "veinminer.book" -> Material.ENCHANTED_BOOK;
            default -> Material.DIAMOND_PICKAXE;
        };
    }

    private String numberStr(FileConfiguration c, Setting s) {
        double v = c.getDouble(s.path);
        return s.intValued ? Long.toString(Math.round(v)) : trim(v);
    }

    private String stepStr(Setting s) {
        return s.intValued ? Long.toString(Math.round(s.step)) : trim(s.step);
    }

    // ------------------------------------------------------------------ editing

    private void edit(Player player, int categoryIndex, int page, Setting s, boolean right, boolean shift) {
        FileConfiguration c = plugin.getConfig();
        switch (s.type) {
            case TOGGLE -> {
                c.set(s.path, !c.getBoolean(s.path));
                applyAndReopen(player, categoryIndex, page);
            }
            case NUMBER -> {
                double delta = s.step * (shift ? 10 : 1) * (right ? -1 : 1);
                double v = clamp(c.getDouble(s.path) + delta, s.min, s.max);
                c.set(s.path, s.intValued ? (Object) (long) Math.round(v) : (Object) round2(v));
                applyAndReopen(player, categoryIndex, page);
            }
            case TEXT -> {
                player.closeInventory();
                player.sendMessage(Component.text("Type a new value for " + s.label
                        + " (or 'cancel'):", NamedTextColor.AQUA));
                prompt.await(player, input -> {
                    plugin.getConfig().set(s.path, input);
                    plugin.saveConfig();
                    reloadAll.run();
                    player.sendMessage(Component.text("Set " + s.label + " = " + input, NamedTextColor.GREEN));
                    openCategory(player, categoryIndex, page);
                });
            }
            case ACTION -> {
                runAction(player, s.path);
                openCategory(player, categoryIndex, page);
            }
        }
    }

    private void runAction(Player player, String id) {
        switch (id) {
            case "veinminer.give" -> {
                switch (veinMiner.applyToHeld(player)) {
                    case APPLIED -> player.sendMessage(Component.text("Applied VeinMiner to your pickaxe.",
                            NamedTextColor.GREEN));
                    case NOT_PICKAXE -> player.sendMessage(Component.text("Hold a pickaxe first.",
                            NamedTextColor.RED));
                    case UNAVAILABLE -> player.sendMessage(unavailableMessage());
                }
            }
            case "veinminer.remove" -> {
                switch (veinMiner.removeFromHeld(player)) {
                    case REMOVED -> player.sendMessage(Component.text(
                            "Removed VeinMiner from your held item.", NamedTextColor.GREEN));
                    case NOT_PRESENT -> player.sendMessage(Component.text(
                            "Your held item doesn't have VeinMiner.", NamedTextColor.RED));
                }
            }
            case "veinminer.book" -> {
                org.bukkit.inventory.ItemStack book = veinMiner.createBook();
                if (book == null) {
                    player.sendMessage(unavailableMessage());
                    return;
                }
                player.getInventory().addItem(book).values()
                        .forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
                player.sendMessage(Component.text("Gave you a VeinMiner enchanted book.",
                        NamedTextColor.GREEN));
            }
        }
    }

    private static Component unavailableMessage() {
        return Component.text(
                "The tricore:vein_miner enchantment isn't loaded yet — restart the server "
                        + "(or /minecraft:reload) to load the datapack, then try again.",
                NamedTextColor.RED);
    }

    private void applyAndReopen(Player player, int categoryIndex, int page) {
        plugin.saveConfig();
        reloadAll.run();
        openCategory(player, categoryIndex, page);
    }

    // ------------------------------------------------------------------ helpers

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static String trim(double v) {
        if (v == Math.rint(v)) return Long.toString((long) v);
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private static String shorten(String s) {
        if (s == null || s.isEmpty()) return "(empty)";
        return s.length() > 24 ? s.substring(0, 24) + "…" : s;
    }

    // ------------------------------------------------------------------ the settings catalogue

    private static List<Category> buildCategories() {
        return List.of(
                new Category("Authentication", Material.IRON_DOOR, List.of(
                        Setting.toggle("auth.enabled", "Auth enabled"),
                        Setting.intN("auth.register-timeout-seconds", "Register timeout (s)", 0, 600, 10),
                        Setting.intN("auth.login-timeout-seconds", "Login timeout (s)", 0, 600, 10),
                        Setting.intN("auth.max-login-attempts", "Max login attempts", 0, 20, 1),
                        Setting.intN("auth.attempt-window-minutes", "Attempt window (min)", 1, 120, 1),
                        Setting.intN("auth.lockout-minutes", "Lockout (min)", 1, 1440, 5),
                        Setting.toggle("auth.lockout-backoff", "Lockout backoff"),
                        Setting.intN("auth.lockout-max-minutes", "Lockout cap (min)", 1, 10080, 30),
                        Setting.intN("auth.register-cooldown-seconds", "Register cooldown (s)", 0, 600, 5),
                        Setting.intN("auth.forgot-cooldown-seconds", "Forgot cooldown (s)", 0, 3600, 30),
                        Setting.intN("auth.alt-threshold", "Alt alert threshold", 0, 20, 1),
                        Setting.toggle("auth.trusted-ip.enabled", "Trusted-IP pinning"),
                        Setting.toggle("auth.audit.enabled", "Audit log"),
                        Setting.intN("auth.session-duration-minutes", "Session duration (min)", 0, 10080, 30),
                        Setting.toggle("auth.ip-protection.enabled", "Dynamic IP protection"),
                        Setting.toggle("auth.restrictions.freeze-movement", "Restrict: freeze movement"),
                        Setting.toggle("auth.restrictions.block-chat", "Restrict: block chat"),
                        Setting.toggle("auth.restrictions.block-commands", "Restrict: block commands"),
                        Setting.toggle("auth.restrictions.block-interaction", "Restrict: block interaction"),
                        Setting.toggle("auth.restrictions.apply-blindness", "Restrict: blindness"),
                        Setting.toggle("floodgate.auto-login", "Floodgate auto-login"))),

                new Category("Teleportation", Material.ENDER_PEARL, List.of(
                        Setting.intN("homes.default-max-homes", "Default max homes", 0, 100, 1),
                        Setting.intN("teleport.warmup-seconds", "Teleport warm-up (s)", 0, 60, 1),
                        Setting.toggle("teleport.cancel-on-move", "Cancel warm-up on move"),
                        Setting.toggle("teleport.cancel-on-damage", "Cancel warm-up on damage"),
                        Setting.intN("teleport.cooldown-seconds", "Teleport cooldown (s)", 0, 600, 5),
                        Setting.toggle("teleport.play-sound", "Teleport sound"),
                        Setting.text("teleport.sound", "Teleport sound key"),
                        Setting.intN("tpa.request-timeout-seconds", "TPA request timeout (s)", 0, 600, 10),
                        Setting.intN("tpa.request-cooldown-seconds", "TPA cooldown (s)", 0, 300, 5),
                        Setting.toggle("tpa.allow-cross-world", "TPA cross-world"),
                        Setting.text("rtp.world", "RTP world (blank = current)"),
                        Setting.intN("rtp.min-radius", "RTP min radius", 0, 100000, 100),
                        Setting.intN("rtp.max-radius", "RTP max radius", 1, 1000000, 100),
                        Setting.intN("rtp.center-x", "RTP center X", -1000000, 1000000, 100),
                        Setting.intN("rtp.center-z", "RTP center Z", -1000000, 1000000, 100),
                        Setting.intN("rtp.max-attempts", "RTP max attempts", 1, 200, 5))),

                new Category("Trade", Material.CHEST, List.of(
                        Setting.intN("trade.request-timeout-seconds", "Trade request timeout (s)", 0, 600, 10),
                        Setting.intN("trade.request-cooldown-seconds", "Trade cooldown (s)", 0, 300, 5),
                        Setting.toggle("trade.region.require", "Require WorldGuard region"),
                        Setting.text("trade.region.id", "Trade region id"),
                        Setting.toggle("trade.region.allow-if-wg-missing", "Allow if WG missing"))),

                new Category("Chat & Tab", Material.NAME_TAG, List.of(
                        Setting.toggle("chat.enabled", "Chat formatting"),
                        Setting.text("chat.format", "Chat format"),
                        Setting.text("chat.default-color", "Default name colour"),
                        Setting.toggle("chat.free-color", "Free colour choice"),
                        Setting.text("chat.tab-format", "Tab name format"),
                        Setting.toggle("tab.enabled", "Tab list"),
                        Setting.intN("tab.refresh-seconds", "Tab refresh (s)", 1, 60, 1))),

                new Category("Factions", Material.SHIELD, List.of(
                        Setting.intN("factions.max-members", "Max members", 1, 100, 1),
                        Setting.intN("factions.echest-rows", "Ender chest rows", 1, 6, 1),
                        Setting.text("factions.chat-format", "Faction chat format"),
                        Setting.toggle("factions.free-color", "Free tag colour"))),

                new Category("AFK & Vanish", Material.CLOCK, List.of(
                        Setting.toggle("afk.enabled", "AFK enabled"),
                        Setting.intN("afk.auto-afk-seconds", "Auto-AFK (s, 0=off)", 0, 3600, 30),
                        Setting.intN("afk.idle-kick-seconds", "Idle kick (s, 0=off)", 0, 7200, 30),
                        Setting.intN("afk.check-seconds", "AFK scan (s)", 1, 60, 1),
                        Setting.toggle("afk.broadcast", "AFK broadcast"),
                        Setting.text("afk.tab-marker", "AFK tab marker"),
                        Setting.toggle("vanish.fake-messages", "Vanish fake join/leave"),
                        Setting.toggle("vanish.night-vision", "Vanish night vision"),
                        Setting.toggle("vanish.invulnerable", "Vanish invulnerable"),
                        Setting.toggle("vanish.allow-flight", "Vanish flight"),
                        Setting.toggle("vanish.no-pickup", "Vanish no pickup"),
                        Setting.toggle("vanish.no-mob-target", "Vanish no mob target"))),

                new Category("Watchdog anti-cheat", Material.IRON_SWORD, List.of(
                        Setting.toggle("watchdog.enabled", "Watchdog enabled"),
                        Setting.toggle("watchdog.enable-auto-ban", "AUTO-BAN (careful!)"),
                        Setting.toggle("watchdog.broadcast-removals", "Broadcast removals"),
                        Setting.doubleN("watchdog.min-tps", "Min TPS for movement checks", 0, 20, 0.5),
                        Setting.intN("watchdog.grace-millis", "Grace after tp/knockback (ms)", 0, 10000, 250),
                        Setting.text("watchdog.ban-command", "Ban command"),
                        Setting.doubleN("watchdog.vl-decay.amount", "VL decay amount", 0, 100, 1),
                        Setting.intN("watchdog.vl-decay.every-seconds", "VL decay every (s)", 0, 600, 5),
                        Setting.toggle("watchdog.checks.reach.enabled", "Reach check"),
                        Setting.doubleN("watchdog.checks.reach.max-distance", "Reach max distance", 3, 8, 0.1),
                        Setting.intN("watchdog.checks.reach.kick-vl", "Reach kick VL", 0, 200, 1),
                        Setting.toggle("watchdog.checks.killaura.enabled", "KillAura check"),
                        Setting.doubleN("watchdog.checks.killaura.max-angle", "KillAura max angle", 30, 180, 5),
                        Setting.intN("watchdog.checks.killaura.multi-target-millis", "KillAura multi-hit (ms)", 0, 500, 10),
                        Setting.intN("watchdog.checks.killaura.kick-vl", "KillAura kick VL", 0, 200, 1),
                        Setting.toggle("watchdog.checks.autoclick.enabled", "AutoClicker check"),
                        Setting.intN("watchdog.checks.autoclick.max-cps", "AutoClicker max CPS", 8, 60, 1),
                        Setting.intN("watchdog.checks.autoclick.kick-vl", "AutoClicker kick VL", 0, 200, 1),
                        Setting.toggle("watchdog.checks.fly.enabled", "Fly check"),
                        Setting.intN("watchdog.checks.fly.airborne-millis", "Fly airborne (ms)", 500, 10000, 250),
                        Setting.intN("watchdog.checks.fly.kick-vl", "Fly kick VL", 0, 200, 1),
                        Setting.toggle("watchdog.checks.speed.enabled", "Speed check"),
                        Setting.doubleN("watchdog.checks.speed.max-blocks-per-second", "Speed max b/s", 6, 40, 0.5),
                        Setting.intN("watchdog.checks.speed.kick-vl", "Speed kick VL", 0, 200, 1),
                        Setting.toggle("watchdog.checks.nuker.enabled", "Nuker check"),
                        Setting.intN("watchdog.checks.nuker.max-blocks-per-tick", "Nuker max blocks/tick", 1, 64, 1),
                        Setting.intN("watchdog.checks.nuker.kick-vl", "Nuker kick VL", 0, 200, 1),
                        Setting.toggle("watchdog.stats-broadcast.enabled", "Stats broadcast"),
                        Setting.intN("watchdog.stats-broadcast.interval-minutes", "Stats interval (min)", 1, 1440, 5),
                        Setting.intN("watchdog.stats-broadcast.window-hours", "Stats window (h)", 1, 168, 1))),

                new Category("X-ray & Ban hammer", Material.DIAMOND_ORE, List.of(
                        Setting.toggle("xray.enabled", "X-ray alerts"),
                        Setting.intN("xray.time-limit-seconds", "X-ray window (s)", 0, 3600, 30),
                        Setting.toggle("ban-announce.enabled", "Ban hammer enabled"),
                        Setting.toggle("ban-announce.broadcast", "Ban hammer broadcast"),
                        Setting.toggle("ban-announce.play-sound", "Ban hammer sound"),
                        Setting.text("ban-announce.sound", "Ban hammer sound key"))),

                new Category("VeinMiner", Material.DIAMOND_PICKAXE, List.of(
                        Setting.toggle("veinminer.enabled", "VeinMiner enabled"),
                        Setting.toggle("veinminer.vein.enabled", "Vein mode (ores)"),
                        Setting.intN("veinminer.vein.max-blocks", "Vein max blocks", 1, 4096, 16),
                        Setting.toggle("veinminer.area.enabled", "Area mode (3x3)"),
                        Setting.intN("veinminer.area.size", "Area size (odd)", 1, 9, 2),
                        Setting.toggle("veinminer.tool-appropriate-only", "Tool-appropriate only"),
                        Setting.toggle("veinminer.require-sneak", "Require sneak"),
                        Setting.toggle("veinminer.ignore-creative", "Ignore creative"),
                        Setting.toggle("veinminer.allow-toggle", "Shift-right-click toggle"),
                        Setting.toggle("veinminer.loot.enabled", "Book in chest loot"),
                        Setting.doubleN("veinminer.loot.chance", "Loot chance (0-1)", 0, 1, 0.01),
                        Setting.toggle("veinminer.loot.overworld-only", "Loot: overworld only"),
                        Setting.toggle("veinminer.enchanting-table.enabled", "Roll from enchant table"),
                        Setting.doubleN("veinminer.enchanting-table.chance", "Enchant-table chance (0-1)", 0, 1, 0.01),
                        Setting.action("veinminer.give", "Give VeinMiner to held pickaxe"),
                        Setting.action("veinminer.book", "Give a VeinMiner enchanted book"),
                        Setting.action("veinminer.remove", "Remove VeinMiner from held item"))),

                new Category("Web & Sync", Material.REDSTONE_LAMP, List.of(
                        Setting.toggle("web.enabled", "Web dashboard"),
                        Setting.text("web.bind-address", "Web bind address"),
                        Setting.intN("web.port", "Web port", 1, 65535, 1),
                        Setting.text("web.username", "Web username"),
                        Setting.intN("web.session-minutes", "Web session (min)", 1, 1440, 15),
                        Setting.toggle("sync.enabled", "Cross-server sync"))),

                new Category("Health Indicator", Material.RED_DYE, List.of(
                        Setting.toggle("health-indicator.enabled", "Health indicator enabled"),
                        Setting.toggle("health-indicator.action-bar", "Show in action bar"),
                        Setting.toggle("health-indicator.overhead", "Show overhead nameplate"),
                        Setting.intN("health-indicator.overhead-seconds", "Overhead duration (s)", 1, 60, 1),
                        Setting.toggle("health-indicator.include-players", "Include players"))));
    }
}
