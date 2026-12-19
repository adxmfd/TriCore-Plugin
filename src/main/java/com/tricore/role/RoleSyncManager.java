package com.tricore.role;

import com.tricore.discord.DiscordBot;
import com.tricore.storage.Storage;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.node.types.InheritanceNode;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Syncs Discord roles to LuckPerms groups (P4-2). Reconciles a player's <em>mapped</em> groups only, so
 * manual grants survive. Runs after auth on join, on {@code GuildMemberUpdateRolesEvent}, and via
 * {@code /tricore rolesync <player>}. Opt-in ({@code discord.role-sync.enabled}); needs LuckPerms present
 * and the bot started with the privileged GUILD_MEMBERS intent (TriCore enables it when this is on).
 */
public final class RoleSyncManager {

    private final JavaPlugin plugin;
    private final Storage db;
    private volatile DiscordBot bot;

    private volatile boolean enabled;
    private volatile boolean luckPermsPresent;
    private volatile Map<String, String> mappings = Map.of(); // Discord roleId -> LuckPerms group name

    public RoleSyncManager(JavaPlugin plugin, Storage db) {
        this.plugin = plugin;
        this.db = db;
        reload();
    }

    public void setBot(DiscordBot bot) {
        this.bot = bot;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void reload() {
        var c = plugin.getConfig();
        enabled = c.getBoolean("discord.role-sync.enabled", false);
        luckPermsPresent = Bukkit.getPluginManager().getPlugin("LuckPerms") != null; // main thread
        Map<String, String> m = new LinkedHashMap<>();
        ConfigurationSection section = c.getConfigurationSection("discord.role-sync.mappings");
        if (section != null) {
            for (String roleId : section.getKeys(false)) {
                String group = section.getString(roleId);
                if (group != null && !group.isBlank()) m.put(roleId, group.trim().toLowerCase(Locale.ROOT));
            }
        }
        mappings = Map.copyOf(m);
    }

    /** True when role sync should actually run (enabled, has mappings, LuckPerms present). */
    public boolean active() {
        return enabled && !mappings.isEmpty() && luckPermsPresent;
    }

    /** JDA role-change callback: reconcile the linked MC account's mapped groups. */
    public void onDiscordRolesChanged(String discordId, Set<String> roleIds) {
        if (!active()) return;
        UUID uuid = db.lookupUuidByDiscordId(discordId); // synchronized DB read; safe off the main thread
        if (uuid == null) return;
        applyGroups(uuid, roleIds);
    }

    /** Reconcile a player's mapped groups from their linked member's current Discord roles (join/command). */
    public void syncPlayer(UUID uuid) {
        if (!active()) return;
        db.execute(() -> {
            var account = db.loadAccount(uuid);
            if (account == null || account.discordId() == null) return;
            DiscordBot b = bot;
            if (b == null || !b.isReady()) return;
            applyGroups(uuid, b.cachedMemberRoleIds(account.discordId()));
        });
    }

    /** Adds/removes ONLY the mapped LuckPerms groups to match {@code roleIds}; untouched groups persist. */
    private void applyGroups(UUID uuid, Set<String> roleIds) {
        final LuckPerms lp;
        try {
            lp = LuckPermsProvider.get();
        } catch (Throwable t) {
            plugin.getLogger().warning("LuckPerms unavailable for role sync: " + t);
            return;
        }
        // modifyUser loads, mutates, and saves the user asynchronously.
        lp.getUserManager().modifyUser(uuid, user -> {
            for (Map.Entry<String, String> e : mappings.entrySet()) {
                InheritanceNode node = InheritanceNode.builder(e.getValue()).build();
                if (roleIds.contains(e.getKey())) {
                    user.data().add(node);
                } else {
                    user.data().remove(node);
                }
            }
        });
    }
}
