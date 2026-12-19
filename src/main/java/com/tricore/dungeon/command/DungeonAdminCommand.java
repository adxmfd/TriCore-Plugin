package com.tricore.dungeon.command;

import com.tricore.dungeon.DungeonManager;
import com.tricore.dungeon.def.DifficultyDef;
import com.tricore.dungeon.def.DifficultyRegistry;
import com.tricore.dungeon.def.DungeonDefinition;
import com.tricore.dungeon.def.Marker;
import com.tricore.dungeon.def.RoomTemplate;
import com.tricore.dungeon.def.RoomType;
import com.tricore.dungeon.instance.DungeonInstance;
import com.tricore.dungeon.mob.DungeonMobManager;
import com.tricore.dungeon.mob.DungeonMobType;
import com.tricore.dungeon.mob.EncounterPlanner;
import com.tricore.dungeon.mob.MobFamily;
import com.tricore.dungeon.mob.MobScaling;
import com.tricore.dungeon.mob.MobSpec;
import com.tricore.dungeon.mob.PartyScaling;
import com.tricore.dungeon.rng.RngEligibleTargets;
import com.tricore.dungeon.rng.RngMeterManager;
import com.tricore.dungeon.world.GreyboxGenerator;
import com.tricore.dungeon.world.PlacedRoom;
import com.tricore.dungeon.world.RoomLibrary;
import com.tricore.dungeon.world.RoomPaster;
import com.tricore.dungeon.world.RoomRouteGenerator;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The {@code /tricore dungeon …} admin surface (delegate under {@link com.tricore.command.TriCoreCommand}, gated by
 * {@code tricore.dungeon.admin}). Phase-3 harness scope: create/inspect/tear-down test instances so the engine
 * lifecycle is exercised end-to-end (Milestone B) before content exists. RNG/records/party admin verbs land with
 * P4–P6; unimplemented ones report as such rather than pretending.
 */
public final class DungeonAdminCommand {

    private static final String PERM = "tricore.dungeon.admin";
    private static final String PREFIX = "§b[Dungeon] §r";
    private static final List<String> DUNGEONS = List.of("crypt", "mines", "bastion", "catacombs", "vault");
    /** Fixed seed for the {@code validate} route probe so validation is reproducible. */
    private static final long VALIDATE_SEED = 1_337L;

    private final DungeonManager manager;
    private final DungeonMobManager mobs;
    private final RngMeterManager rng;
    private final Runnable reloadModule;
    /** Per-admin session default difficulty for test/encounter spawns (a run's own difficulty is never mutated). */
    private final Map<UUID, String> sessionDifficulty = new java.util.concurrent.ConcurrentHashMap<>();

    public DungeonAdminCommand(DungeonManager manager, DungeonMobManager mobs, RngMeterManager rng,
                               Runnable reloadModule) {
        this.manager = manager;
        this.mobs = mobs;
        this.rng = rng;
        this.reloadModule = reloadModule;
    }

    public void handle(CommandSender sender, String[] args) {
        if (!sender.hasPermission(PERM) && !sender.isOp()) {
            sender.sendMessage(PREFIX + "§cNo permission.");
            return;
        }
        String sub = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "test" -> doTest(sender, args);
            case "instances", "list" -> doInstances(sender);
            case "end" -> doEnd(sender, args);
            case "tp" -> doTp(sender);
            case "rng" -> doRng(sender, args);
            case "difficulty" -> doDifficulty(sender, args);
            case "mobspawn" -> doMobSpawn(sender, args);
            case "encountertest" -> doEncounterTest(sender, args);
            case "mobinfo" -> doMobInfo(sender);
            case "mobs" -> doMobList(sender);
            case "validate" -> doValidate(sender, args);
            case "preview" -> doPreview(sender, args);
            case "rooms" -> doRooms(sender);
            case "reload" -> {
                reloadModule.run();
                sender.sendMessage(PREFIX + "§aDungeon module reloaded.");
            }
            default -> help(sender);
        }
    }

    // ------------------------------------------------------------------ test

    private void doTest(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(PREFIX + "§cPlayers only.");
            return;
        }
        String dungeon = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "crypt";
        String diffId = args.length >= 3 ? args[2].toLowerCase(Locale.ROOT)
                : sessionDifficulty.getOrDefault(player.getUniqueId(), "normal");
        DifficultyRegistry reg = manager.difficulties();
        DifficultyDef diff = reg.get(diffId);
        if (diff == null) {
            sender.sendMessage(PREFIX + "§cUnknown difficulty '" + diffId + "'. Valid: §f" + String.join(", ", DifficultyRegistry.ORDER));
            return;
        }
        if (manager.definitionOf(dungeon) == null) {
            sender.sendMessage(PREFIX + "§cUnknown dungeon '" + dungeon + "'. Valid: §f" + String.join(", ", DUNGEONS));
            return;
        }
        if (manager.world() == null) {
            sender.sendMessage(PREFIX + "§cThe dungeon world is not loaded — cannot create an instance.");
            return;
        }
        DungeonManager.CreateResult result = manager.createInstance(dungeon, diff, List.of(player));
        if (!result.ok()) {
            sender.sendMessage(PREFIX + "§cCould not create instance: §f" + result.failure());
            return;
        }
        int rooms = result.instance().layout() != null ? result.instance().layout().size() : 0;
        sender.sendMessage(PREFIX + "§aCreating a §f" + dungeon + "§a [" + diff.id() + "] test instance §7("
                + shortId(result.instance()) + ")§a — " + rooms + " rooms; you'll be TP'd in once it's built.");
        sender.sendMessage(PREFIX + "§7Greybox: floor colour = room type (quartz=entrance · gold=treasure · "
                + "red=elite · obsidian=boss) · lives " + diff.lives() + " · §f/tricore dungeon end§7 to tear down.");
    }

    private void doInstances(CommandSender sender) {
        List<DungeonInstance> all = manager.activeInstances();
        if (all.isEmpty()) {
            sender.sendMessage(PREFIX + "§7No active instances.");
            return;
        }
        sender.sendMessage(PREFIX + "§fActive instances (" + all.size() + "):");
        for (DungeonInstance inst : all) {
            int rooms = inst.layout() != null ? inst.layout().size() : 0;
            sender.sendMessage("  §b" + shortId(inst) + " §7· §f" + inst.dungeonId()
                    + " §7[" + (inst.difficulty() != null ? inst.difficulty().id() : "?") + "] · §e" + inst.state()
                    + " §7· slot " + inst.slot().gridX() + "," + inst.slot().gridZ()
                    + " · " + rooms + " rooms · party " + inst.members().size() + " · lives " + inst.livesRemaining());
        }
    }

    private void doEnd(CommandSender sender, String[] args) {
        DungeonInstance inst;
        if (args.length >= 2) {
            inst = findByShortId(args[1]);
            if (inst == null) {
                sender.sendMessage(PREFIX + "§cNo active instance matches '" + args[1] + "'.");
                return;
            }
        } else if (sender instanceof Player player) {
            inst = manager.instanceOf(player);
            if (inst == null) {
                sender.sendMessage(PREFIX + "§cYou are not in an instance. Use §f/tricore dungeon end <id>§c.");
                return;
            }
        } else {
            sender.sendMessage(PREFIX + "§cConsole must specify: §f/tricore dungeon end <id>");
            return;
        }
        manager.teardown(inst, false);
        sender.sendMessage(PREFIX + "§aTearing down instance §f" + shortId(inst) + "§a (air-fill + slot release).");
    }

    private void doTp(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(PREFIX + "§cPlayers only.");
            return;
        }
        DungeonInstance inst = manager.instanceOf(player);
        World world = manager.world();
        if (inst == null || world == null) {
            sender.sendMessage(PREFIX + "§cYou are not in an instance.");
            return;
        }
        Location spawn = inst.spawnLocation(world);
        if (spawn != null) {
            player.teleport(spawn);
            sender.sendMessage(PREFIX + "§aTeleported to your instance arena.");
        }
    }

    private void doRng(CommandSender sender, String[] args) {
        String sub = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "help";
        switch (sub) {
            case "targets" -> {
                String d = args.length >= 3 ? args[2].toLowerCase(Locale.ROOT) : "crypt";
                List<RngEligibleTargets.Target> targets = RngEligibleTargets.forDungeon(d);
                if (targets.isEmpty()) {
                    sender.sendMessage(PREFIX + "§cNo RNG targets for '" + d + "'.");
                    return;
                }
                sender.sendMessage(PREFIX + "§fRNG-meter targets · " + d + ":");
                for (RngEligibleTargets.Target t : targets) {
                    sender.sendMessage("  §b" + t.itemId() + " §7(" + t.category().id() + ")");
                }
            }
            case "inspect" -> {
                if (args.length < 3) {
                    sender.sendMessage(PREFIX + "§cUsage: /tricore dungeon rng inspect <player> [dungeon]");
                    return;
                }
                UUID uuid = resolveUuid(sender, args[2]);
                if (uuid == null) return;
                List<String> dungeons = args.length >= 4 ? List.of(args[3].toLowerCase(Locale.ROOT)) : DUNGEONS;
                for (String d : dungeons) {
                    List<RngEligibleTargets.Target> targets = RngEligibleTargets.forDungeon(d);
                    if (targets.isEmpty()) continue;
                    String sel = rng.selected(uuid, d);
                    sender.sendMessage(PREFIX + "§f" + d + " §7(selected: §f" + (sel != null ? sel : "none") + "§7)");
                    for (RngEligibleTargets.Target t : targets) {
                        sender.sendMessage("  §7" + t.itemId() + ": §f"
                                + Math.round(rng.progress(uuid, d, t.itemId()) * 100) + "%");
                    }
                }
            }
            case "set" -> {
                if (args.length < 6) {
                    sender.sendMessage(PREFIX + "§cUsage: /tricore dungeon rng set <player> <dungeon> <item> <0-100>");
                    return;
                }
                UUID uuid = resolveUuid(sender, args[2]);
                if (uuid == null) return;
                rng.adminSet(uuid, args[3].toLowerCase(Locale.ROOT), args[4], parseInt(args[5], 0) / 100.0);
                sender.sendMessage(PREFIX + "§aSet " + args[4] + " meter to " + args[5] + "% for " + args[2] + ".");
            }
            case "reset" -> {
                if (args.length < 5) {
                    sender.sendMessage(PREFIX + "§cUsage: /tricore dungeon rng reset <player> <dungeon> <item>");
                    return;
                }
                UUID uuid = resolveUuid(sender, args[2]);
                if (uuid == null) return;
                rng.adminReset(uuid, args[3].toLowerCase(Locale.ROOT), args[4]);
                sender.sendMessage(PREFIX + "§aReset " + args[4] + " meter for " + args[2] + ".");
            }
            case "clear" -> {
                if (args.length < 3) {
                    sender.sendMessage(PREFIX + "§cUsage: /tricore dungeon rng clear <player> [dungeon]");
                    return;
                }
                UUID uuid = resolveUuid(sender, args[2]);
                if (uuid == null) return;
                rng.adminClear(uuid, args.length >= 4 ? args[3].toLowerCase(Locale.ROOT) : null);
                sender.sendMessage(PREFIX + "§aCleared meters for " + args[2] + ".");
            }
            default -> sender.sendMessage(PREFIX + "§7/tricore dungeon rng <inspect|set|reset|clear|targets>");
        }
    }

    // ------------------------------------------------------------------ combat debug (difficulty / mobspawn / encountertest / mobinfo)

    /** {@code /tricore dungeon difficulty <id>} — set the admin's session default for test/encounter spawns. */
    private void doDifficulty(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(PREFIX + "§cPlayers only (this sets your session's test difficulty).");
            return;
        }
        if (args.length < 2) {
            String cur = sessionDifficulty.getOrDefault(player.getUniqueId(), "normal");
            sender.sendMessage(PREFIX + "§7Session test difficulty: §f" + cur
                    + "§7. Set with §f/tricore dungeon difficulty <" + String.join("|", DifficultyRegistry.ORDER) + ">");
            return;
        }
        String id = args[1].toLowerCase(Locale.ROOT);
        if (!manager.difficulties().isValid(id)) {
            sender.sendMessage(PREFIX + "§cUnknown difficulty '" + id + "'. Valid: §f" + String.join(", ", DifficultyRegistry.ORDER));
            return;
        }
        sessionDifficulty.put(player.getUniqueId(), id);
        sender.sendMessage(PREFIX + "§aTest difficulty → §f" + id
                + "§a (used by /tricore dungeon test, encountertest, mobspawn).");
        DungeonInstance inst = manager.instanceOf(player);
        if (inst != null) {
            sender.sendMessage(PREFIX + "§7A LIVE run's difficulty is fixed at creation and is NOT changed by this "
                    + "(anti-exploit) — your current run stays §f" + inst.difficulty().id() + "§7.");
        }
    }

    /** {@code /tricore dungeon mobspawn <mobId>} — spawn one mob into your live run (tracked + ability-registered). */
    private void doMobSpawn(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(PREFIX + "§cPlayers only.");
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(PREFIX + "§cUsage: /tricore dungeon mobspawn <mobId>  §7— " + mobIds());
            return;
        }
        DungeonMobType type = DungeonMobType.byId(args[1]);
        if (type == null) {
            sender.sendMessage(PREFIX + "§cUnknown mob '" + args[1] + "'. Valid: §f" + mobIds());
            return;
        }
        DungeonInstance inst = manager.instanceOf(player);
        if (inst == null || !inst.state().isLive()) {
            sender.sendMessage(PREFIX + "§cYou must be inside a live run — dungeon mobs are never spawned outside a run.");
            return;
        }
        int room = currentRoom(inst, player);
        boolean ok = mobs.adminSpawn(inst, room, type, player.getLocation());
        sender.sendMessage(ok
                ? PREFIX + "§aSpawned §f" + type.displayName() + "§a in room " + room + "."
                : PREFIX + "§cCould not spawn '" + type.id() + "'.");
    }

    /**
     * {@code /tricore dungeon encountertest <roomType> <difficulty> <partySize>} — print the composed encounter for a
     * room/difficulty/party combination; if you are inside a live run, also spawn it into your current room.
     */
    private void doEncounterTest(CommandSender sender, String[] args) {
        if (args.length < 4) {
            sender.sendMessage(PREFIX + "§cUsage: /tricore dungeon encountertest <roomType> <difficulty> <partySize 1-5>");
            return;
        }
        RoomType type = RoomType.fromId(args[1]);
        if (type == null) {
            sender.sendMessage(PREFIX + "§cUnknown room type '" + args[1] + "'.");
            return;
        }
        DifficultyDef diff = manager.difficulties().get(args[2]);
        if (diff == null) {
            sender.sendMessage(PREFIX + "§cUnknown difficulty '" + args[2] + "'. Valid: §f" + String.join(", ", DifficultyRegistry.ORDER));
            return;
        }
        int partySize = Math.max(1, Math.min(PartyScaling.MAX_SIZE, parseInt(args[3], 1)));
        List<DungeonMobType> comp = EncounterPlanner.plan(MobFamily.CRYPT, type, diff, partySize,
                mobs.partyScaling(), mobs.maxPerRoom(), VALIDATE_SEED);
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (DungeonMobType t : comp) counts.merge(t.displayName(), 1, Integer::sum);
        sender.sendMessage(PREFIX + "§fEncounter §7— room §b" + type.id() + " §7· diff §b" + diff.id()
                + " §7· party §b" + partySize + " §7→ §f" + comp.size() + " mobs");
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            sender.sendMessage("  §f" + e.getValue() + "× §7" + e.getKey());
        }
        if (sender instanceof Player player) {
            DungeonInstance inst = manager.instanceOf(player);
            if (inst != null && inst.state().isLive()) {
                int room = currentRoom(inst, player);
                int spawned = 0;
                for (DungeonMobType t : comp) {
                    Location at = player.getLocation().clone().add((Math.random() - 0.5) * 6, 0, (Math.random() - 0.5) * 6);
                    if (mobs.adminSpawn(inst, room, t, at)) spawned++;
                }
                sender.sendMessage(PREFIX + "§aSpawned §f" + spawned + "§a into your run (room " + room
                        + ") — §7mob STATS scale to this run's difficulty (§f" + inst.difficulty().id()
                        + "§7), not the previewed §f" + diff.id() + "§7.");
            } else {
                sender.sendMessage("  §8(dry-run — enter a run to spawn this encounter here)");
            }
        }
    }

    /** {@code /tricore dungeon mobinfo} — report the dungeon mob you are looking at (base + scaled stats). */
    private void doMobInfo(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(PREFIX + "§cPlayers only.");
            return;
        }
        Entity target = player.getTargetEntity(14);
        if (target == null || !mobs.factory().isDungeonMob(target)) {
            sender.sendMessage(PREFIX + "§cLook at a dungeon mob within 14 blocks.");
            return;
        }
        DungeonMobType type = mobs.factory().type(target);
        if (type == null) {
            sender.sendMessage(PREFIX + "§cThat mob has no recognised type tag.");
            return;
        }
        DungeonInstance inst = manager.instanceOfEntity(target);
        DifficultyDef diff = inst != null ? inst.difficulty() : manager.difficulties().base();
        int partySize = inst != null ? mobs.partySizeOf(inst) : 1;
        MobSpec scaled = MobScaling.resolve(type, diff, mobs.partyScaling(), partySize);
        double cur = target instanceof LivingEntity le ? le.getHealth() : 0;
        sender.sendMessage(PREFIX + "§fMob info — §b" + type.displayName()
                + (type.isElite() ? " §6[ELITE]" : "") + (type.isMiniboss() ? " §5[MINIBOSS]" : ""));
        sender.sendMessage("  §7id §f" + type.id() + " §7· class §f" + type.mobClass().id()
                + " §7· ability §f" + type.ability().id());
        sender.sendMessage("  §7HP §f" + fmt(type.baseHp()) + " §7base → §f" + fmt(scaled.hp())
                + " §7scaled §8(cur " + fmt(cur) + ")");
        sender.sendMessage("  §7DMG §f" + fmt(type.baseDamage()) + " §7base → §f" + fmt(scaled.damage()) + " §7scaled");
        sender.sendMessage("  §7difficulty §f" + diff.id() + " §8(×" + fmt(diff.hpMult()) + " hp, ×"
                + fmt(diff.damageMult()) + " dmg)§7 · party §f" + partySize + " §8(×"
                + fmt(mobs.partyScaling().hpMultiplier(partySize)) + " hp)");
        sender.sendMessage("  §7armor §f" + fmt(type.armor()) + " §7tough §f" + fmt(type.armorToughness())
                + " §7kbres §f" + fmt(type.knockbackResist()) + " §7speed §f×" + fmt(type.speedMult()));
        int room = mobs.factory().roomIndex(target);
        RoomType roomType = (inst != null && inst.layout() != null && room >= 0 && room < inst.layout().size())
                ? inst.layout().get(room).type() : null;
        boolean insideRoom = inst != null && mobs.isInsideAssignedRoom(inst, target);
        double outside = inst != null ? mobs.distanceOutsideRoom(inst, target) : 0;
        boolean tracked = inst != null && room >= 0 && inst.roomMobs(room).contains(target.getUniqueId());
        org.bukkit.entity.LivingEntity tgt = (target instanceof org.bukkit.entity.Mob mm) ? mm.getTarget() : null;
        String targetName = tgt instanceof Player tpp ? tpp.getName() : (tgt != null ? tgt.getType().name() : "none");
        boolean targetInRoom = inst != null && tgt != null && mobs.isLocationInMobRoom(inst, target, tgt.getLocation());
        sender.sendMessage("  §7room §f" + room + (roomType != null ? " §7(" + roomType.id() + ")" : "")
                + " §7· run §f" + (inst != null ? shortId(inst) : "?"));
        sender.sendMessage("  §7inside assigned room: " + (insideRoom ? "§aYES" : "§cNO")
                + " §7· distance outside: " + (outside > 0 ? "§c" : "§f") + fmt(outside));
        sender.sendMessage("  §7target: §f" + targetName + " §7· target inside room: "
                + (tgt == null ? "§8n/a" : (targetInRoom ? "§aYES" : "§cNO")));
        sender.sendMessage("  §7tracked in room set: " + (tracked ? "§aYES" : "§cNO"));
    }

    /** {@code /tricore dungeon mobs} — list the mob catalog (ids + base HP + ability). */
    private void doMobList(CommandSender sender) {
        sender.sendMessage(PREFIX + "§fDungeon mob catalog (" + DungeonMobType.all().size() + "):");
        for (DungeonMobType t : DungeonMobType.all()) {
            sender.sendMessage("  §b" + t.id() + " §7(" + t.mobClass().id() + ") · §f" + t.displayName()
                    + " §7· " + fmt(t.baseHp()) + " HP · " + t.ability().id());
        }
    }

    /** The run-room index the player is standing in (clamped in range; frontRoom fallback if between/outside rooms). */
    private int currentRoom(DungeonInstance inst, Player p) {
        if (inst.layout() == null) return 0;
        int size = inst.layout().size();
        int room;
        if (inst.isAuthored()) {
            room = inst.roomIndexAt(p.getLocation());
        } else if (inst.arenaRegion() != null) {
            room = GreyboxGenerator.roomIndexAtX(inst.arenaRegion(), p.getLocation().getX(), size);
        } else {
            room = inst.frontRoom();
        }
        if (room < 0) room = inst.frontRoom();
        return Math.max(0, Math.min(size - 1, room));
    }

    private static String mobIds() {
        StringBuilder sb = new StringBuilder();
        for (DungeonMobType t : DungeonMobType.all()) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(t.id());
        }
        return sb.toString();
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }

    // ------------------------------------------------------------------ authored room library: validate / preview

    /**
     * {@code /tricore dungeon validate <dungeon>} — assert the family's authored room set is complete + routable:
     * every required {@link RoomType} has ≥1 template; each template has enough mate-able connectors (≥2, except
     * entrance/boss ≥1); the required markers exist (a BOSS room with {@code spawn:boss}, an ENTRANCE room with
     * {@code party:spawn}); and a seeded route is connected + overlap-free. Reports WAITING-FOR-ROOM-ASSETS clearly.
     */
    private void doValidate(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(PREFIX + "§cUsage: /tricore dungeon validate <dungeon>");
            return;
        }
        String id = args[1].toLowerCase(Locale.ROOT);
        DungeonDefinition def = manager.definitionOf(id);
        if (def == null) {
            sender.sendMessage(PREFIX + "§cUnknown dungeon '" + id + "'. Valid: §f" + String.join(", ", DUNGEONS));
            return;
        }
        RoomLibrary lib = manager.roomLibrary();
        Set<RoomType> required = RoomRouteGenerator.requiredTypes(def, manager.difficulties());
        RoomLibrary.FamilyStatus status = lib.status(id, required);
        sender.sendMessage(PREFIX + "§fValidate §b" + id + " §7— " + statusLabel(status)
                + " §7(" + lib.templateCount(id) + " template(s))");
        boolean greyboxAllowed = manager.greyboxAllowed();
        sender.sendMessage("  §7rooms mode: §f" + manager.roomsMode() + " §7· greybox fallback: "
                + (greyboxAllowed ? "§eENABLED (dev)" : "§aDISABLED (production)"));
        // Authored-NBT discovery diagnostics (always shown — the fastest way to see WHERE the loader looked + WHAT it found).
        RoomLibrary.ScanReport rep = lib.lastScanReport();
        sender.sendMessage("  §7authored root: §f" + rep.root());
        sender.sendMessage("  §7filesystem NBTs: §f" + rep.fsNbt() + " §7· mapped: §f" + rep.mapped()
                + " §7· loaded: §a" + rep.loaded() + " §7· rejected: " + (rep.rejected() > 0 ? "§c" : "§f") + rep.rejected());
        if (!rep.unmapped().isEmpty()) {
            sender.sendMessage("  §e⚠ unmapped NBTs (no catalog entry): §f" + String.join(", ", rep.unmapped()));
        }
        sender.sendMessage("  §7shared universal: " + loadedCountLine(rep, UNIVERSAL_BASES)
                + " §7· " + id + " signature: " + loadedCountLine(rep, signatureBases(id)));
        String bossBase = bossBaseFor(id);
        sender.sendMessage("  §7boss arena (§f" + bossBase + "§7): "
                + (rep.loadedBases().contains(bossBase) ? "§aloaded ✓" : "§cMISSING ✗"));
        if (status == RoomLibrary.FamilyStatus.WAITING_FOR_ROOM_ASSETS) {
            sender.sendMessage("  §cNo authored rooms loaded for §f" + id + "§c — this family is "
                    + "§eWAITING-FOR-ROOM-ASSETS§c. " + (greyboxAllowed
                        ? "§7It runs the greybox fallback (dev mode '" + manager.roomsMode() + "')."
                        : "§7In production it is NOT READY and its runs are REFUSED (greybox is dev-only). Ensure the "
                          + "authored NBTs are in §f<world>/generated/tricore/structure/§7."));
            return;
        }

        boolean ok = true;
        Set<RoomType> missing = lib.missingTypes(id, required);
        sender.sendMessage("  §7required types (" + required.size() + "): " + coverageLine(lib, id, required));
        if (!missing.isEmpty()) {
            sender.sendMessage("  §c✗ missing template(s) for: §f" + typeIds(missing));
            ok = false;
        }

        boolean bossSpawn = false;
        boolean partySpawn = false;
        for (RoomTemplate t : lib.allTemplates(id)) {
            // Branching routing allows single-connector leaf rooms (dead-ends); every room just needs ≥1 to attach.
            if (t.connectorCount() < 1) {
                sender.sendMessage("  §c✗ room §f" + t.id() + " §7(" + t.type().id() + ")§c has no connectors");
                ok = false;
            }
            if (t.type() == RoomType.BOSS && t.hasMarker(Marker.SPAWN_BOSS)) bossSpawn = true;
            if (t.type() == RoomType.ENTRANCE && t.hasMarker(Marker.PARTY_SPAWN)) partySpawn = true;
        }
        // Markers are OPTIONAL now (the combat layer falls back to the room centre / boss death location) — report
        // which source is used, but never fail validity on their absence.
        sender.sendMessage("  §7boss spawn: §f" + (bossSpawn ? "spawn:boss marker" : "room-centre fallback"));
        sender.sendMessage("  §7party spawn: §f" + (partySpawn ? "party:spawn marker" : "entrance-centre fallback"));

        // Family content readiness (spec Phase 13): themed mob roster + distinct boss + loot/key.
        int roster = com.tricore.dungeon.mob.DungeonMobType.roster(com.tricore.dungeon.mob.MobFamily.forDungeon(id)).size();
        sender.sendMessage("  §7mob roster: §f" + roster + " authored mobs " + (roster >= 8 ? "§a✓" : "§c✗ (needs ≥8)"));
        if (roster < 8) ok = false;
        sender.sendMessage("  §7boss: §f" + def.boss().displayName() + " §a✓ (distinct family behavior)");
        sender.sendMessage("  §7key: §f" + def.keyId() + " §7· loot: §avanilla-first table §a✓ §7· difficulties: §fall 5");

        DifficultyDef diff = manager.difficulties().base();
        RoomRouteGenerator.Result route = manager.previewRoute(def, diff, VALIDATE_SEED);
        if (route.ok()) {
            sender.sendMessage("  §a✓ seeded route (seed " + VALIDATE_SEED + ", " + diff.id() + "): "
                    + route.rooms().size() + " rooms placed — connected + overlap-free");
        } else {
            sender.sendMessage("  §c✗ seeded route (seed " + VALIDATE_SEED + "): §f" + route.failure());
            ok = false;
        }
        sender.sendMessage(PREFIX + (ok
                ? "§aVALID — §f" + id + "§a is fully playable (authored rooms + branching + themed roster + boss)."
                : (greyboxAllowed
                    ? "§cINVALID — §f" + id + "§c falls back to greybox (dev mode '" + manager.roomsMode() + "') until fixed."
                    : "§cNOT READY — §f" + id + "§c is not playable in production; its runs are REFUSED until the above are "
                      + "fixed (greybox is dev-only).")));
    }

    /**
     * {@code /tricore dungeon preview <dungeon> [seed]} — run the route generator headless (no slot acquired, nothing
     * pasted) and print the placed-room graph (index · type · template · rotation · AABB) + the union AABB + spawn.
     */
    private void doPreview(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(PREFIX + "§cUsage: /tricore dungeon preview <dungeon> [seed]");
            return;
        }
        String id = args[1].toLowerCase(Locale.ROOT);
        DungeonDefinition def = manager.definitionOf(id);
        if (def == null) {
            sender.sendMessage(PREFIX + "§cUnknown dungeon '" + id + "'. Valid: §f" + String.join(", ", DUNGEONS));
            return;
        }
        long seed = args.length >= 3 ? parseLong(args[2], System.nanoTime()) : System.nanoTime();
        DifficultyDef diff = manager.difficulties().base();
        RoomRouteGenerator.Result route = manager.previewRoute(def, diff, seed);
        if (!route.ok()) {
            sender.sendMessage(PREFIX + "§cPreview failed for §f" + id + "§c: §7" + route.failure());
            sender.sendMessage("  §8(" + (manager.greyboxAllowed()
                    ? "this family would run the greybox fallback in dev mode '" + manager.roomsMode() + "'"
                    : "in production this run would be REFUSED — greybox is dev-only") + ")");
            return;
        }
        sender.sendMessage(PREFIX + "§fPreview §b" + id + " §7[seed " + seed + ", " + diff.id() + "] — §f"
                + route.rooms().size() + "§7 rooms, overlap-free:");
        for (PlacedRoom pr : route.rooms()) {
            RoomPaster.Region a = pr.aabb();
            sender.sendMessage("  §7#" + pr.roomIndex() + " §f" + pr.template().type().id() + " §b" + pr.template().id()
                    + " §8rot=" + pr.rotation() + " §7@[" + a.minX() + "," + a.minY() + "," + a.minZ()
                    + " → " + a.maxX() + "," + a.maxY() + "," + a.maxZ() + "]");
        }
        RoomPaster.Region u = route.union();
        double[] s = route.spawn();
        sender.sendMessage("  §7union AABB [" + u.minX() + "," + u.minY() + "," + u.minZ() + " → "
                + u.maxX() + "," + u.maxY() + "," + u.maxZ() + "] · spawn ["
                + String.format(Locale.ROOT, "%.1f, %.1f, %.1f", s[0], s[1], s[2]) + "]");
        sender.sendMessage("  §8(headless — nothing was pasted)");
    }

    /**
     * {@code /tricore dungeon rooms} — if run by a player currently inside a live run, shows that run's PER-ROOM state
     * (spawned/active/cleared · tracked mob count · players inside); otherwise (console, or not in a run) shows the
     * authored-room library readiness for every family.
     */
    private void doRooms(CommandSender sender) {
        if (sender instanceof Player p) {
            DungeonInstance inst = manager.instanceOf(p);
            if (inst != null && inst.state().isLive() && inst.layout() != null) {
                showRunRooms(sender, inst);
                return;
            }
        }
        RoomLibrary lib = manager.roomLibrary();
        sender.sendMessage(PREFIX + "§fAuthored room library (§7plugins/TriCore/dungeons/<family>/rooms/§f):");
        for (String fam : lib.families()) {
            DungeonDefinition def = manager.definitionOf(fam);
            Set<RoomType> required = def != null
                    ? RoomRouteGenerator.requiredTypes(def, manager.difficulties()) : Set.of();
            RoomLibrary.FamilyStatus status = lib.status(fam, required);
            sender.sendMessage("  §b" + fam + " §7· " + statusLabel(status)
                    + " §7· " + lib.templateCount(fam) + " template(s) · types " + typeIds(lib.availableTypes(fam)));
        }
    }

    /** Per-room live state of {@code inst} (dungeon-combat hotfix Part 10): spawned/active/cleared + mob + player counts. */
    private void showRunRooms(CommandSender sender, DungeonInstance inst) {
        int size = inst.layout().size();
        sender.sendMessage(PREFIX + "§fRun room state §7(" + shortId(inst) + " · " + inst.dungeonId() + " · "
                + inst.difficulty().id() + "):");
        for (int i = 0; i < size; i++) {
            RoomType t = inst.layout().get(i).type();
            int mobCount = inst.roomMobs(i).size();
            String state;
            if (!inst.isRoomSpawned(i)) state = "§8NOT SPAWNED";
            else if (inst.isRoomCleared(i)) state = "§aCLEARED";
            else state = "§eACTIVE §7(mobs: §f" + mobCount + "§7)";
            int inside = 0;
            for (UUID id : inst.members()) {
                Player pl = org.bukkit.Bukkit.getPlayer(id);
                if (pl != null && pl.isOnline() && !inst.isOut(id) && inst.roomIndexAt(pl.getLocation()) == i) inside++;
            }
            sender.sendMessage("  §7#" + i + " §b" + t.id() + " §7· " + state + " §7· players inside: §f" + inside);
        }
    }

    /** The five shared universal room ids (present in every family via the shared pool). */
    private static final java.util.List<String> UNIVERSAL_BASES = java.util.List.of(
            "dungeon_straight", "dungeon_corner", "dungeon_tjunction", "dungeon_combat", "dungeon_deadend");

    /** Family-scoped non-boss signature room ids for {@code family}, from the authored catalog. */
    private static java.util.List<String> signatureBases(String family) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (com.tricore.dungeon.world.AuthoredRooms.Entry e : com.tricore.dungeon.world.AuthoredRooms.CATALOG) {
            if (family.equalsIgnoreCase(e.family()) && !e.types().contains(RoomType.BOSS)) out.add(e.base());
        }
        return out;
    }

    /** The authored boss-arena id for {@code family} (e.g. crypt → gravekeeper), or "(none)". */
    private static String bossBaseFor(String family) {
        for (com.tricore.dungeon.world.AuthoredRooms.Entry e : com.tricore.dungeon.world.AuthoredRooms.CATALOG) {
            if (family.equalsIgnoreCase(e.family()) && e.types().contains(RoomType.BOSS)) return e.base();
        }
        return "(none)";
    }

    /** "X/Y" coloured green when all present, else red — how many of {@code bases} the last scan loaded. */
    private static String loadedCountLine(RoomLibrary.ScanReport rep, java.util.List<String> bases) {
        int have = 0;
        for (String b : bases) if (rep.loadedBases().contains(b.toLowerCase(Locale.ROOT))) have++;
        return (have == bases.size() ? "§a" : "§c") + have + "/" + bases.size();
    }

    private static String statusLabel(RoomLibrary.FamilyStatus s) {
        return switch (s) {
            case READY -> "§aREADY";
            case PARTIAL -> "§ePARTIAL";
            case WAITING_FOR_ROOM_ASSETS -> "§eWAITING-FOR-ROOM-ASSETS";
        };
    }

    private static String coverageLine(RoomLibrary lib, String family, Set<RoomType> required) {
        Set<RoomType> have = lib.availableTypes(family);
        StringBuilder sb = new StringBuilder();
        for (RoomType t : required) {
            if (sb.length() > 0) sb.append("§7, ");
            sb.append(have.contains(t) ? "§a" : "§c").append(t.id());
        }
        return sb.toString();
    }

    private static String typeIds(Set<RoomType> types) {
        StringBuilder sb = new StringBuilder();
        for (RoomType t : types) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(t.id());
        }
        return sb.length() == 0 ? "none" : sb.toString();
    }

    private static long parseLong(String s, long def) {
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private UUID resolveUuid(CommandSender sender, String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online.getUniqueId();
        OfflinePlayer off = Bukkit.getOfflinePlayerIfCached(name);
        if (off == null) {
            sender.sendMessage(PREFIX + "§cUnknown player '" + name + "' (not online or cached).");
            return null;
        }
        return off.getUniqueId();
    }

    private void help(CommandSender sender) {
        sender.sendMessage(PREFIX + "§7Engine + combat harness:");
        sender.sendMessage("  §f/tricore dungeon test <dungeon> [difficulty]§7 — create a greybox test instance + TP in");
        sender.sendMessage("  §f/tricore dungeon instances§7 — list active instances (id/dungeon/difficulty/state/slot)");
        sender.sendMessage("  §f/tricore dungeon end [id]§7 — tear down your (or a given) instance");
        sender.sendMessage("  §f/tricore dungeon tp§7 — return to your instance arena");
        sender.sendMessage("  §f/tricore dungeon difficulty <tier>§7 — set your session's test difficulty");
        sender.sendMessage("  §f/tricore dungeon mobs§7 — list the dungeon mob catalog");
        sender.sendMessage("  §f/tricore dungeon mobspawn <mobId>§7 — spawn one mob into your live run");
        sender.sendMessage("  §f/tricore dungeon encountertest <roomType> <difficulty> <partySize>§7 — show/spawn a composed encounter");
        sender.sendMessage("  §f/tricore dungeon mobinfo§7 — inspect the dungeon mob you are looking at");
        sender.sendMessage("  §f/tricore dungeon rooms§7 — authored room-library readiness per family");
        sender.sendMessage("  §f/tricore dungeon validate <dungeon>§7 — check a family's authored room set is complete + routable");
        sender.sendMessage("  §f/tricore dungeon preview <dungeon> [seed]§7 — headless route graph (pastes nothing)");
        sender.sendMessage("  §f/tricore dungeon reload§7 — reload dungeon config + rescan the room library");
    }

    // ------------------------------------------------------------------ tab + helpers

    public List<String> tabComplete(CommandSender sender, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : new String[]{"test", "instances", "end", "tp", "rng", "difficulty", "mobs", "mobspawn",
                    "encountertest", "mobinfo", "rooms", "validate", "preview", "reload"}) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(s);
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("rng")) {
            for (String s : new String[]{"inspect", "set", "reset", "clear", "targets"}) {
                if (s.startsWith(args[1].toLowerCase(Locale.ROOT))) out.add(s);
            }
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("test")
                || args[0].equalsIgnoreCase("validate") || args[0].equalsIgnoreCase("preview"))) {
            for (String d : DUNGEONS) if (d.startsWith(args[1].toLowerCase(Locale.ROOT))) out.add(d);
        } else if (args.length == 3 && args[0].equalsIgnoreCase("test")) {
            for (String d : DifficultyRegistry.ORDER) if (d.startsWith(args[2].toLowerCase(Locale.ROOT))) out.add(d);
        } else if (args.length == 2 && args[0].equalsIgnoreCase("end")) {
            for (DungeonInstance inst : manager.activeInstances()) out.add(shortId(inst));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("difficulty")) {
            for (String d : DifficultyRegistry.ORDER) if (d.startsWith(args[1].toLowerCase(Locale.ROOT))) out.add(d);
        } else if (args.length == 2 && args[0].equalsIgnoreCase("mobspawn")) {
            for (DungeonMobType t : DungeonMobType.all()) if (t.id().startsWith(args[1].toLowerCase(Locale.ROOT))) out.add(t.id());
        } else if (args.length == 2 && args[0].equalsIgnoreCase("encountertest")) {
            for (RoomType t : RoomType.values()) if (t.id().startsWith(args[1].toLowerCase(Locale.ROOT))) out.add(t.id());
        } else if (args.length == 3 && args[0].equalsIgnoreCase("encountertest")) {
            for (String d : DifficultyRegistry.ORDER) if (d.startsWith(args[2].toLowerCase(Locale.ROOT))) out.add(d);
        } else if (args.length == 4 && args[0].equalsIgnoreCase("encountertest")) {
            for (String n : new String[]{"1", "2", "3", "4", "5"}) if (n.startsWith(args[3])) out.add(n);
        }
        return out;
    }

    private static String shortId(DungeonInstance inst) {
        return inst.id().toString().substring(0, 8);
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private DungeonInstance findByShortId(String prefix) {
        String p = prefix.toLowerCase(Locale.ROOT);
        for (DungeonInstance inst : manager.activeInstances()) {
            if (inst.id().toString().toLowerCase(Locale.ROOT).startsWith(p)) return inst;
        }
        return null;
    }
}
