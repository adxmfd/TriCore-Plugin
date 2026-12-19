package com.tricore.faction.gui;

import com.tricore.config.Messages;
import com.tricore.faction.Faction;
import com.tricore.faction.FactionManager;
import com.tricore.faction.Perm;
import com.tricore.faction.Relation;
import com.tricore.faction.Role;
import com.tricore.gui.ChatPrompt;
import com.tricore.gui.Items;
import com.tricore.gui.Menu;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static com.tricore.config.Messages.ph;

/**
 * All the in-game faction menus: a player dashboard (create / edit tag & colour / invite / members /
 * relations / disband), an admin browser + editor (same actions, bypassing leadership), a colour
 * picker, a member manager, and a relations editor. Free-text values (name, 1-6 char tag, {@code #hex}
 * colour) are gathered via {@link ChatPrompt}; everything else is point-and-click.
 */
public final class FactionGui {

    private final JavaPlugin plugin;
    private final FactionManager factions;
    private final ChatPrompt prompt;
    private final Messages messages;

    public FactionGui(JavaPlugin plugin, FactionManager factions, ChatPrompt prompt, Messages messages) {
        this.plugin = plugin;
        this.factions = factions;
        this.prompt = prompt;
        this.messages = messages;
    }

    // ================================================================= player entry

    /** Opens the player's faction dashboard, or the create/browse landing if they have no faction. */
    public void open(Player player) {
        Faction f = factions.getFactionOf(player.getUniqueId());
        if (f == null) openLanding(player);
        else openHome(player, f);
    }

    private void openLanding(Player player) {
        Menu menu = new Menu(Component.text("Factions", NamedTextColor.DARK_AQUA), 3);
        menu.set(11, Items.of(Material.NETHER_STAR,
                        Component.text("Create a Faction", NamedTextColor.GREEN),
                        Component.text("Start your own faction with a", NamedTextColor.GRAY),
                        Component.text("name and a 1-6 character tag.", NamedTextColor.GRAY)),
                e -> promptCreate(player));
        menu.set(15, Items.of(Material.BOOK,
                        Component.text("Browse Factions", NamedTextColor.AQUA),
                        Component.text("See every faction on the server.", NamedTextColor.GRAY)),
                e -> later(() -> openBrowse(player)));
        menu.set(22, closeButton(), e -> player.closeInventory());
        menu.fillEmpty(filler());
        menu.open(player);
    }

    // ================================================================= player dashboard

    private void openHome(Player player, Faction f) {
        boolean leader = player.getUniqueId().equals(f.leader());
        Menu menu = new Menu(Component.text("[" + f.tag() + "] " + f.name(), factions.color(f.color())), 5);
        menu.set(4, infoItem(f));

        if (leader) {
            menu.set(19, Items.of(Material.NAME_TAG,
                            Component.text("Set Tag", NamedTextColor.YELLOW),
                            Component.text("Current: ", NamedTextColor.GRAY)
                                    .append(Component.text("[" + f.tag() + "]", factions.color(f.color()))),
                            Component.text("Click to type a new 1-6 character tag.", NamedTextColor.DARK_GRAY)),
                    e -> promptTag(player, f.name(), false));
            menu.set(21, Items.of(coloredWool(f.color()),
                            Component.text("Set Colour", NamedTextColor.YELLOW),
                            Component.text("Current: ", NamedTextColor.GRAY)
                                    .append(Component.text(f.color(), factions.color(f.color())))),
                    e -> later(() -> openColorPicker(player, f.name(), false)));
            menu.set(11, styleButton("Bold", f.bold()),
                    e -> { factions.toggleBold(player.getUniqueId()); later(() -> open(player)); });
            menu.set(13, styleButton("Italic", f.italic()),
                    e -> { factions.toggleItalic(player.getUniqueId()); later(() -> open(player)); });
            menu.set(15, Items.of(Material.WRITABLE_BOOK,
                            Component.text("Roles", NamedTextColor.YELLOW),
                            Component.text("Create roles and set members' permissions.", NamedTextColor.GRAY)),
                    e -> later(() -> openRoles(player)));
            menu.set(23, Items.of(Material.PLAYER_HEAD,
                            Component.text("Invite Player", NamedTextColor.YELLOW),
                            Component.text("Click to type a player's name.", NamedTextColor.DARK_GRAY)),
                    e -> promptInvite(player));
            menu.set(25, Items.of(Material.CHEST,
                            Component.text("Members", NamedTextColor.YELLOW),
                            Component.text(f.size() + " / " + factions.maxMembers(), NamedTextColor.GRAY),
                            Component.text("Kick or promote members.", NamedTextColor.DARK_GRAY)),
                    e -> later(() -> openMembers(player, f.name(), false)));
            menu.set(28, Items.of(Material.ENDER_CHEST,
                            Component.text("Faction Ender Chest", NamedTextColor.LIGHT_PURPLE),
                            Component.text("A shared chest every member can use.", NamedTextColor.GRAY)),
                    e -> later(() -> factions.openEchest(player)));
            menu.set(30, Items.of(Material.WHITE_BANNER,
                            Component.text("Relations", NamedTextColor.YELLOW),
                            Component.text("Set allies and enemies.", NamedTextColor.GRAY)),
                    e -> later(() -> openRelations(player, f.name(), false)));
            menu.set(32, Items.of(Material.BARRIER,
                            Component.text("Disband Faction", NamedTextColor.RED),
                            Component.text("Permanently delete this faction.", NamedTextColor.GRAY)),
                    e -> later(() -> openConfirm(player,
                            Component.text("Disband " + f.name() + "?", NamedTextColor.RED),
                            () -> {
                                FactionManager.Result r = factions.disband(player.getUniqueId());
                                feedback(player, r, "faction.disbanded");
                                later(() -> open(player));
                            },
                            () -> later(() -> open(player)))));
        } else {
            menu.set(21, Items.of(Material.CHEST,
                            Component.text("Members", NamedTextColor.YELLOW),
                            Component.text(f.size() + " / " + factions.maxMembers(), NamedTextColor.GRAY)),
                    e -> later(() -> openMembers(player, f.name(), false)));
            menu.set(25, Items.of(Material.ENDER_CHEST,
                            Component.text("Faction Ender Chest", NamedTextColor.LIGHT_PURPLE),
                            Component.text("A shared chest every member can use.", NamedTextColor.GRAY)),
                    e -> later(() -> factions.openEchest(player)));
            menu.set(23, Items.of(Material.OAK_DOOR,
                            Component.text("Leave Faction", NamedTextColor.RED),
                            Component.text("Leave " + f.name() + ".", NamedTextColor.GRAY)),
                    e -> later(() -> openConfirm(player,
                            Component.text("Leave " + f.name() + "?", NamedTextColor.RED),
                            () -> {
                                FactionManager.Result r = factions.leave(player.getUniqueId());
                                feedback(player, r, "faction.left");
                                later(() -> open(player));
                            },
                            () -> later(() -> open(player)))));
        }
        menu.set(40, closeButton(), e -> player.closeInventory());
        menu.fillEmpty(filler());
        menu.open(player);
    }

    // ================================================================= colour picker

    private void openColorPicker(Player player, String factionName, boolean admin) {
        // 6 rows: swatches fill slots 0-44, the whole bottom row (45-53) is reserved for navigation so a
        // large configured palette can never overwrite the Back / Custom buttons.
        Menu menu = new Menu(Component.text("Faction Colour", NamedTextColor.DARK_AQUA), 6);
        int slot = 0;
        for (String color : factions.paletteColors()) {
            if (slot >= 45) break;
            TextColor tc = factions.color(color);
            menu.set(slot++, Items.of(coloredWool(color),
                            Component.text(color, tc),
                            Component.text("Click to use this colour.", NamedTextColor.DARK_GRAY)),
                    e -> applyColor(player, factionName, color, admin));
        }
        if (factions.freeColor()) {
            menu.set(49, Items.of(Material.WRITABLE_BOOK,
                            Component.text("Custom Colour", NamedTextColor.LIGHT_PURPLE),
                            Component.text("Type any colour name or", NamedTextColor.GRAY),
                            Component.text("#hex code (e.g. #ff8800).", NamedTextColor.GRAY)),
                    e -> promptColor(player, factionName, admin));
        }
        menu.set(45, backButton(), e -> later(() -> back(player, factionName, admin)));
        menu.fillEmpty(filler());
        menu.open(player);
    }

    private void applyColor(Player player, String factionName, String color, boolean admin) {
        FactionManager.Result r = admin
                ? factions.adminSetColor(factionName, color)
                : factions.setColor(player.getUniqueId(), color);
        feedback(player, r, "faction.color-set", ph("color", color));
        later(() -> back(player, factionName, admin));
    }

    // ================================================================= members

    private void openMembers(Player player, String factionName, boolean admin) {
        Faction f = factions.getFaction(factionName);
        if (f == null) {
            messages.send(player, "faction.not-found", ph("faction", factionName));
            return;
        }
        boolean canManage = admin || player.getUniqueId().equals(f.leader());
        Menu menu = new Menu(Component.text("Members — " + f.name(), NamedTextColor.DARK_AQUA), 6);
        int slot = 0;
        for (UUID member : new ArrayList<>(f.members())) {
            if (slot >= 45) break; // last row reserved for nav
            boolean isLeader = member.equals(f.leader());
            OfflinePlayer off = Bukkit.getOfflinePlayer(member);
            List<Component> lore = new ArrayList<>();
            lore.add(isLeader ? Component.text("Leader", NamedTextColor.GOLD)
                              : Component.text("Member", NamedTextColor.GRAY));
            boolean manage = canManage && !isLeader;
            if (manage) {
                lore.add(Component.text("Click to manage.", NamedTextColor.DARK_GRAY));
            }
            menu.set(slot++, Items.head(off,
                            Component.text(nameOf(member), isLeader ? NamedTextColor.GOLD : NamedTextColor.WHITE), lore),
                    manage ? e -> later(() -> openMemberActions(player, factionName, member, admin)) : null);
        }
        menu.set(49, backButton(), e -> later(() -> back(player, factionName, admin)));
        menu.fillEmpty(filler());
        menu.open(player);
    }

    private void openMemberActions(Player player, String factionName, UUID member, boolean admin) {
        String name = nameOf(member);
        Menu menu = new Menu(Component.text("Manage " + name, NamedTextColor.DARK_AQUA), 3);
        menu.set(11, Items.of(Material.GOLDEN_HELMET,
                        Component.text("Promote to Leader", NamedTextColor.GOLD),
                        Component.text("Hand leadership to " + name + ".", NamedTextColor.GRAY)),
                e -> later(() -> openConfirm(player,
                        Component.text("Make " + name + " leader?", NamedTextColor.GOLD),
                        () -> {
                            FactionManager.Result r = admin
                                    ? factions.adminTransfer(factionName, member)
                                    : factions.transfer(player.getUniqueId(), member);
                            feedback(player, r, "faction.transferred", ph("player", name));
                            later(() -> openMembers(player, factionName, admin));
                        },
                        () -> later(() -> openMemberActions(player, factionName, member, admin)))));
        menu.set(15, Items.of(Material.IRON_AXE,
                        Component.text("Kick", NamedTextColor.RED),
                        Component.text("Remove " + name + " from the faction.", NamedTextColor.GRAY)),
                e -> later(() -> openConfirm(player,
                        Component.text("Kick " + name + "?", NamedTextColor.RED),
                        () -> {
                            FactionManager.Result r = admin
                                    ? factions.adminKick(factionName, member)
                                    : factions.kick(player.getUniqueId(), member);
                            feedback(player, r, "faction.kicked", ph("player", name));
                            later(() -> openMembers(player, factionName, admin));
                        },
                        () -> later(() -> openMemberActions(player, factionName, member, admin)))));
        if (!admin) {
            menu.set(13, Items.of(Material.WRITABLE_BOOK,
                            Component.text("Set Role", NamedTextColor.YELLOW),
                            Component.text("Assign " + name + " a faction role.", NamedTextColor.GRAY)),
                    e -> later(() -> openRolePicker(player, factionName, member)));
        }
        menu.set(22, backButton(), e -> later(() -> openMembers(player, factionName, admin)));
        menu.fillEmpty(filler());
        menu.open(player);
    }

    // ================================================================= relations

    private void openRelations(Player player, String factionName, boolean admin) {
        Faction f = factions.getFaction(factionName);
        if (f == null) {
            messages.send(player, "faction.not-found", ph("faction", factionName));
            return;
        }
        Menu menu = new Menu(Component.text("Relations — " + f.name(), NamedTextColor.DARK_AQUA), 6);
        int slot = 0;
        for (Faction other : factions.getFactions()) {
            if (other.key().equals(f.key())) continue;
            if (slot >= 45) break;
            Relation rel = f.relationTo(other.name());
            Material wool = switch (rel) {
                case ALLY -> Material.LIME_WOOL;
                case RIVAL -> Material.RED_WOOL;
                case NEUTRAL -> Material.LIGHT_GRAY_WOOL;
            };
            menu.set(slot++, Items.of(wool,
                            Component.text("[" + other.tag() + "] " + other.name(), factions.color(other.color())),
                            Component.text("Relation: ", NamedTextColor.GRAY).append(relationLabel(rel)),
                            Component.empty(),
                            Component.text("Left-click: ", NamedTextColor.DARK_GRAY).append(Component.text("Ally", NamedTextColor.GREEN)),
                            Component.text("Right-click: ", NamedTextColor.DARK_GRAY).append(Component.text("Rival", NamedTextColor.RED)),
                            Component.text("Shift-click: ", NamedTextColor.DARK_GRAY).append(Component.text("Neutral", NamedTextColor.GRAY))),
                    e -> {
                        Relation chosen = e.isShiftClick() ? Relation.NEUTRAL
                                : e.isRightClick() ? Relation.RIVAL : Relation.ALLY;
                        FactionManager.Result r = admin
                                ? factions.adminSetRelation(factionName, other.name(), chosen)
                                : factions.setRelation(player.getUniqueId(), other.name(), chosen);
                        feedback(player, r, "faction.relation-set",
                                ph("faction", other.name()), ph("relation", chosen.name().toLowerCase(Locale.ROOT)));
                        later(() -> openRelations(player, factionName, admin));
                    });
        }
        menu.set(49, backButton(), e -> later(() -> back(player, factionName, admin)));
        menu.fillEmpty(filler());
        menu.open(player);
    }

    // ================================================================= roles

    /** Opens the roles menu for the player's own faction (view for members, editable with MANAGE_ROLES). */
    public void openRoles(Player player) {
        Faction f = factions.getFactionOf(player.getUniqueId());
        if (f == null) {
            messages.send(player, "faction.not-in");
            return;
        }
        boolean canManage = factions.has(player.getUniqueId(), Perm.MANAGE_ROLES);
        Menu menu = new Menu(Component.text("Roles — " + f.name(), NamedTextColor.DARK_AQUA), 6);
        int slot = 0;
        List<Role> roles = new ArrayList<>(f.roles().values());
        roles.sort((a, b) -> Integer.compare(b.rank(), a.rank()));
        for (Role role : roles) {
            if (slot >= 45) break;
            boolean isMember = role.name().equalsIgnoreCase("member");
            List<Component> lore = new ArrayList<>();
            lore.add(Component.text("Rank: ", NamedTextColor.GRAY).append(Component.text(role.rank(), NamedTextColor.WHITE)));
            lore.add(Component.text("Perms: " + permList(role), NamedTextColor.DARK_GRAY));
            if (canManage && !isMember) {
                lore.add(Component.empty());
                lore.add(Component.text("Left-click: ", NamedTextColor.DARK_GRAY).append(Component.text("edit permissions", NamedTextColor.YELLOW)));
                lore.add(Component.text("Shift-click: ", NamedTextColor.DARK_GRAY).append(Component.text("delete role", NamedTextColor.RED)));
            }
            menu.set(slot++, Items.of(isMember ? Material.LEATHER_CHESTPLATE : Material.IRON_CHESTPLATE,
                            Component.text(role.name(), isMember ? NamedTextColor.GRAY : NamedTextColor.WHITE), lore),
                    (canManage && !isMember) ? e -> {
                        if (e.isShiftClick()) {
                            later(() -> openConfirm(player, Component.text("Delete role " + role.name() + "?", NamedTextColor.RED),
                                    () -> {
                                        feedback(player, factions.roleDelete(player.getUniqueId(), role.name()),
                                                "faction.role-deleted", ph("role", role.name()));
                                        later(() -> openRoles(player));
                                    },
                                    () -> later(() -> openRoles(player))));
                        } else {
                            later(() -> openRolePerms(player, role.name()));
                        }
                    } : null);
        }
        if (canManage) {
            menu.set(48, Items.of(Material.NETHER_STAR,
                            Component.text("Create Role", NamedTextColor.GREEN),
                            Component.text("Type a name and rank in chat.", NamedTextColor.GRAY)),
                    e -> promptCreateRole(player));
        }
        menu.set(49, backButton(), e -> later(() -> open(player)));
        menu.fillEmpty(filler());
        menu.open(player);
    }

    private void openRolePerms(Player player, String roleName) {
        Faction f = factions.getFactionOf(player.getUniqueId());
        if (f == null) {
            messages.send(player, "faction.not-in");
            return;
        }
        Role role = f.roles().get(roleName.toLowerCase(Locale.ROOT));
        if (role == null) {
            messages.send(player, "faction.role-not-found");
            later(() -> openRoles(player));
            return;
        }
        Menu menu = new Menu(Component.text("Perms — " + role.name(), NamedTextColor.DARK_AQUA), 6);
        int slot = 0;
        for (Perm p : Perm.values()) {
            boolean on = role.has(p);
            menu.set(slot++, Items.of(on ? Material.LIME_WOOL : Material.GRAY_WOOL,
                            Component.text(p.name().toLowerCase(Locale.ROOT), on ? NamedTextColor.GREEN : NamedTextColor.GRAY),
                            Component.text(on ? "Enabled — click to disable" : "Disabled — click to enable", NamedTextColor.DARK_GRAY)),
                    e -> {
                        factions.rolePerm(player.getUniqueId(), role.name(), p, !on);
                        later(() -> openRolePerms(player, roleName));
                    });
        }
        menu.set(49, backButton(), e -> later(() -> openRoles(player)));
        menu.fillEmpty(filler());
        menu.open(player);
    }

    private void openRolePicker(Player player, String factionName, UUID member) {
        Faction f = factions.getFaction(factionName);
        if (f == null) {
            messages.send(player, "faction.not-found", ph("faction", factionName));
            return;
        }
        String name = nameOf(member);
        Menu menu = new Menu(Component.text("Role for " + name, NamedTextColor.DARK_AQUA), 6);
        int slot = 0;
        List<Role> roles = new ArrayList<>(f.roles().values());
        roles.sort((a, b) -> Integer.compare(b.rank(), a.rank()));
        for (Role role : roles) {
            if (slot >= 45) break;
            menu.set(slot++, Items.of(Material.IRON_CHESTPLATE,
                            Component.text(role.name(), NamedTextColor.WHITE),
                            Component.text("Rank: ", NamedTextColor.GRAY).append(Component.text(role.rank(), NamedTextColor.WHITE))),
                    e -> {
                        feedback(player, factions.setRole(player.getUniqueId(), member, role.name()),
                                "faction.role-assigned", ph("player", name), ph("role", role.name()));
                        later(() -> openMembers(player, factionName, false));
                    });
        }
        menu.set(49, backButton(), e -> later(() -> openMemberActions(player, factionName, member, false)));
        menu.fillEmpty(filler());
        menu.open(player);
    }

    private void promptCreateRole(Player player) {
        player.closeInventory();
        messages.send(player, "faction.prompt-role-create");
        prompt.await(player, input -> {
            String[] parts = input.trim().split("\\s+");
            if (parts.length < 2) {
                messages.send(player, "faction.usage-role");
                later(() -> openRoles(player));
                return;
            }
            int rank;
            try {
                rank = Integer.parseInt(parts[1]);
            } catch (NumberFormatException e) {
                messages.send(player, "faction.invalid-rank");
                later(() -> openRoles(player));
                return;
            }
            feedback(player, factions.roleCreate(player.getUniqueId(), parts[0], rank),
                    "faction.role-created", ph("role", parts[0]), ph("rank", parts[1]));
            later(() -> openRoles(player));
        });
    }

    private String permList(Role role) {
        if (role.perms().isEmpty()) return "none";
        List<String> names = new ArrayList<>();
        for (Perm p : role.perms()) names.add(p.name().toLowerCase(Locale.ROOT));
        return String.join(", ", names);
    }

    private org.bukkit.inventory.ItemStack styleButton(String label, boolean on) {
        return Items.of(on ? Material.LIME_DYE : Material.GRAY_DYE,
                Component.text(label + ": " + (on ? "ON" : "OFF"), on ? NamedTextColor.GREEN : NamedTextColor.GRAY),
                Component.text("Toggle " + label.toLowerCase(Locale.ROOT) + " on the faction tag.", NamedTextColor.DARK_GRAY));
    }

    // ================================================================= admin browser + editor

    /** Admin entry point: browse every faction, click one to edit it (bypasses leadership). */
    public void openAdmin(Player player) {
        Menu menu = new Menu(Component.text("Admin — Factions", NamedTextColor.RED), 6);
        int slot = 0;
        List<Faction> all = factions.getFactions();
        for (Faction f : all) {
            if (slot >= 45) break;
            menu.set(slot++, infoItem(f), e -> later(() -> openAdminEdit(player, f.name())));
        }
        if (all.isEmpty()) {
            menu.set(22, Items.of(Material.BARRIER, Component.text("No factions yet", NamedTextColor.GRAY)));
        }
        menu.set(49, closeButton(), e -> player.closeInventory());
        menu.fillEmpty(filler());
        menu.open(player);
    }

    private void openAdminEdit(Player player, String factionName) {
        Faction f = factions.getFaction(factionName);
        if (f == null) {
            messages.send(player, "faction.not-found", ph("faction", factionName));
            later(() -> openAdmin(player));
            return;
        }
        Menu menu = new Menu(Component.text("Admin — [" + f.tag() + "] " + f.name(), NamedTextColor.RED), 5);
        menu.set(4, infoItem(f));
        menu.set(19, Items.of(Material.NAME_TAG, Component.text("Set Tag", NamedTextColor.YELLOW)),
                e -> promptTag(player, f.name(), true));
        menu.set(21, Items.of(coloredWool(f.color()), Component.text("Set Colour", NamedTextColor.YELLOW)),
                e -> later(() -> openColorPicker(player, f.name(), true)));
        menu.set(23, Items.of(Material.CHEST, Component.text("Members", NamedTextColor.YELLOW),
                        Component.text(f.size() + " / " + factions.maxMembers(), NamedTextColor.GRAY)),
                e -> later(() -> openMembers(player, f.name(), true)));
        menu.set(25, Items.of(Material.WHITE_BANNER, Component.text("Relations", NamedTextColor.YELLOW)),
                e -> later(() -> openRelations(player, f.name(), true)));
        menu.set(31, Items.of(Material.BARRIER, Component.text("Disband Faction", NamedTextColor.RED),
                        Component.text("Permanently delete this faction.", NamedTextColor.GRAY)),
                e -> later(() -> openConfirm(player,
                        Component.text("Disband " + f.name() + "?", NamedTextColor.RED),
                        () -> {
                            FactionManager.Result r = factions.adminDisband(f.name());
                            feedback(player, r, "faction.disbanded");
                            later(() -> openAdmin(player));
                        },
                        () -> later(() -> openAdminEdit(player, factionName)))));
        menu.set(40, backButton(), e -> later(() -> openAdmin(player)));
        menu.fillEmpty(filler());
        menu.open(player);
    }

    // ================================================================= read-only browse

    private void openBrowse(Player player) {
        Menu menu = new Menu(Component.text("All Factions", NamedTextColor.AQUA), 6);
        int slot = 0;
        List<Faction> all = factions.getFactions();
        for (Faction f : all) {
            if (slot >= 45) break;
            menu.set(slot++, infoItem(f));
        }
        if (all.isEmpty()) {
            menu.set(22, Items.of(Material.BARRIER, Component.text("No factions yet", NamedTextColor.GRAY)));
        }
        menu.set(49, backButton(), e -> later(() -> open(player)));
        menu.fillEmpty(filler());
        menu.open(player);
    }

    // ================================================================= confirm dialog

    private void openConfirm(Player player, Component title, Runnable onConfirm, Runnable onCancel) {
        Menu menu = new Menu(title, 3);
        menu.set(11, Items.of(Material.LIME_WOOL, Component.text("Confirm", NamedTextColor.GREEN)),
                e -> onConfirm.run());
        menu.set(15, Items.of(Material.RED_WOOL, Component.text("Cancel", NamedTextColor.RED)),
                e -> onCancel.run());
        menu.fillEmpty(filler());
        menu.open(player);
    }

    // ================================================================= chat prompts

    private void promptCreate(Player player) {
        player.closeInventory();
        messages.send(player, "faction.prompt-create");
        // Single line ("<name> <tag>") avoids a chained-prompt race where the second prompt isn't yet
        // armed when the player types quickly and the tag leaks into public chat.
        prompt.await(player, input -> {
            String[] parts = input.trim().split("\\s+");
            if (parts.length < 2) {
                messages.send(player, "faction.usage-create");
                later(() -> open(player));
                return;
            }
            String name = parts[0];
            String tag = parts[1];
            FactionManager.Result r = factions.create(player.getUniqueId(), name, tag);
            feedback(player, r, "faction.created", ph("faction", name), ph("tag", tag));
            if (r == FactionManager.Result.OK) later(() -> open(player));
        });
    }

    private void promptTag(Player player, String factionName, boolean admin) {
        player.closeInventory();
        messages.send(player, "faction.prompt-tag");
        prompt.await(player, tag -> {
            FactionManager.Result r = admin
                    ? factions.adminSetTag(factionName, tag)
                    : factions.setTag(player.getUniqueId(), tag);
            feedback(player, r, "faction.tag-set", ph("tag", tag));
            later(() -> back(player, factionName, admin));
        });
    }

    private void promptColor(Player player, String factionName, boolean admin) {
        player.closeInventory();
        messages.send(player, "faction.prompt-color");
        prompt.await(player, color -> applyColor(player, factionName, color.toLowerCase(Locale.ROOT), admin));
    }

    private void promptInvite(Player player) {
        player.closeInventory();
        messages.send(player, "faction.prompt-invite");
        prompt.await(player, input -> {
            Player target = Bukkit.getPlayerExact(input);
            if (target == null) {
                messages.send(player, "general.player-not-found", ph("player", input));
                later(() -> open(player));
                return;
            }
            FactionManager.Result r = factions.invite(player.getUniqueId(), target.getUniqueId());
            if (r == FactionManager.Result.OK) {
                Faction f = factions.getFactionOf(player.getUniqueId());
                messages.send(player, "faction.invited", ph("player", target.getName()));
                messages.send(target, "faction.invite-received",
                        ph("faction", f != null ? f.name() : "?"), ph("player", player.getName()));
            } else {
                feedback(player, r, "faction.invited", ph("player", input));
            }
            later(() -> open(player));
        });
    }

    // ================================================================= helpers

    /** Reopens the appropriate editor after an action (admin editor, or the player's own dashboard). */
    private void back(Player player, String factionName, boolean admin) {
        if (admin) openAdminEdit(player, factionName);
        else open(player);
    }

    private void feedback(Player player, FactionManager.Result r, String okKey,
                          net.kyori.adventure.text.minimessage.tag.resolver.TagResolver... ph) {
        messages.send(player, r == FactionManager.Result.OK ? okKey : "faction." + FactionManager.messageKey(r), ph);
    }

    private org.bukkit.inventory.ItemStack infoItem(Faction f) {
        List<Component> lore = new ArrayList<>();
        lore.add(Component.text("Tag: ", NamedTextColor.GRAY)
                .append(Component.text("[" + f.tag() + "]", factions.color(f.color()))));
        lore.add(Component.text("Colour: ", NamedTextColor.GRAY)
                .append(Component.text(f.color(), factions.color(f.color()))));
        lore.add(Component.text("Leader: ", NamedTextColor.GRAY)
                .append(Component.text(f.leader() == null ? "—" : nameOf(f.leader()), NamedTextColor.WHITE)));
        lore.add(Component.text("Members: ", NamedTextColor.GRAY)
                .append(Component.text(f.size() + " / " + factions.maxMembers(), NamedTextColor.WHITE)));
        List<String> allies = new ArrayList<>();
        List<String> rivals = new ArrayList<>();
        f.relations().forEach((other, rel) ->
                (rel == Relation.ALLY ? allies : rivals).add(factions.displayName(other)));
        lore.add(Component.text("Allies: ", NamedTextColor.GRAY)
                .append(Component.text(allies.isEmpty() ? "none" : String.join(", ", allies), NamedTextColor.GREEN)));
        lore.add(Component.text("Rivals: ", NamedTextColor.GRAY)
                .append(Component.text(rivals.isEmpty() ? "none" : String.join(", ", rivals), NamedTextColor.RED)));
        return Items.of(Material.SHIELD,
                Component.text(f.name(), factions.color(f.color())), lore);
    }

    private Component relationLabel(Relation rel) {
        return switch (rel) {
            case ALLY -> Component.text("Ally", NamedTextColor.GREEN);
            case RIVAL -> Component.text("Rival", NamedTextColor.RED);
            case NEUTRAL -> Component.text("Neutral", NamedTextColor.GRAY);
        };
    }

    private org.bukkit.inventory.ItemStack filler() {
        return Items.of(Material.GRAY_STAINED_GLASS_PANE, Component.text(" ", NamedTextColor.DARK_GRAY));
    }

    private org.bukkit.inventory.ItemStack closeButton() {
        return Items.of(Material.BARRIER, Component.text("Close", NamedTextColor.RED));
    }

    private org.bukkit.inventory.ItemStack backButton() {
        return Items.of(Material.ARROW, Component.text("Back", NamedTextColor.YELLOW));
    }

    private Material coloredWool(String color) {
        return woolFor(color);
    }

    private String nameOf(UUID uuid) {
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) return online.getName();
        String n = Bukkit.getOfflinePlayer(uuid).getName();
        return n != null ? n : uuid.toString().substring(0, 8);
    }

    /** Runs {@code r} one tick later — the safe way to switch menus from inside a click handler. */
    private void later(Runnable r) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            try {
                r.run();
            } catch (Throwable ignored) {
            }
        });
    }

    private static Material woolFor(String color) {
        if (color == null) return Material.WHITE_WOOL;
        return switch (color.toLowerCase(Locale.ROOT)) {
            case "black" -> Material.BLACK_WOOL;
            case "dark_blue" -> Material.BLUE_WOOL;
            case "dark_green" -> Material.GREEN_WOOL;
            case "dark_aqua", "aqua" -> Material.CYAN_WOOL;
            case "dark_red", "red" -> Material.RED_WOOL;
            case "dark_purple" -> Material.PURPLE_WOOL;
            case "gold" -> Material.ORANGE_WOOL;
            case "gray" -> Material.LIGHT_GRAY_WOOL;
            case "dark_gray" -> Material.GRAY_WOOL;
            case "blue" -> Material.LIGHT_BLUE_WOOL;
            case "green" -> Material.LIME_WOOL;
            case "light_purple" -> Material.MAGENTA_WOOL;
            case "yellow" -> Material.YELLOW_WOOL;
            case "white" -> Material.WHITE_WOOL;
            default -> Material.WHITE_WOOL; // #hex or unknown colour name
        };
    }
}
