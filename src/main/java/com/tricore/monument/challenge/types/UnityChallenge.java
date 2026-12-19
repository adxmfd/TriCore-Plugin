package com.tricore.monument.challenge.types;

import com.tricore.monument.challenge.ChallengeManager;
import com.tricore.monument.challenge.RelicChallenge;
import com.tricore.monument.config.Pedestal;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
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
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Relic of Unity — <b>The Gathering</b>. A live, multi-player server event rather than a grind: a required
 * number of unique players must physically stand on the Unity spots to begin, each deposits a randomly-assigned
 * offering, the group splits up to activate Bond Points across town under a timer, everyone returns to their
 * spots, and a final ritual materialises the relic. Difficulty is logistical (coordination), not combat.
 *
 * <p>State is a persisted stage machine ({@code IDLE → OFFERING → BOND_READY → BOND → RETURN → ritual}); locked
 * participant UUIDs, per-player offerings and progress survive restarts. A restart mid-timer safely drops back
 * to {@code BOND_READY} so the group can re-run the timed stage without losing their offerings.
 */
public final class UnityChallenge implements RelicChallenge, Listener {

    public static final String RELIC = "unity";

    private enum Stage { IDLE, OFFERING, BOND_READY, BOND, RETURN }

    private final ChallengeManager cm;

    private BukkitTask driver;
    private BossBar bondBar;
    private boolean registered;

    // Transient attempt state (not persisted — recomputed/rebuilt each session).
    private long bondEndMs;      // wall-clock end of the Bond timer
    private long bondPausedRemainingMs = -1; // >=0 while paused (PAUSE mode)
    private int countdown = -1;  // >=0 while a start countdown is running
    private Runnable countdownThen;

    public UnityChallenge(ChallengeManager cm) {
        this.cm = cm;
    }

    @Override
    public String relicId() {
        return RELIC;
    }

    @Override
    public String displayName() {
        return "Unity";
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void enable() {
        if (!registered) {
            Bukkit.getPluginManager().registerEvents(this, cm.plugin());
            registered = true;
        }
        // Restart safety: never resume a live timer. Drop the timed stage back to a re-startable gate.
        if (stage() == Stage.BOND) {
            cm.progress().setList(RELIC, "bondActivated", new ArrayList<>());
            setStage(Stage.BOND_READY);
        }
        // Upgrade self-heal: an OFFERING attempt from before the shared-offerings change has no offeringList —
        // rebuild it (and reset progress) so the attempt isn't soft-locked.
        if (stage() == Stage.OFFERING && offeringList().isEmpty() && !participants().isEmpty()) {
            assignOfferings(participants());
            cm.progress().setList(RELIC, "offeringsFilled", new ArrayList<>());
        }
        if (driver == null) {
            driver = Bukkit.getScheduler().runTaskTimer(cm.plugin(), this::tick, 20L, 20L); // 1s cadence
        }
    }

    @Override
    public void disable() {
        if (driver != null) {
            driver.cancel();
            driver = null;
        }
        removeBossBar();
        if (registered) {
            HandlerList.unregisterAll(this);
            registered = false;
        }
    }

    // ------------------------------------------------------------------ main driver

    private void tick() {
        if (countdown >= 0) {
            runCountdown();
            return;
        }
        switch (stage()) {
            case IDLE -> tickIdle();
            case OFFERING -> tickOffering();
            case BOND_READY -> tickBondReady();
            case BOND -> tickBond();
            case RETURN -> tickReturn();
        }
    }

    private void tickIdle() {
        List<Location> spots = spots();
        int required = requiredPlayers();
        if (spots.size() < required) return; // not enough spots configured yet
        Set<UUID> occupants = occupants(spots);
        if (occupants.size() >= required) {
            startCountdown(5, this::beginAttempt);
        }
    }

    private void tickOffering() {
        List<String> offers = offeringList();
        if (!offers.isEmpty() && offeringsFilled().size() >= offers.size()) {
            setStage(Stage.BOND_READY);
            broadcastToParticipants("<green>All offerings received! Gather on your Unity spots to begin The Bond.");
            playToParticipants("block.beacon.activate", 1f);
            cm.refreshDisplay(RELIC);
        }
    }

    private void tickBondReady() {
        long cd = bondCooldownUntil();
        if (System.currentTimeMillis() < cd) return; // retry cooldown after a failure
        List<Location> spots = spots();
        Set<UUID> ready = participantsOnSpots(spots);
        if (ready.size() >= participants().size() && !participants().isEmpty()) {
            startCountdown(3, this::beginBond);
        }
    }

    private void tickBond() {
        // PAUSE mode: if configured and someone is offline, freeze the timer.
        if ("PAUSE".equalsIgnoreCase(disconnectBehavior()) && anyParticipantOffline()) {
            if (bondPausedRemainingMs < 0) bondPausedRemainingMs = Math.max(0, bondEndMs - System.currentTimeMillis());
            bondBarUpdate(true);
            return;
        } else if (bondPausedRemainingMs >= 0) {
            bondEndMs = System.currentTimeMillis() + bondPausedRemainingMs; // resume
            bondPausedRemainingMs = -1;
        }

        long now = System.currentTimeMillis();
        if (now >= bondEndMs) {
            failBond();
            return;
        }
        List<Location> points = bondPoints();
        Set<String> active = new LinkedHashSet<>(cm.progress().getSet(RELIC, "bondActivated"));
        double r = bondRadius();
        double r2 = r * r;
        for (int i = 0; i < points.size(); i++) {
            Location pt = points.get(i);
            if (pt == null || pt.getWorld() == null) continue;
            String key = Integer.toString(i);
            if (active.contains(key)) continue;
            // ambient marker for un-activated points
            spawnMarker(pt, false);
            for (UUID id : participants()) {
                Player p = Bukkit.getPlayer(id);
                if (p == null || ChallengeManager.ignore(p) || !p.getWorld().equals(pt.getWorld())) continue;
                if (p.getLocation().distanceSquared(pt) <= r2) {
                    activateBondPoint(i, p);
                    active.add(key);
                    break;
                }
            }
        }
        if (active.size() >= points.size() && !points.isEmpty()) {
            succeedBond();
        } else {
            bondBarUpdate(false);
        }
    }

    private void tickReturn() {
        List<Location> spots = spots();
        Set<UUID> ready = participantsOnSpots(spots);
        // light + aura around returned players
        for (UUID id : ready) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.getWorld().spawnParticle(Particle.END_ROD, p.getLocation().add(0, 1, 0), 4, 0.2, 0.4, 0.2, 0.01);
        }
        if (ready.size() >= participants().size() && !participants().isEmpty()) {
            runRitual();
        }
    }

    // ------------------------------------------------------------------ stage transitions

    private void beginAttempt() {
        List<Location> spots = spots();
        List<UUID> locked = new ArrayList<>(occupants(spots));
        int required = requiredPlayers();
        if (locked.size() < required) return; // someone stepped off during the countdown
        while (locked.size() > required) locked.remove(locked.size() - 1);

        cm.progress().setList(RELIC, "participants", locked.stream().map(UUID::toString).toList());
        cm.progress().setList(RELIC, "offeringsFilled", new ArrayList<>());
        cm.progress().setList(RELIC, "bondActivated", new ArrayList<>());
        assignOfferings(locked);
        setStage(Stage.OFFERING);

        cm.announce("<newline><gradient:#FFD700:#FF88FF><b>✦ THE TRIAL OF UNITY HAS BEGUN ✦</b></gradient>"
                + "<newline><light_purple>Together, bring every offering to the Unity pedestal — <white>anyone may bring any of them:"
                + "<newline><yellow>" + remainingOfferingsSummary() + "<newline>");
        for (UUID id : locked) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            p.showTitle(Title.title(
                    Component.text("Trial of Unity"),
                    cm.mm().deserialize("<yellow>Bring offerings to the pedestal"),
                    Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(4), Duration.ofMillis(800))));
            playTo(p, "block.beacon.power_select", 1f);
        }
        cm.refreshDisplay(RELIC);
    }

    private void beginBond() {
        cm.progress().setList(RELIC, "bondActivated", new ArrayList<>());
        bondEndMs = System.currentTimeMillis() + bondTimeSeconds() * 1000L;
        bondPausedRemainingMs = -1;
        setStage(Stage.BOND);
        createBossBar();
        broadcastToParticipants("<aqua>THE BOND has begun! Split up and activate every Bond Point before time runs out!");
        playToParticipants("block.conduit.activate", 1f);
        cm.refreshDisplay(RELIC);
    }

    private void activateBondPoint(int index, Player by) {
        cm.progress().addToSet(RELIC, "bondActivated", Integer.toString(index));
        int count = cm.progress().setSize(RELIC, "bondActivated");
        int total = bondPoints().size();
        Location pt = bondPoints().get(index);
        if (pt != null && pt.getWorld() != null) {
            spawnMarker(pt, true);
            playAt(pt, "block.beacon.power_select", 1f, 1.4f);
        }
        broadcastToParticipants("<aqua>" + by.getName() + " activated a Bond Point! <white>(" + count + "/" + total + ")");
        cm.refreshDisplay(RELIC);
    }

    private void succeedBond() {
        removeBossBar();
        setStage(Stage.RETURN);
        for (Location pt : bondPoints()) {
            if (pt != null && pt.getWorld() != null) {
                pt.getWorld().spawnParticle(Particle.END_ROD, pt.clone().add(0, 1, 0), 30, 0.3, 0.6, 0.3, 0.05);
            }
        }
        broadcastToParticipants("<green>The Bond is forged! Return to the Monument and take your places.");
        playToParticipants("ui.toast.challenge_complete", 1f);
        cm.refreshDisplay(RELIC);
    }

    private void failBond() {
        removeBossBar();
        long cooldown = bondRetryCooldownSeconds() * 1000L;
        cm.progress().setString(RELIC, "bondCooldownUntil", Long.toString(System.currentTimeMillis() + cooldown));
        cm.progress().setList(RELIC, "bondActivated", new ArrayList<>());
        setStage(Stage.BOND_READY); // offerings preserved — the group may retry after the cooldown
        broadcastToParticipants("<red>Time expired — The Bond was not completed. Regroup on your spots to try again"
                + " (offerings kept).");
        playToParticipants("block.beacon.deactivate", 1f);
        cm.refreshDisplay(RELIC);
    }

    private void runRitual() {
        // Freeze the stage during the short cinematic so tick() doesn't re-enter.
        setStage(Stage.IDLE);
        Location center = ritualCenter();
        List<Location> spots = spots();
        final int[] t = {0};
        final int duration = 100; // 5s at 2 ticks/step
        BukkitTask[] holder = new BukkitTask[1];
        holder[0] = Bukkit.getScheduler().runTaskTimer(cm.plugin(), () -> {
            t[0]++;
            if (center != null && center.getWorld() != null) {
                World w = center.getWorld();
                for (Location spot : spots) {
                    if (spot == null || spot.getWorld() == null || !spot.getWorld().equals(w)) continue;
                    drawLine(spot.clone().add(0, 1, 0), center.clone().add(0, 1, 0), 0.35);
                }
                w.spawnParticle(Particle.END_ROD, center.clone().add(0, 1.2, 0), 6, 0.1, 0.2, 0.1, 0.02);
            }
            if (t[0] >= duration) {
                holder[0].cancel();
                finishRitual(center);
            }
        }, 0L, 2L);
    }

    private void finishRitual(Location center) {
        if (center != null && center.getWorld() != null) {
            center.getWorld().spawnParticle(Particle.FIREWORK, center.clone().add(0, 1.2, 0), 40, 0.5, 0.8, 0.5, 0.15);
            center.getWorld().spawnParticle(Particle.END_ROD, center.clone().add(0, 1.2, 0), 60, 0.5, 0.8, 0.5, 0.2);
            playAt(center, "block.beacon.activate", 1f, 0.8f);
        }
        cm.announce("<newline><gradient:#FFD700:#FF88FF><b>✦ UNITY ACHIEVED ✦</b></gradient>"
                + "<newline><light_purple>The players stood together and completed The Gathering."
                + "<newline><yellow>The Relic of Unity has awakened — carry it to the Monument.<newline>");
        Player trigger = firstOnlineParticipant();
        cm.onObjectiveComplete(RELIC, trigger); // awards exactly once (dup-guarded), fires events, refreshes displays
    }

    // ------------------------------------------------------------------ interaction: offering deposit

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDeposit(PlayerInteractEvent event) {
        if (stage() != Stage.OFFERING) return;
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) return;
        if (event.getClickedBlock() == null) return;
        Pedestal ped = cm.monument().pedestalAt(event.getClickedBlock().getLocation());
        if (ped == null || !RELIC.equals(ped.relicId())) return;

        Player p = event.getPlayer();
        if (ChallengeManager.ignore(p)) return; // spectators don't participate
        // Open to ANY non-spectator player — not just the locked participants. The owner wants anyone able to
        // contribute to the shrine so the attempt is never stalled by who happened to lock in on the spots.
        event.setCancelled(true); // this is a Unity deposit, not a normal block use

        // Shared pool: fulfil the first still-needed offering this player can actually afford, so no single
        // assigned player can stall the group — anyone can cover any remaining offering.
        List<String> offers = offeringList();
        Set<String> filled = offeringsFilled();
        int chosen = -1;
        Material chosenMat = null;
        int chosenAmt = 0;
        for (int i = 0; i < offers.size(); i++) {
            if (filled.contains(Integer.toString(i))) continue;
            String[] parts = offers.get(i).split(":");
            Material mat;
            int need;
            try {
                mat = Material.valueOf(parts[0]);
                need = Integer.parseInt(parts[1]);
            } catch (Exception e) {
                continue;
            }
            if (p.getInventory().containsAtLeast(new ItemStack(mat), need)) {
                chosen = i;
                chosenMat = mat;
                chosenAmt = need;
                break;
            }
        }
        if (chosen < 0) {
            String remaining = remainingOfferingsSummary();
            p.sendMessage(cm.mm().deserialize(remaining.isEmpty()
                    ? "<green>All offerings are already made."
                    : "<red>The Monument still needs (bring any): <yellow>" + remaining));
            return;
        }
        p.getInventory().removeItem(new ItemStack(chosenMat, chosenAmt)); // consumed — sacrificed to the Monument
        cm.progress().addToSet(RELIC, "offeringsFilled", Integer.toString(chosen));
        p.sendMessage(cm.mm().deserialize("<green>✦ Offering accepted: <white>" + chosenAmt + "x " + pretty(chosenMat.name())));
        Location dl = ped.particleLocation() != null ? ped.particleLocation() : event.getClickedBlock().getLocation();
        if (dl.getWorld() != null) {
            dl.getWorld().spawnParticle(Particle.END_ROD, dl.clone().add(0, 1, 0), 20, 0.3, 0.5, 0.3, 0.05);
            playAt(dl, "block.amethyst_block.resonate", 1f, 1.2f);
        }
        int done = offeringsFilled().size();
        broadcastToParticipants("<light_purple>" + p.getName() + " made an offering. <white>(" + done + "/"
                + offers.size() + ")");
        cm.refreshDisplay(RELIC);
    }

    // ------------------------------------------------------------------ disconnect handling

    @EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent event) {
        if (stage() == Stage.IDLE) return;
        if (!participants().contains(event.getPlayer().getUniqueId())) return;
        String mode = disconnectBehavior();
        if ("FAIL".equalsIgnoreCase(mode)) {
            broadcastToParticipants("<red>" + event.getPlayer().getName()
                    + " disconnected — the Unity attempt has failed.");
            abortAttempt();
        }
        // PAUSE is handled in tickBond(); CONTINUE needs nothing (they simply can't act while offline).
    }

    // ------------------------------------------------------------------ admin

    @Override
    public boolean isObjectiveComplete() {
        return cm.progress().isComplete(RELIC);
    }

    @Override
    public void forceComplete() {
        cm.onObjectiveComplete(RELIC, null);
    }

    @Override
    public void reset() {
        abortAttempt();
        removeBossBar();
        // progress wiped by the manager
    }

    /** Admin: force the current attempt to a stage (testing). */
    public void adminStage(int s) {
        switch (s) {
            case 1 -> {
                if (participants().isEmpty()) seedTestParticipants();
                setStage(Stage.OFFERING);
            }
            case 2 -> {
                if (participants().isEmpty()) seedTestParticipants();
                beginBond();
            }
            case 3 -> {
                if (participants().isEmpty()) seedTestParticipants();
                setStage(Stage.RETURN);
            }
            default -> abortAttempt();
        }
        cm.refreshDisplay(RELIC);
    }

    /** Admin: attempt to start the trial immediately (if spots are occupied). */
    public void adminStart() {
        if (stage() == Stage.IDLE) startCountdown(3, this::beginAttempt);
    }

    private void seedTestParticipants() {
        List<UUID> ids = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            ids.add(p.getUniqueId());
            if (ids.size() >= requiredPlayers()) break;
        }
        cm.progress().setList(RELIC, "participants", ids.stream().map(UUID::toString).toList());
        cm.progress().setList(RELIC, "offeringsFilled", new ArrayList<>());
        cm.progress().setList(RELIC, "bondActivated", new ArrayList<>());
        assignOfferings(ids);
    }

    private void abortAttempt() {
        setStage(Stage.IDLE);
        cm.progress().setList(RELIC, "participants", new ArrayList<>());
        cm.progress().setList(RELIC, "offeringsFilled", new ArrayList<>());
        cm.progress().setList(RELIC, "offeringList", new ArrayList<>());
        cm.progress().setList(RELIC, "bondActivated", new ArrayList<>());
        countdown = -1;
        countdownThen = null;
        cm.refreshDisplay(RELIC);
    }

    // ------------------------------------------------------------------ progress / status

    @Override
    public int progressCurrent() {
        return switch (stage()) {
            case OFFERING -> offeringsFilled().size();
            case BOND -> cm.progress().setSize(RELIC, "bondActivated");
            case RETURN -> participantsOnSpots(spots()).size();
            default -> Math.min(participants().size(), requiredPlayers());
        };
    }

    @Override
    public int progressTarget() {
        return switch (stage()) {
            case BOND -> Math.max(1, bondPoints().size());
            default -> Math.max(1, requiredPlayers());
        };
    }

    @Override
    public List<Component> statusLines(boolean reveal) {
        List<Component> out = new ArrayList<>();
        out.add(cm.mm().deserialize("<gray>" + cm.howTo(RELIC)));
        out.add(cm.mm().deserialize("<white>Required players: <aqua>" + requiredPlayers()
                + "</aqua>  ·  Spots: <aqua>" + spots().size() + "</aqua>  ·  Bond Points: <aqua>" + bondPoints().size()));
        Stage st = stage();
        out.add(cm.mm().deserialize("<white>Current stage: <light_purple>" + st));
        switch (st) {
            case OFFERING -> {
                List<String> offers = offeringList();
                Set<String> filled = offeringsFilled();
                out.add(cm.mm().deserialize("<gray>Anyone in the group may bring any of these ("
                        + filled.size() + "/" + offers.size() + "):"));
                for (int i = 0; i < offers.size(); i++) {
                    boolean done = filled.contains(Integer.toString(i));
                    out.add(cm.mm().deserialize((done ? "<green>✓ " : "<red>✗ ") + prettyOffering(offers.get(i))));
                }
            }
            case BOND -> out.add(cm.mm().deserialize("<aqua>Bond Points: " + cm.progress().setSize(RELIC, "bondActivated")
                    + " / " + bondPoints().size() + "  ·  time-limited"));
            case RETURN -> out.add(cm.mm().deserialize("<yellow>Return to the Monument: "
                    + participantsOnSpots(spots()).size() + " / " + participants().size() + " ready"));
            default -> out.add(cm.mm().deserialize("<gray>Stand on all Unity spots with " + requiredPlayers()
                    + " unique players to begin."));
        }
        return out;
    }

    // ------------------------------------------------------------------ countdown helper

    private void startCountdown(int seconds, Runnable then) {
        countdown = seconds;
        countdownThen = then;
    }

    private void runCountdown() {
        if (countdown <= 0) {
            Runnable then = countdownThen;
            countdown = -1;
            countdownThen = null;
            if (then != null) then.run();
            return;
        }
        // Abort the pre-attempt countdown if the spots empty out.
        if (stage() == Stage.IDLE && occupants(spots()).size() < requiredPlayers()) {
            countdown = -1;
            countdownThen = null;
            return;
        }
        for (Player p : nearbyParticipantsOrOccupants()) {
            p.showTitle(Title.title(
                    cm.mm().deserialize("<gradient:#FFD700:#FF88FF><b>" + countdown + "</b></gradient>"),
                    Component.empty(),
                    Title.Times.times(Duration.ofMillis(0), Duration.ofMillis(900), Duration.ofMillis(200))));
            playTo(p, "block.note_block.pling", 1f);
        }
        countdown--;
    }

    // ------------------------------------------------------------------ boss bar

    private void createBossBar() {
        removeBossBar();
        bondBar = BossBar.bossBar(Component.text("The Bond"), 1f, BossBar.Color.BLUE, BossBar.Overlay.PROGRESS);
        for (UUID id : participants()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.showBossBar(bondBar);
        }
    }

    private void bondBarUpdate(boolean paused) {
        if (bondBar == null) return;
        int total = bondPoints().size();
        int done = cm.progress().setSize(RELIC, "bondActivated");
        long remaining = paused && bondPausedRemainingMs >= 0 ? bondPausedRemainingMs
                : Math.max(0, bondEndMs - System.currentTimeMillis());
        float frac = bondTimeSeconds() <= 0 ? 0 : Math.max(0f, Math.min(1f, remaining / (bondTimeSeconds() * 1000f)));
        long secs = remaining / 1000;
        bondBar.progress(frac);
        bondBar.name(cm.mm().deserialize("<aqua>The Bond <white>" + done + "/" + total + "</white>  "
                + (paused ? "<gray>(paused)" : "<yellow>" + (secs / 60) + ":" + String.format(Locale.ROOT, "%02d", secs % 60))));
        // keep it shown to any participant who (re)joined
        for (UUID id : participants()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.showBossBar(bondBar);
        }
    }

    private void removeBossBar() {
        if (bondBar == null) return;
        for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bondBar);
        bondBar = null;
    }

    // ------------------------------------------------------------------ particles

    private void spawnMarker(Location pt, boolean activated) {
        if (pt.getWorld() == null) return;
        Particle particle = activated ? Particle.HAPPY_VILLAGER : Particle.SOUL_FIRE_FLAME;
        pt.getWorld().spawnParticle(particle, pt.clone().add(0, 1, 0), activated ? 25 : 6,
                0.3, 0.6, 0.3, activated ? 0.1 : 0.01);
    }

    private void drawLine(Location a, Location b, double step) {
        if (a.getWorld() == null || !a.getWorld().equals(b.getWorld())) return;
        double dist = a.distance(b);
        int points = (int) Math.min(40, Math.max(1, dist / step));
        for (int i = 0; i <= points; i++) {
            double f = (double) i / points;
            double x = a.getX() + (b.getX() - a.getX()) * f;
            double y = a.getY() + (b.getY() - a.getY()) * f;
            double z = a.getZ() + (b.getZ() - a.getZ()) * f;
            a.getWorld().spawnParticle(Particle.END_ROD, x, y, z, 1, 0, 0, 0, 0);
        }
    }

    // ------------------------------------------------------------------ participants / occupancy

    private Set<UUID> occupants(List<Location> spots) {
        Set<UUID> out = new LinkedHashSet<>();
        double r = spotRadius();
        double r2 = r * r;
        for (Location spot : spots) {
            if (spot == null || spot.getWorld() == null) continue;
            for (Player p : spot.getWorld().getPlayers()) {
                if (ChallengeManager.ignore(p)) continue; // spectators don't occupy Unity spots
                if (p.getLocation().distanceSquared(spot) <= r2) {
                    out.add(p.getUniqueId());
                    break; // one player per spot
                }
            }
        }
        return out;
    }

    private Set<UUID> participantsOnSpots(List<Location> spots) {
        Set<UUID> occ = occupants(spots);
        occ.retainAll(participants());
        return occ;
    }

    private List<UUID> participants() {
        List<UUID> out = new ArrayList<>();
        for (String s : cm.progress().getList(RELIC, "participants")) {
            try {
                out.add(UUID.fromString(s));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return out;
    }

    /** Indices (as strings) of offerings from {@link #offeringList()} that have been fulfilled by anyone. */
    private Set<String> offeringsFilled() {
        return cm.progress().getSet(RELIC, "offeringsFilled");
    }

    private boolean anyParticipantOffline() {
        for (UUID id : participants()) {
            if (Bukkit.getPlayer(id) == null) return true;
        }
        return false;
    }

    private Player firstOnlineParticipant() {
        for (UUID id : participants()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) return p;
        }
        return null;
    }

    private List<Player> nearbyParticipantsOrOccupants() {
        List<Player> out = new ArrayList<>();
        if (!participants().isEmpty()) {
            for (UUID id : participants()) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) out.add(p);
            }
        } else {
            for (UUID id : occupants(spots())) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) out.add(p);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ offerings

    /** Builds the shared list of required offerings (one entry per participant slot). Any participant may fill any. */
    private void assignOfferings(List<UUID> ids) {
        List<String> pool = offeringPool();
        List<String> chosen = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            // Deterministic-but-varied: pick by (index + participant hash) so no RNG API is needed.
            chosen.add(pool.get(Math.floorMod(ids.get(i).hashCode() + i, pool.size())));
        }
        cm.progress().setList(RELIC, "offeringList", chosen);
    }

    /** The shared set of required offerings ("MAT:amount" strings), indexed by position. */
    private List<String> offeringList() {
        return cm.progress().getList(RELIC, "offeringList");
    }

    /** Comma-joined list of offerings not yet fulfilled (for messages/titles). */
    private String remainingOfferingsSummary() {
        List<String> offers = offeringList();
        Set<String> filled = offeringsFilled();
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < offers.size(); i++) {
            if (!filled.contains(Integer.toString(i))) parts.add(prettyOffering(offers.get(i)));
        }
        return String.join(", ", parts);
    }

    /** Builds the offering pool from config (material + resolved amount within [min,max]) or defaults. */
    private List<String> offeringPool() {
        List<String> out = new ArrayList<>();
        ConfigurationSection c = cm.challengeConfig(RELIC);
        List<?> list = c != null ? c.getList("offerings") : null;
        if (list != null) {
            for (Object o : list) {
                if (!(o instanceof java.util.Map<?, ?> m)) continue;
                Object matO = m.get("material");
                if (matO == null) continue;
                Material mat;
                try {
                    mat = Material.valueOf(String.valueOf(matO).toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    continue;
                }
                int min = m.get("min") instanceof Number n ? n.intValue() : 16;
                int max = m.get("max") instanceof Number n ? n.intValue() : Math.max(min, 32);
                int amount = min >= max ? min : min + Math.floorMod(mat.name().hashCode(), (max - min + 1));
                out.add(mat.name() + ":" + Math.max(1, amount));
            }
        }
        return out.isEmpty() ? defaultOfferings() : out;
    }

    private static List<String> defaultOfferings() {
        return List.of(
                "IRON_INGOT:24", "GOLD_INGOT:12", "REDSTONE:32", "LAPIS_LAZULI:24", "AMETHYST_SHARD:16",
                "COPPER_INGOT:32", "COAL:32", "QUARTZ:24", "GLOWSTONE_DUST:16", "OAK_LOG:48", "COOKED_BEEF:24");
    }

    private static String prettyOffering(String off) {
        if (off == null) return "an offering";
        String[] p = off.split(":");
        if (p.length < 2) return off;
        return p[1] + "x " + pretty(p[0]);
    }

    // ------------------------------------------------------------------ config accessors

    private ConfigurationSection cfg() {
        return cm.challengeConfig(RELIC);
    }

    private int requiredPlayers() {
        ConfigurationSection c = cfg();
        return Math.max(1, c != null ? c.getInt("required-players", 8) : 8);
    }

    private int bondTimeSeconds() {
        ConfigurationSection c = cfg();
        return Math.max(10, c != null ? c.getInt("bond-time-seconds", 180) : 180);
    }

    private int bondRetryCooldownSeconds() {
        ConfigurationSection c = cfg();
        return Math.max(0, c != null ? c.getInt("bond-retry-cooldown-seconds", 60) : 60);
    }

    private double bondRadius() {
        ConfigurationSection c = cfg();
        return Math.max(1.0, c != null ? c.getDouble("bond-activation-radius", 2.5) : 2.5);
    }

    private double spotRadius() {
        ConfigurationSection c = cfg();
        return Math.max(0.5, c != null ? c.getDouble("spot-radius", 1.5) : 1.5);
    }

    private String disconnectBehavior() {
        ConfigurationSection c = cfg();
        return c != null ? c.getString("disconnect-behavior", "CONTINUE") : "CONTINUE";
    }

    private long bondCooldownUntil() {
        try {
            return Long.parseLong(cm.progress().getString(RELIC, "bondCooldownUntil", "0"));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private List<Location> spots() {
        return readLocations("spots");
    }

    private List<Location> bondPoints() {
        return readLocations("bond-points");
    }

    private List<Location> readLocations(String key) {
        List<Location> out = new ArrayList<>();
        ConfigurationSection c = cfg();
        if (c == null) return out;
        List<?> list = c.getList(key);
        if (list == null) return out;
        for (Object o : list) {
            if (!(o instanceof java.util.Map<?, ?> m)) continue;
            Object w = m.get("world");
            if (w == null) continue;
            World world = Bukkit.getWorld(String.valueOf(w));
            if (world == null) continue;
            out.add(new Location(world, dbl(m.get("x")), dbl(m.get("y")), dbl(m.get("z"))));
        }
        return out;
    }

    private Location ritualCenter() {
        Pedestal ped = cm.monument().config().pedestal(RELIC);
        if (ped != null && ped.particleLocation() != null) return ped.particleLocation();
        if (ped != null && ped.displayLocation() != null) return ped.displayLocation();
        return cm.config().core().location();
    }

    // ------------------------------------------------------------------ small utils

    private Stage stage() {
        try {
            return Stage.valueOf(cm.progress().getString(RELIC, "stage", "IDLE"));
        } catch (IllegalArgumentException e) {
            return Stage.IDLE;
        }
    }

    private void setStage(Stage s) {
        cm.progress().setString(RELIC, "stage", s.name());
    }

    private void broadcastToParticipants(String mini) {
        Component c = cm.mm().deserialize(mini);
        for (UUID id : participants()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.sendMessage(c);
        }
    }

    private void playToParticipants(String key, float vol) {
        for (UUID id : participants()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) playTo(p, key, vol);
        }
    }

    private void playTo(Player p, String key, float vol) {
        try {
            p.playSound(net.kyori.adventure.sound.Sound.sound(
                    net.kyori.adventure.key.Key.key(key), net.kyori.adventure.sound.Sound.Source.MASTER, vol, 1f));
        } catch (Throwable ignored) {
        }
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

    private String nameOf(UUID id) {
        Player p = Bukkit.getPlayer(id);
        if (p != null) return p.getName();
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n != null ? n : id.toString().substring(0, 8);
    }

    private static double dbl(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0.0;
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
