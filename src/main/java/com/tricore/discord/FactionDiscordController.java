package com.tricore.discord;

import com.tricore.faction.Faction;
import com.tricore.faction.FactionManager;
import com.tricore.faction.Relation;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.StringSelectInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.callbacks.IMessageEditCallback;
import net.dv8tion.jda.api.interactions.components.ActionRow;
import net.dv8tion.jda.api.interactions.components.LayoutComponent;
import net.dv8tion.jda.api.interactions.components.buttons.Button;
import net.dv8tion.jda.api.interactions.components.selections.StringSelectMenu;
import net.dv8tion.jda.api.interactions.components.text.TextInput;
import net.dv8tion.jda.api.interactions.components.text.TextInputStyle;
import net.dv8tion.jda.api.interactions.modals.Modal;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * The interactive Discord {@code /faction} manager: a self-contained JDA listener that lets authorised
 * staff (a {@code discord.console-command-users} user or a {@code discord.mod-role-ids} holder) edit any
 * faction — tag, colour, relations, members, disband, create — plus basic online-player moderation, all
 * from ephemeral component menus and modals. State is carried entirely in component custom IDs, so no
 * per-user server state is kept between clicks.
 *
 * <p>Interactions arrive on JDA threads; every faction mutation and player action is hopped to the
 * Bukkit main thread before touching {@link FactionManager} / the Bukkit API, then the ephemeral panel
 * is edited via the interaction hook.
 */
public final class FactionDiscordController extends ListenerAdapter {

    private static final int ACCENT = 0x5865F2;
    private static final int MENU_LIMIT = 25; // Discord's max options per select menu

    private final JavaPlugin plugin;
    private final FactionManager factions;

    /** A built panel: the embed plus its component rows (empty rows clears the components). */
    private record Panel(MessageEmbed embed, List<LayoutComponent> rows) {}

    public FactionDiscordController(JavaPlugin plugin, FactionManager factions) {
        this.plugin = plugin;
        this.factions = factions;
    }

    // ================================================================= entry

    @Override
    public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
        if (!"faction".equals(event.getName())) return;
        try {
            if (!allowed(event.getMember(), event.getUser().getId())) {
                event.reply("❌ You are not allowed to manage factions.").setEphemeral(true).queue(null, e -> {});
                return;
            }
            event.deferReply(true).queue(null, e -> {});
            runMain(() -> {
                Panel p = listPanel();
                event.getHook().sendMessageEmbeds(p.embed()).setComponents(p.rows()).queue(null, e -> {});
            });
        } catch (Throwable t) {
            plugin.getLogger().warning("[Discord] /faction failed: " + t);
        }
    }

    @Override
    public void onButtonInteraction(ButtonInteractionEvent event) {
        String id = event.getComponentId();
        if (!id.startsWith("fac:")) return;
        if (denied(event)) return;
        try {
            String[] a = id.split(":");
            String action = a.length > 1 ? a[1] : "";
            switch (action) {
                case "back" -> edit(event, this::listPanel);
                case "refresh" -> edit(event, this::listPanel);
                case "create" -> event.replyModal(createModal()).queue(null, e -> {});
                case "tag" -> event.replyModal(tagModal(a[2])).queue(null, e -> {});
                case "color" -> edit(event, () -> colorPanel(a[2]));
                case "members" -> edit(event, () -> memberPanel(a[2]));
                case "rel" -> edit(event, () -> relOtherPanel(a[2]));
                case "disband" -> edit(event, () -> confirmPanel(a[2]));
                case "open" -> edit(event, () -> factionPanel(a[2]));
                case "players" -> edit(event, this::playersPanel);
                case "disbandc" -> mutate(event, () -> factions.adminDisband(a[2]), this::listPanel);
                case "memkick" -> mutate(event, () -> factions.adminKick(a[2], uuid(a[3])), () -> memberPanel(a[2]));
                case "memtransfer" -> mutate(event, () -> factions.adminTransfer(a[2], uuid(a[3])), () -> memberPanel(a[2]));
                case "relset" -> mutate(event,
                        () -> factions.adminSetRelation(a[2], a[3], Relation.fromString(a[4])),
                        () -> factionPanel(a[2]));
                case "pkick" -> playerAction(event, "kick", a[2]);
                case "pban" -> playerAction(event, "ban", a[2]);
                default -> { /* stale button */ }
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("[Discord] faction button failed: " + t);
        }
    }

    @Override
    public void onStringSelectInteraction(StringSelectInteractionEvent event) {
        String id = event.getComponentId();
        if (!id.startsWith("fac:")) return;
        if (denied(event)) return;
        try {
            String[] a = id.split(":");
            String kind = a.length > 1 ? a[1] : "";
            String value = event.getValues().isEmpty() ? "" : event.getValues().get(0);
            switch (kind) {
                case "pick" -> edit(event, () -> factionPanel(value));
                case "colorsel" -> mutate(event,
                        () -> factions.adminSetColor(a[2], value.toLowerCase(Locale.ROOT)),
                        () -> factionPanel(a[2]));
                case "memsel" -> edit(event, () -> memberActionPanel(a[2], value));
                case "relother" -> edit(event, () -> relChoicePanel(a[2], value));
                case "playersel" -> edit(event, () -> playerActionPanel(value));
                default -> { /* stale */ }
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("[Discord] faction select failed: " + t);
        }
    }

    @Override
    public void onModalInteraction(ModalInteractionEvent event) {
        String id = event.getModalId();
        if (!id.startsWith("fac:")) return;
        if (denied(event)) return;
        try {
            String[] a = id.split(":");
            String kind = a.length > 1 ? a[1] : "";
            switch (kind) {
                case "tagm" -> {
                    String tag = value(event, "tag");
                    mutate(event, () -> factions.adminSetTag(a[2], tag), () -> factionPanel(a[2]));
                }
                case "createm" -> {
                    String name = value(event, "name");
                    String tag = value(event, "tag");
                    String leader = value(event, "leader");
                    mutate(event, () -> {
                        UUID uuid = resolvePlayer(leader);
                        return uuid == null ? FactionManager.Result.NOT_FOUND : factions.adminCreate(uuid, name, tag);
                    }, this::listPanel);
                }
                default -> { /* stale */ }
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("[Discord] faction modal failed: " + t);
        }
    }

    // ================================================================= panels (built on the main thread)

    private Panel listPanel() {
        List<Faction> all = factions.getFactions();
        EmbedBuilder embed = new EmbedBuilder()
                .setTitle("🏰 Faction Manager")
                .setColor(ACCENT);
        if (all.isEmpty()) {
            embed.setDescription("There are no factions yet. Use **Create** to make one.");
        } else {
            StringBuilder sb = new StringBuilder();
            for (Faction f : all) {
                sb.append("**[").append(f.tag()).append("] ").append(f.name()).append("** · ")
                        .append(f.size()).append(" member").append(f.size() == 1 ? "" : "s").append('\n');
                if (sb.length() > 3800) break;
            }
            embed.setDescription(sb.toString());
        }
        List<LayoutComponent> rows = new ArrayList<>();
        if (!all.isEmpty()) {
            StringSelectMenu.Builder sel = StringSelectMenu.create("fac:pick").setPlaceholder("Select a faction to manage…");
            int n = 0;
            for (Faction f : all) {
                if (n++ >= MENU_LIMIT) break;
                sel.addOption("[" + f.tag() + "] " + f.name(), f.name());
            }
            rows.add(ActionRow.of(sel.build()));
        }
        rows.add(ActionRow.of(
                Button.success("fac:create", "➕ Create"),
                Button.secondary("fac:players", "👥 Players"),
                Button.secondary("fac:refresh", "🔄 Refresh")));
        return new Panel(embed.build(), rows);
    }

    private Panel factionPanel(String name) {
        Faction f = factions.getFaction(name);
        if (f == null) return listPanel();
        List<String> allies = new ArrayList<>();
        List<String> rivals = new ArrayList<>();
        f.relations().forEach((other, rel) ->
                (rel == Relation.ALLY ? allies : rivals).add(factions.displayName(other)));
        EmbedBuilder embed = new EmbedBuilder()
                .setTitle("[" + f.tag() + "] " + f.name())
                .setColor(ACCENT)
                .addField("Leader", f.leader() == null ? "—" : nameOf(f.leader()), true)
                .addField("Members", f.size() + " / " + factions.maxMembers(), true)
                .addField("Colour", f.color(), true)
                .addField("Allies", allies.isEmpty() ? "none" : String.join(", ", allies), false)
                .addField("Rivals", rivals.isEmpty() ? "none" : String.join(", ", rivals), false);
        List<LayoutComponent> rows = List.of(
                ActionRow.of(
                        Button.primary("fac:tag:" + name, "🏷 Tag"),
                        Button.primary("fac:color:" + name, "🎨 Colour"),
                        Button.primary("fac:members:" + name, "👤 Members"),
                        Button.primary("fac:rel:" + name, "🤝 Relations")),
                ActionRow.of(
                        Button.danger("fac:disband:" + name, "💥 Disband"),
                        Button.secondary("fac:back", "⬅ Back")));
        return new Panel(embed.build(), rows);
    }

    private Panel colorPanel(String name) {
        StringSelectMenu.Builder sel = StringSelectMenu.create("fac:colorsel:" + name).setPlaceholder("Pick a colour…");
        int n = 0;
        for (String c : factions.paletteColors()) {
            if (n++ >= MENU_LIMIT) break;
            sel.addOption(c, c);
        }
        MessageEmbed embed = new EmbedBuilder().setTitle("🎨 Colour — " + name).setColor(ACCENT)
                .setDescription("Choose a colour for this faction's tag.").build();
        List<LayoutComponent> rows = sel.getOptions().isEmpty()
                ? List.of(ActionRow.of(Button.secondary("fac:open:" + name, "⬅ Back")))
                : List.of(ActionRow.of(sel.build()), ActionRow.of(Button.secondary("fac:open:" + name, "⬅ Back")));
        return new Panel(embed, rows);
    }

    private Panel memberPanel(String name) {
        Faction f = factions.getFaction(name);
        if (f == null) return listPanel();
        StringSelectMenu.Builder sel = StringSelectMenu.create("fac:memsel:" + name).setPlaceholder("Select a member…");
        int n = 0;
        for (UUID m : f.members()) {
            if (n++ >= MENU_LIMIT) break;
            boolean isLeader = m.equals(f.leader());
            sel.addOption((isLeader ? "👑 " : "") + nameOf(m), m.toString());
        }
        EmbedBuilder embed = new EmbedBuilder().setTitle("👤 Members — " + name).setColor(ACCENT);
        // A StringSelectMenu must have 1-25 options; guard against a faction with no loaded members.
        if (sel.getOptions().isEmpty()) {
            embed.setDescription("This faction has no members to manage.");
            return new Panel(embed.build(), List.of(ActionRow.of(Button.secondary("fac:open:" + name, "⬅ Back"))));
        }
        embed.setDescription("Select a member to promote or kick.");
        return new Panel(embed.build(), List.of(ActionRow.of(sel.build()),
                ActionRow.of(Button.secondary("fac:open:" + name, "⬅ Back"))));
    }

    private Panel memberActionPanel(String name, String uuid) {
        Faction f = factions.getFaction(name);
        String who = nameOf(uuid(uuid));
        boolean isLeader = f != null && f.leader() != null && f.leader().toString().equals(uuid);
        EmbedBuilder embed = new EmbedBuilder().setTitle("Manage " + who).setColor(ACCENT);
        embed.setDescription(isLeader ? "This player is the leader. Promote someone else first to change leadership."
                : "Promote " + who + " to leader, or kick them from the faction.");
        List<Button> buttons = new ArrayList<>();
        buttons.add(Button.success("fac:memtransfer:" + name + ":" + uuid, "👑 Promote"));
        buttons.add(Button.danger("fac:memkick:" + name + ":" + uuid, "❌ Kick"));
        buttons.add(Button.secondary("fac:members:" + name, "⬅ Back"));
        return new Panel(embed.build(), List.of(ActionRow.of(buttons)));
    }

    private Panel relOtherPanel(String name) {
        StringSelectMenu.Builder sel = StringSelectMenu.create("fac:relother:" + name).setPlaceholder("Select another faction…");
        int n = 0;
        for (Faction other : factions.getFactions()) {
            if (other.name().equalsIgnoreCase(name)) continue;
            if (n++ >= MENU_LIMIT) break;
            sel.addOption("[" + other.tag() + "] " + other.name(), other.name());
        }
        MessageEmbed embed = new EmbedBuilder().setTitle("🤝 Relations — " + name).setColor(ACCENT)
                .setDescription("Pick another faction to set your stance toward it.").build();
        List<LayoutComponent> rows = sel.getOptions().isEmpty()
                ? List.of(ActionRow.of(Button.secondary("fac:open:" + name, "⬅ Back")))
                : List.of(ActionRow.of(sel.build()), ActionRow.of(Button.secondary("fac:open:" + name, "⬅ Back")));
        return new Panel(embed, rows);
    }

    private Panel relChoicePanel(String name, String other) {
        MessageEmbed embed = new EmbedBuilder().setTitle("🤝 " + name + " → " + other).setColor(ACCENT)
                .setDescription("Set " + name + "'s relation toward " + other + ".").build();
        return new Panel(embed, List.of(ActionRow.of(
                Button.success("fac:relset:" + name + ":" + other + ":ally", "Ally"),
                Button.danger("fac:relset:" + name + ":" + other + ":rival", "Rival"),
                Button.secondary("fac:relset:" + name + ":" + other + ":neutral", "Neutral"),
                Button.secondary("fac:rel:" + name, "⬅ Back"))));
    }

    private Panel confirmPanel(String name) {
        MessageEmbed embed = new EmbedBuilder().setTitle("💥 Disband " + name + "?").setColor(0xE74C3C)
                .setDescription("This permanently deletes the faction. This cannot be undone.").build();
        return new Panel(embed, List.of(ActionRow.of(
                Button.danger("fac:disbandc:" + name, "Yes, disband"),
                Button.secondary("fac:open:" + name, "Cancel"))));
    }

    private Panel playersPanel() {
        StringSelectMenu.Builder sel = StringSelectMenu.create("fac:playersel").setPlaceholder("Select an online player…");
        int n = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (n++ >= MENU_LIMIT) break;
            sel.addOption(p.getName(), p.getName());
        }
        EmbedBuilder embed = new EmbedBuilder().setTitle("👥 Player Management").setColor(ACCENT);
        List<LayoutComponent> rows;
        if (sel.getOptions().isEmpty()) {
            embed.setDescription("No players are online.");
            rows = List.of(ActionRow.of(Button.secondary("fac:back", "⬅ Back")));
        } else {
            embed.setDescription("Select an online player to kick or ban.");
            rows = List.of(ActionRow.of(sel.build()), ActionRow.of(Button.secondary("fac:back", "⬅ Back")));
        }
        return new Panel(embed.build(), rows);
    }

    private Panel playerActionPanel(String name) {
        MessageEmbed embed = new EmbedBuilder().setTitle("👤 " + name).setColor(ACCENT)
                .setDescription("Kick or ban " + name + ".").build();
        return new Panel(embed, List.of(ActionRow.of(
                Button.primary("fac:pkick:" + name, "👢 Kick"),
                Button.danger("fac:pban:" + name, "🔨 Ban"),
                Button.secondary("fac:players", "⬅ Back"))));
    }

    // ================================================================= modals

    private Modal tagModal(String name) {
        TextInput tag = TextInput.create("tag", "New tag (1-6 letters/numbers)", TextInputStyle.SHORT)
                .setRequired(true).setMinLength(1).setMaxLength(6).build();
        return Modal.create("fac:tagm:" + name, "Set tag — " + name).addComponents(ActionRow.of(tag)).build();
    }

    private Modal createModal() {
        TextInput name = TextInput.create("name", "Faction name (2-16 letters/numbers)", TextInputStyle.SHORT)
                .setRequired(true).setMinLength(2).setMaxLength(16).build();
        TextInput tag = TextInput.create("tag", "Tag (1-6 letters/numbers)", TextInputStyle.SHORT)
                .setRequired(true).setMinLength(1).setMaxLength(6).build();
        TextInput leader = TextInput.create("leader", "Leader (Minecraft username)", TextInputStyle.SHORT)
                .setRequired(true).setMaxLength(16).build();
        return Modal.create("fac:createm", "Create a faction")
                .addComponents(ActionRow.of(name), ActionRow.of(tag), ActionRow.of(leader)).build();
    }

    // ================================================================= interaction plumbing

    /** Rebuilds a panel (read-only navigation) on the main thread and edits the ephemeral message. */
    private void edit(IMessageEditCallback event, Supplier<Panel> builder) {
        event.deferEdit().queue(null, e -> {});
        runMain(() -> {
            Panel p = builder.get();
            event.getHook().editOriginalEmbeds(p.embed()).setComponents(p.rows()).queue(null, e -> {});
        });
    }

    /** Runs a faction mutation on the main thread, reports any error ephemerally, then rebuilds the panel. */
    private void mutate(IMessageEditCallback event, Supplier<FactionManager.Result> op, Supplier<Panel> after) {
        event.deferEdit().queue(null, e -> {});
        runMain(() -> {
            FactionManager.Result r = op.get();
            if (r != null && r != FactionManager.Result.OK) {
                event.getHook().sendMessage("⚠ " + FactionManager.messageKey(r).replace('-', ' '))
                        .setEphemeral(true).queue(null, e -> {});
            }
            Panel p = after.get();
            event.getHook().editOriginalEmbeds(p.embed()).setComponents(p.rows()).queue(null, e -> {});
        });
    }

    private void playerAction(ButtonInteractionEvent event, String action, String name) {
        event.deferEdit().queue(null, e -> {});
        runMain(() -> {
            boolean ok;
            if (action.equals("kick")) {
                Player p = Bukkit.getPlayerExact(name);
                ok = p != null;
                if (p != null) p.kick(net.kyori.adventure.text.Component.text("Kicked via Discord"));
            } else {
                banByName(name);
                ok = true;
            }
            event.getHook().sendMessage(ok ? "✅ " + action + "ed " + name : "⚠ " + name + " is not online.")
                    .setEphemeral(true).queue(null, e -> {});
            Panel p = playersPanel();
            event.getHook().editOriginalEmbeds(p.embed()).setComponents(p.rows()).queue(null, e -> {});
        });
    }

    @SuppressWarnings("deprecation")
    private void banByName(String name) {
        Bukkit.getBanList(org.bukkit.BanList.Type.NAME).addBan(name, "Banned via Discord", null, "Discord");
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) online.kick(net.kyori.adventure.text.Component.text("Banned via Discord"));
    }

    // ================================================================= helpers

    private boolean denied(IMessageEditCallback callback) {
        // callback is always one of our interaction events; extract member/user for the permission check.
        if (callback instanceof net.dv8tion.jda.api.interactions.Interaction it) {
            if (!allowed(it.getMember(), it.getUser().getId())) {
                callback.deferEdit().queue(null, e -> {});
                return true;
            }
            return false;
        }
        return true;
    }

    private boolean allowed(net.dv8tion.jda.api.entities.Member member, String userId) {
        var c = plugin.getConfig();
        if (c.getStringList("discord.console-command-users").contains(userId)) return true;
        List<String> modRoles = c.getStringList("discord.mod-role-ids");
        if (member == null || modRoles.isEmpty()) return false;
        Set<String> roleIds = member.getRoles().stream().map(Role::getId).collect(Collectors.toSet());
        for (String r : roleIds) if (modRoles.contains(r)) return true;
        return false;
    }

    @SuppressWarnings("deprecation")
    private UUID resolvePlayer(String name) {
        if (name == null || name.isBlank()) return null;
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online.getUniqueId();
        var off = Bukkit.getOfflinePlayer(name);
        return off.hasPlayedBefore() ? off.getUniqueId() : null;
    }

    private String nameOf(UUID uuid) {
        if (uuid == null) return "—";
        Player online = Bukkit.getPlayer(uuid);
        if (online != null) return online.getName();
        String n = Bukkit.getOfflinePlayer(uuid).getName();
        return n != null ? n : uuid.toString().substring(0, 8);
    }

    private static UUID uuid(String s) {
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String value(ModalInteractionEvent event, String id) {
        var v = event.getValue(id);
        return v == null ? "" : v.getAsString().trim();
    }

    private void runMain(Runnable r) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            try {
                r.run();
            } catch (Throwable t) {
                plugin.getLogger().warning("[Discord] faction task failed: " + t);
            }
        });
    }
}
