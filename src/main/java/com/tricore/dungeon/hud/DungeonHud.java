package com.tricore.dungeon.hud;

import com.tricore.dungeon.instance.DungeonInstance;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The ambient run HUD ({@code dungeons-design.md} P5 / rng-meter §7 uses the same primitives): a per-instance boss
 * bar showing progress (rooms cleared / total), the shared-lives pool, and the run timer — shown to members while
 * the run is live. The boss encounter shows its own separate red bar during the fight (Minecraft stacks them).
 * Updated on the central ticker (~1 Hz); no per-player schedulers.
 */
public final class DungeonHud {

    private final Map<UUID, BossBar> bars = new HashMap<>();

    /** Refresh (or create) the run bar for {@code inst}, shown to its online members. */
    public void update(DungeonInstance inst) {
        if (!inst.state().isLive()) {
            remove(inst);
            return;
        }
        int total = inst.layout() != null ? inst.layout().size() : 0;
        int cleared = inst.clearedRoomCount();
        long secs = inst.ageMillis(System.currentTimeMillis()) / 1000L;
        String timer = String.format("%d:%02d", secs / 60, secs % 60);
        String title = "§b" + capitalize(inst.dungeonId()) + " §7[" + inst.difficulty().id() + "]  "
                + "§f" + cleared + "/" + total + " rooms  §c♥ " + inst.livesRemaining() + "  §7⏱ " + timer;
        float progress = total > 0 ? Math.max(0f, Math.min(1f, cleared / (float) total)) : 0f;

        BossBar bar = bars.get(inst.id());
        if (bar == null) {
            bar = BossBar.bossBar(Component.text(title), progress, BossBar.Color.BLUE, BossBar.Overlay.NOTCHED_10);
            bars.put(inst.id(), bar);
        } else {
            bar.name(Component.text(title));
            bar.progress(progress);
        }
        for (UUID id : inst.members()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) p.showBossBar(bar);
        }
    }

    /** Remove the run bar for {@code inst} from everyone (teardown / completion). */
    public void remove(DungeonInstance inst) {
        BossBar bar = bars.remove(inst.id());
        if (bar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bar);
        }
    }

    public void clearAll() {
        for (BossBar bar : bars.values()) {
            for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bar);
        }
        bars.clear();
    }

    private static String capitalize(String s) {
        return s == null || s.isEmpty() ? "" : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
