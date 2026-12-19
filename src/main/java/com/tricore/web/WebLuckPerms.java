package com.tricore.web;

import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.group.Group;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.NodeType;
import net.luckperms.api.node.types.InheritanceNode;
import org.bukkit.Bukkit;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Null-safe wrapper over the LuckPerms API for the dashboard's role tab. Every call is guarded so a
 * missing/soft-depended LuckPerms never throws into an HTTP handler. LuckPerms' API is thread-safe, so
 * these run directly on the HTTP worker thread.
 */
final class WebLuckPerms {

    boolean present() {
        return Bukkit.getPluginManager().getPlugin("LuckPerms") != null;
    }

    /** @return all loaded group names, sorted; empty if LuckPerms is unavailable. */
    List<String> groups() {
        List<String> out = new ArrayList<>();
        try {
            for (Group g : LuckPermsProvider.get().getGroupManager().getLoadedGroups()) {
                out.add(g.getName());
            }
        } catch (Throwable ignored) {
        }
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    /** @return the groups a user is directly a member of (their assigned ranks). */
    List<String> userGroups(UUID uuid) {
        List<String> out = new ArrayList<>();
        try {
            User user = LuckPermsProvider.get().getUserManager().getUser(uuid);
            if (user != null) {
                user.getNodes(NodeType.INHERITANCE).forEach(n -> out.add(n.getGroupName()));
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    boolean addGroup(UUID uuid, String group) {
        return modify(uuid, group, true);
    }

    boolean removeGroup(UUID uuid, String group) {
        return modify(uuid, group, false);
    }

    private boolean modify(UUID uuid, String group, boolean add) {
        if (group == null || group.isBlank()) return false;
        String g = group.trim().toLowerCase(Locale.ROOT);
        try {
            LuckPerms lp = LuckPermsProvider.get();
            InheritanceNode node = InheritanceNode.builder(g).build();
            lp.getUserManager().modifyUser(uuid, u -> {
                if (add) u.data().add(node);
                else u.data().remove(node);
            });
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
