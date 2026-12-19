package com.tricore.monument.challenge.types;

import com.tricore.monument.challenge.ChallengeManager;
import com.tricore.monument.challenge.RelicChallenge;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Relic of the Ancient — <b>The Lost Artifacts</b>. Seven unique, PDC-tagged artifacts are seeded into the loot
 * of matching world structures (one per structure category). The server recovers them by right-clicking the
 * Ancient pedestal with each artifact; once all are recovered the relic is awarded. Artifacts aren't craftable,
 * and an artifact type stops being seeded once it has been recovered (limits duplicate farming).
 */
public final class AncientChallenge implements RelicChallenge, Listener {

    public static final String RELIC = "ancient";

    /** id | display name | base material | loot-table match substring. */
    private record Artifact(String id, String name, Material material, String lootMatch) {
    }

    private static final List<Artifact> DEFAULT_ARTIFACTS = List.of(
            new Artifact("desert", "Artifact of the Desert", Material.ARCHER_POTTERY_SHERD, "desert_pyramid"),
            new Artifact("jungle", "Artifact of the Jungle", Material.EXPLORER_POTTERY_SHERD, "jungle_temple"),
            new Artifact("deep", "Artifact of the Deep", Material.SKULL_POTTERY_SHERD, "ancient_city"),
            new Artifact("frost", "Artifact of the Frost", Material.SHELTER_POTTERY_SHERD, "igloo"),
            new Artifact("stronghold", "Artifact of the Stronghold", Material.PRIZE_POTTERY_SHERD, "stronghold"),
            new Artifact("mansion", "Artifact of the Mansion", Material.DANGER_POTTERY_SHERD, "woodland_mansion"),
            new Artifact("trial", "Artifact of the Trial", Material.GUSTER_POTTERY_SHERD, "trial_chambers"));

    private final ChallengeManager cm;
    private final NamespacedKey artifactKey;
    private boolean registered;

    public AncientChallenge(ChallengeManager cm) {
        this.cm = cm;
        this.artifactKey = new NamespacedKey(cm.plugin(), "monument_artifact");
    }

    @Override
    public String relicId() {
        return RELIC;
    }

    @Override
    public String displayName() {
        return "Ancient";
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

    // ------------------------------------------------------------------ loot seeding

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLoot(LootGenerateEvent event) {
        if (event.getLootTable() == null || event.getLootTable().getKey() == null) return;
        String key = event.getLootTable().getKey().getKey().toLowerCase(Locale.ROOT); // e.g. chests/desert_pyramid
        double chance = chance();
        for (Artifact art : artifacts()) {
            if (!key.contains(art.lootMatch())) continue;
            if (isRecovered(art.id())) return; // already recovered — don't seed more
            if (ThreadLocalRandom.current().nextDouble() > chance) return;
            try {
                event.getLoot().add(createArtifact(art));
            } catch (Throwable ignored) {
                // some loot events return an immutable list on odd sources — safe to skip
            }
            return; // at most one artifact per loot roll
        }
    }

    // ------------------------------------------------------------------ recovery at the Ancient pedestal

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDeposit(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) return;
        if (event.getClickedBlock() == null) return;
        var ped = cm.monument().pedestalAt(event.getClickedBlock().getLocation());
        if (ped == null || !RELIC.equals(ped.relicId())) return;
        String artId = artifactId(event.getItem());
        if (artId == null) return;

        event.setCancelled(true);
        Player p = event.getPlayer();
        if (ChallengeManager.ignore(p)) return; // spectators don't count
        if (isRecovered(artId)) {
            p.sendActionBar(cm.mm().deserialize("<gray>That artifact has already been recovered."));
            return;
        }
        // consume one
        ItemStack hand = event.getItem();
        int amt = hand.getAmount();
        if (amt <= 1) p.getInventory().setItemInMainHand(null);
        else {
            hand.setAmount(amt - 1);
            p.getInventory().setItemInMainHand(hand);
        }
        cm.progress().addToSet(RELIC, "artifacts", artId);
        int count = cm.progress().setSize(RELIC, "artifacts");
        int total = artifacts().size();
        cm.announce("<gold>" + p.getName() + " <gray>recovered the <white>" + nameOf(artId) + "</white>! <yellow>("
                + count + "/" + total + ")");
        var loc = ped.particleLocation() != null ? ped.particleLocation() : event.getClickedBlock().getLocation();
        if (loc.getWorld() != null) {
            loc.getWorld().spawnParticle(org.bukkit.Particle.END_ROD, loc.clone().add(0, 1, 0), 25, 0.3, 0.5, 0.3, 0.05);
        }
        cm.refreshDisplay(RELIC);
        if (count >= total) cm.onObjectiveComplete(RELIC, p);
    }

    // ------------------------------------------------------------------ RelicChallenge

    @Override
    public boolean isObjectiveComplete() {
        return cm.progress().isComplete(RELIC) || cm.progress().setSize(RELIC, "artifacts") >= artifacts().size();
    }

    @Override
    public void forceComplete() {
        for (Artifact a : artifacts()) cm.progress().addToSet(RELIC, "artifacts", a.id());
        cm.onObjectiveComplete(RELIC, null);
    }

    @Override
    public void reset() {
        // progress wiped by the manager
    }

    @Override
    public int progressCurrent() {
        return Math.min(cm.progress().setSize(RELIC, "artifacts"), artifacts().size());
    }

    @Override
    public int progressTarget() {
        return Math.max(1, artifacts().size());
    }

    @Override
    public List<Component> statusLines(boolean reveal) {
        List<Component> out = new ArrayList<>();
        out.add(cm.mm().deserialize("<gray>" + cm.howTo(RELIC)));
        var found = cm.progress().getSet(RELIC, "artifacts");
        for (Artifact a : artifacts()) {
            boolean has = found.contains(a.id());
            out.add(cm.mm().deserialize((has ? "<green>✓ " : "<red>✗ ") + a.name()));
        }
        return out;
    }

    // ------------------------------------------------------------------ artifact items

    private ItemStack createArtifact(Artifact art) {
        ItemStack item = new ItemStack(art.material());
        ItemMeta meta = item.getItemMeta();
        meta.displayName(cm.mm().deserialize("<gradient:#FFE08A:#FFB347><b>" + art.name() + "</b></gradient>")
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                cm.mm().deserialize("<gray>An Ancient Artifact.").decoration(TextDecoration.ITALIC, false),
                cm.mm().deserialize("<dark_gray>Bring it to the Ancient pedestal.").decoration(TextDecoration.ITALIC, false)));
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(artifactKey, PersistentDataType.STRING, art.id());
        item.setItemMeta(meta);
        return item;
    }

    /**
     * Builds the artifact item with the given id (case-insensitive), or {@code null} if no such artifact exists.
     * Used by the admin give command {@code /tricore monument artifact <id>} (skips the loot-seeding RNG).
     */
    public ItemStack createArtifactItem(String id) {
        if (id == null) return null;
        for (Artifact art : artifacts()) {
            if (art.id().equalsIgnoreCase(id)) return createArtifact(art);
        }
        return null;
    }

    private String artifactId(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return null;
        return item.getItemMeta().getPersistentDataContainer().get(artifactKey, PersistentDataType.STRING);
    }

    private boolean isRecovered(String id) {
        return cm.progress().setContains(RELIC, "artifacts", id);
    }

    // ------------------------------------------------------------------ config

    private ConfigurationSection cfg() {
        return cm.challengeConfig(RELIC);
    }

    private double chance() {
        ConfigurationSection c = cfg();
        return c == null ? 0.06 : Math.max(0.0, Math.min(1.0, c.getDouble("loot-chance", 0.06)));
    }

    /** Artifacts from config (id/name/material/loot-match) or the built-in seven. */
    private List<Artifact> artifacts() {
        ConfigurationSection c = cfg();
        List<?> list = c != null ? c.getList("artifacts") : null;
        if (list == null || list.isEmpty()) return DEFAULT_ARTIFACTS;
        List<Artifact> out = new ArrayList<>();
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m)) continue;
            Object id = m.get("id");
            Object match = m.get("loot-match");
            if (id == null || match == null) continue;
            Object matO = m.get("material");
            Material mat;
            try {
                mat = Material.valueOf(String.valueOf(matO == null ? "PAPER" : matO).toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                mat = Material.PAPER;
            }
            String name = m.get("name") != null ? String.valueOf(m.get("name")) : ("Artifact of " + id);
            out.add(new Artifact(String.valueOf(id), name, mat, String.valueOf(match).toLowerCase(Locale.ROOT)));
        }
        return out.isEmpty() ? DEFAULT_ARTIFACTS : out;
    }

    private String nameOf(String id) {
        for (Artifact a : artifacts()) {
            if (a.id().equals(id)) return a.name();
        }
        return id;
    }

    /** Names of all artifacts (id → name) — used by config docs / status. */
    public Map<String, String> artifactNames() {
        Map<String, String> out = new LinkedHashMap<>();
        for (Artifact a : artifacts()) out.put(a.id(), a.name());
        return out;
    }
}
