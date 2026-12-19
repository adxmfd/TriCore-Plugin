package com.tricore.monument.challenge.types;

import com.tricore.monument.challenge.ChallengeManager;
import com.tricore.monument.challenge.RelicChallenge;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Relic of Fortune — <b>The Great Offering</b>. A server-wide, gradual resource sacrifice: players right-click
 * a configured Vault block while holding the required materials, which are <b>consumed</b> (not stored) and
 * counted toward shared totals. When every requirement is met the relic is awarded. Set the vault with
 * {@code /tricore monument fortune setvault}.
 */
public final class FortuneChallenge implements RelicChallenge, Listener {

    public static final String RELIC = "fortune";

    private final ChallengeManager cm;
    private boolean registered;

    public FortuneChallenge(ChallengeManager cm) {
        this.cm = cm;
    }

    @Override
    public String relicId() {
        return RELIC;
    }

    @Override
    public String displayName() {
        return "Fortune";
    }

    @Override
    public void enable() {
        if (!registered) {
            Bukkit.getPluginManager().registerEvents(this, cm.plugin());
            registered = true;
        }
    }

    @Override
    public void disable() {
        if (registered) {
            HandlerList.unregisterAll(this);
            registered = false;
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onOffer(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) return;
        Block clicked = event.getClickedBlock();
        Location vault = vault();
        if (clicked == null || vault == null) return;
        if (clicked.getWorld() != vault.getWorld() || clicked.getX() != vault.getBlockX()
                || clicked.getY() != vault.getBlockY() || clicked.getZ() != vault.getBlockZ()) return;

        event.setCancelled(true); // this is an offering, not a normal block use
        Player p = event.getPlayer();
        if (ChallengeManager.ignore(p)) return; // spectators don't count toward the Great Offering
        Map<Material, Integer> reqs = requirements();
        int acceptedTotal = 0;
        List<String> accepted = new ArrayList<>();
        for (Map.Entry<Material, Integer> e : reqs.entrySet()) {
            Material mat = e.getKey();
            int need = e.getValue();
            int contributed = cm.progress().getInt(RELIC, "contrib." + mat.name(), 0);
            int remaining = need - contributed;
            if (remaining <= 0) continue;
            int have = count(p, mat);
            if (have <= 0) continue;
            int take = Math.min(have, remaining);
            remove(p, mat, take);
            cm.progress().setInt(RELIC, "contrib." + mat.name(), contributed + take);
            acceptedTotal += take;
            accepted.add(take + "x " + pretty(mat.name()));
        }
        if (acceptedTotal == 0) {
            p.sendMessage(cm.mm().deserialize("<gray>The Vault hungers. Bring: <white>" + remainingSummary()));
            return;
        }
        p.sendMessage(cm.mm().deserialize("<gold>✦ Offering accepted: <white>" + String.join(", ", accepted)));
        if (vault.getWorld() != null) {
            vault.getWorld().spawnParticle(org.bukkit.Particle.END_ROD, vault.clone().add(0.5, 1, 0.5),
                    24, 0.3, 0.5, 0.3, 0.05);
            playAt(vault, "block.amethyst_block.resonate", 1f, 1.4f);
        }
        cm.announce("<gold>" + p.getName() + " <gray>made an offering to the Vault. <yellow>The Great Offering: "
                + "<white>" + progressCurrent() + " / " + progressTarget());
        cm.refreshDisplay(RELIC);

        if (isObjectiveComplete()) {
            if (vault.getWorld() != null) {
                vault.getWorld().spawnParticle(org.bukkit.Particle.FIREWORK, vault.clone().add(0.5, 1.2, 0.5),
                        60, 0.5, 0.8, 0.5, 0.2);
                playAt(vault, "block.beacon.activate", 1f, 0.8f);
            }
            cm.onObjectiveComplete(RELIC, p);
        }
    }

    // ------------------------------------------------------------------ RelicChallenge

    @Override
    public boolean isObjectiveComplete() {
        if (cm.progress().isComplete(RELIC)) return true;
        for (Map.Entry<Material, Integer> e : requirements().entrySet()) {
            if (cm.progress().getInt(RELIC, "contrib." + e.getKey().name(), 0) < e.getValue()) return false;
        }
        return true;
    }

    @Override
    public void forceComplete() {
        for (Map.Entry<Material, Integer> e : requirements().entrySet()) {
            cm.progress().setInt(RELIC, "contrib." + e.getKey().name(), e.getValue());
        }
        cm.onObjectiveComplete(RELIC, null);
    }

    @Override
    public void reset() {
        // progress wiped by the manager
    }

    @Override
    public int progressCurrent() {
        int total = 0;
        for (Map.Entry<Material, Integer> e : requirements().entrySet()) {
            total += Math.min(e.getValue(), cm.progress().getInt(RELIC, "contrib." + e.getKey().name(), 0));
        }
        return total;
    }

    @Override
    public int progressTarget() {
        int total = 0;
        for (int need : requirements().values()) total += need;
        return Math.max(1, total);
    }

    @Override
    public List<Component> statusLines(boolean reveal) {
        List<Component> out = new ArrayList<>();
        out.add(cm.mm().deserialize("<gray>" + cm.howTo(RELIC)));
        if (vault() == null) out.add(cm.mm().deserialize("<red>No Vault configured yet (admin: /tricore monument fortune setvault)."));
        for (Map.Entry<Material, Integer> e : requirements().entrySet()) {
            int need = e.getValue();
            int got = Math.min(need, cm.progress().getInt(RELIC, "contrib." + e.getKey().name(), 0));
            boolean done = got >= need;
            out.add(cm.mm().deserialize((done ? "<green>✓ " : "<yellow>• ") + got + " / " + need + " "
                    + pretty(e.getKey().name())));
        }
        return out;
    }

    // ------------------------------------------------------------------ config / inventory helpers

    private ConfigurationSection cfg() {
        return cm.challengeConfig(RELIC);
    }

    /** Ordered required materials → amounts (config or defaults). */
    private Map<Material, Integer> requirements() {
        Map<Material, Integer> out = new LinkedHashMap<>();
        ConfigurationSection c = cfg();
        List<?> list = c != null ? c.getList("requirements") : null;
        if (list != null) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> m)) continue;
                Object matO = m.get("material");
                if (matO == null) continue;
                try {
                    Material mat = Material.valueOf(String.valueOf(matO).toUpperCase(Locale.ROOT));
                    int amt = m.get("amount") instanceof Number n ? n.intValue() : 1;
                    if (amt > 0) out.put(mat, amt);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        if (out.isEmpty()) {
            out.put(Material.NETHERITE_BLOCK, 1);
        }
        return out;
    }

    private Location vault() {
        ConfigurationSection c = cfg();
        if (c == null) return null;
        ConfigurationSection v = c.getConfigurationSection("vault");
        if (v == null) return null;
        String world = v.getString("world");
        if (world == null) return null;
        World w = Bukkit.getWorld(world);
        if (w == null) return null;
        return new Location(w, v.getInt("x"), v.getInt("y"), v.getInt("z"));
    }

    private String remainingSummary() {
        List<String> parts = new ArrayList<>();
        for (Map.Entry<Material, Integer> e : requirements().entrySet()) {
            int rem = e.getValue() - cm.progress().getInt(RELIC, "contrib." + e.getKey().name(), 0);
            if (rem > 0) parts.add(rem + "x " + pretty(e.getKey().name()));
        }
        return String.join(", ", parts);
    }

    private static int count(Player p, Material mat) {
        int n = 0;
        for (ItemStack it : p.getInventory().getContents()) {
            if (it != null && it.getType() == mat) n += it.getAmount();
        }
        return n;
    }

    private static void remove(Player p, Material mat, int amount) {
        p.getInventory().removeItem(new ItemStack(mat, amount));
    }

    private void playAt(Location loc, String key, float vol, float pitch) {
        if (loc == null || loc.getWorld() == null) return;
        try {
            loc.getWorld().playSound(net.kyori.adventure.sound.Sound.sound(
                            net.kyori.adventure.key.Key.key(key), net.kyori.adventure.sound.Sound.Source.MASTER, vol, pitch),
                    loc.getX(), loc.getY(), loc.getZ());
        } catch (Throwable ignored) {
        }
    }

    private static String pretty(String enumName) {
        String[] parts = enumName.toLowerCase(Locale.ROOT).split("_");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return sb.toString();
    }
}
