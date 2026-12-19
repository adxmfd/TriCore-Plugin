package com.tricore.monument.pedestal;

import com.tricore.monument.MonumentManager;
import com.tricore.monument.challenge.ChallengeManager;
import com.tricore.monument.challenge.ChallengeStatus;
import com.tricore.monument.config.Pedestal;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Turns "right-click a pedestal while holding its relic" into an insertion. When the player is <em>not</em>
 * holding that relic, a right-click instead shows a short "how to obtain this relic" summary + live progress,
 * so the Monument is self-documenting in-world. Ordinary building elsewhere is never disturbed — we only react
 * to clicks inside a configured pedestal region.
 */
public final class PedestalInteractionListener implements Listener {

    private static final long INFO_COOLDOWN_MS = 2000L;

    private final MonumentManager manager;
    private final ChallengeManager challenges; // nullable
    private final MiniMessage mm = MiniMessage.miniMessage();
    private final Map<UUID, Long> lastInfo = new HashMap<>();

    public PedestalInteractionListener(MonumentManager manager, ChallengeManager challenges) {
        this.manager = manager;
        this.challenges = challenges;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (event.getHand() != EquipmentSlot.HAND) return; // main hand only (avoid double fire)
        Block clicked = event.getClickedBlock();
        if (clicked == null) return;

        Pedestal pedestal = manager.pedestalAt(clicked.getLocation());
        if (pedestal == null) return; // not a pedestal — leave the interaction completely alone

        String held = manager.getRelicId(event.getItem());
        if (held == null) {
            // Empty-handed / non-relic click on a pedestal → show how to earn this relic + progress.
            showInfo(event.getPlayer(), pedestal.relicId());
            return; // purely informational; don't cancel
        }

        event.setCancelled(true); // this is a Monument interaction, not a normal block use

        MonumentManager.InsertResult result = manager.tryInsert(event.getPlayer(), pedestal);
        switch (result) {
            case SUCCESS -> { /* broadcast + cinematic handled by the manager */ }
            case WRONG_PEDESTAL -> send(event, manager.config().msgWrongPedestal);
            case ALREADY_PLACED -> send(event, manager.config().msgAlreadyPlaced);
            case NOT_SET_UP -> send(event, manager.config().msgNotSetUp);
            case BUSY -> event.getPlayer().sendActionBar(
                    Component.text("The pedestal is still resonating…"));
            case NOT_A_RELIC -> { /* unreachable: we checked held != null above */ }
        }
    }

    /** Full in-world guide for a relic: name, status, prerequisites, how to obtain, live progress (rate-limited). */
    private void showInfo(Player player, String relicId) {
        long now = System.currentTimeMillis();
        Long prev = lastInfo.get(player.getUniqueId());
        if (prev != null && now - prev < INFO_COOLDOWN_MS) return;
        lastInfo.put(player.getUniqueId(), now);

        var def = manager.config().relic(relicId);
        String name = def != null ? def.nameMini() : ("<white>" + relicId);

        player.sendMessage(mm.deserialize("<dark_gray><strikethrough>                    </strikethrough>"));
        player.sendMessage(mm.deserialize(name));

        if (manager.isRelicActivated(relicId)) {
            player.sendMessage(mm.deserialize("<green>✔ Placed — its Blessing is active for the whole server."));
            player.sendMessage(mm.deserialize("<dark_gray><strikethrough>                    </strikethrough>"));
            return;
        }
        if (challenges == null) {
            player.sendMessage(mm.deserialize("<gray>This relic has not yet been revealed."));
            player.sendMessage(mm.deserialize("<dark_gray><strikethrough>                    </strikethrough>"));
            return;
        }

        ChallengeStatus st = challenges.statusOf(relicId);
        if (st == ChallengeStatus.HIDDEN) {
            player.sendMessage(mm.deserialize("<dark_purple><italic>Its time has not yet come…</italic>"));
            player.sendMessage(mm.deserialize("<dark_gray><strikethrough>                    </strikethrough>"));
            return;
        }

        player.sendMessage(mm.deserialize("<gray>Status: " + statusLabel(st)));
        if (st == ChallengeStatus.LOCKED) {
            List<String> pre = challenges.prerequisites(relicId);
            if (!pre.isEmpty()) {
                player.sendMessage(mm.deserialize("<red>Requires first: <white>" + String.join(", ", pre)));
            }
        }
        // The challenge's own detailed guide + live progress.
        for (Component line : challenges.statusLines(relicId, true)) {
            player.sendMessage(Component.text("  ").append(line));
        }
        player.sendMessage(mm.deserialize("<dark_gray>Bring the relic here and right-click to insert it and unlock its Blessing."));
        player.sendMessage(mm.deserialize("<dark_gray><strikethrough>                    </strikethrough>"));
    }

    private static String statusLabel(ChallengeStatus st) {
        return switch (st) {
            case COMPLETE -> "<green>COMPLETE — the relic has been claimed; place it here";
            case ACTIVATED -> "<gold>ACTIVATED";
            case LOCKED -> "<red>LOCKED";
            case IN_PROGRESS -> "<yellow>IN PROGRESS";
            case HIDDEN -> "<dark_purple>???";
        };
    }

    private void send(PlayerInteractEvent event, String miniMessage) {
        if (miniMessage == null || miniMessage.isBlank()) return;
        event.getPlayer().sendMessage(mm.deserialize(miniMessage));
    }
}
