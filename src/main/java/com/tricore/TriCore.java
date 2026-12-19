package com.tricore;

import com.tricore.audit.AuditLog;
import com.tricore.auth.AuthListener;
import com.tricore.auth.AuthManager;
import com.tricore.auth.FloodgateHook;
import com.tricore.auth.IpGuard;
import com.tricore.auth.command.AuthCommands;
import com.tricore.chat.ChatManager;
import com.tricore.chat.ChatListener;
import com.tricore.chat.command.ChatCommands;
import com.tricore.command.TriCoreCommand;
import com.tricore.config.ConfigMigrator;
import com.tricore.config.Messages;
import com.tricore.discord.BridgeListener;
import com.tricore.discord.CommandLogListener;
import com.tricore.discord.DiscordBot;
import com.tricore.discord.DiscordBridge;
import com.tricore.discord.FactionDiscordController;
import com.tricore.faction.FactionManager;
import com.tricore.faction.FactionEchestListener;
import com.tricore.faction.api.FactionService;
import com.tricore.faction.command.FactionAdminCommand;
import com.tricore.faction.command.FactionChatCommand;
import com.tricore.faction.command.FactionCommands;
import com.tricore.faction.command.FechestCommand;
import com.tricore.faction.gui.FactionGui;
import com.tricore.hat.HatCommand;
import com.tricore.gui.ChatPrompt;
import com.tricore.gui.ChatPromptListener;
import com.tricore.gui.GuiListener;
import com.tricore.home.HomeManager;
import com.tricore.home.command.HomeCommands;
import com.tricore.region.RegionGuard;
import com.tricore.reload.PluginReloadListener;
import com.tricore.role.RoleSyncManager;
import com.tricore.trade.TradeManager;
import com.tricore.trade.TradeListener;
import com.tricore.trade.command.TradeCommands;
import com.tricore.rtp.RtpManager;
import com.tricore.rtp.command.RtpCommand;
import com.tricore.spawn.SpawnManager;
import com.tricore.spawn.command.SpawnCommands;
import com.tricore.storage.Storage;
import com.tricore.storage.StorageFactory;
import com.tricore.sync.SyncManager;
import com.tricore.tab.TabManager;
import com.tricore.tab.TabListener;
import com.tricore.vanish.VanishManager;
import com.tricore.vanish.VanishListener;
import com.tricore.vanish.command.VanishCommand;
import com.tricore.xray.XrayManager;
import com.tricore.xray.XrayListener;
import com.tricore.watchdog.WatchdogManager;
import com.tricore.watchdog.WatchdogListener;
import com.tricore.watchdog.command.WatchdogCommand;
import com.tricore.veinminer.VeinMinerManager;
import com.tricore.monument.MonumentModule;
import com.tricore.admin.AdminGui;
import com.tricore.util.BreakGuard;
import com.tricore.teleport.TeleportListener;
import com.tricore.teleport.TeleportManager;
import com.tricore.tpa.TpaManager;
import com.tricore.tpa.command.TpaCommands;
import com.tricore.warp.WarpManager;
import com.tricore.warp.command.WarpCommands;
import com.tricore.web.WebDashboard;
import com.tricore.afk.AfkManager;
import com.tricore.afk.AfkListener;
import com.tricore.afk.command.AfkCommand;
import com.tricore.stats.command.StatsCommands;
import com.tricore.util.DotEnv;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;

/**
 * TriCore — a single plugin combining offline/Floodgate authentication, player homes, and TPA
 * teleport requests, sharing one SQLite store and one teleport pipeline. See config.yml/messages.yml.
 */
public final class TriCore extends JavaPlugin {

    private Messages messages;
    private Storage database;
    private AuditLog auditLog;
    private FloodgateHook floodgateHook;
    private IpGuard ipGuard;
    private TeleportManager teleportManager;
    private AuthManager authManager;
    private HomeManager homeManager;
    private TpaManager tpaManager;
    private ChatManager chatManager;
    private SpawnManager spawnManager;
    private RtpManager rtpManager;
    private XrayManager xrayManager;
    private WatchdogManager watchdogManager;
    private VeinMinerManager veinMinerManager;
    private MonumentModule monumentModule;
    private com.tricore.health.HealthIndicatorManager healthIndicatorManager;
    private com.tricore.grave.GraveManager graveManager;
    private com.tricore.combat.CombatManager combatManager;
    private com.tricore.pickmeup.PickMeUpManager pickMeUpManager;
    private com.tricore.crown.CrownManager crownManager;
    private com.tricore.item.CustomItemRegistry customItemRegistry; // null unless modules.dungeon is on
    private com.tricore.rpg.RpgModule rpgModule; // null unless modules.dungeon is on
    private com.tricore.dungeon.DungeonModule dungeonModule; // null unless modules.dungeon is on
    private AdminGui adminGui;
    private BreakGuard breakGuard;
    private TabManager tabManager;
    private com.tricore.nametag.NametagManager nametagManager;
    private VanishManager vanishManager;
    private WarpManager warpManager;
    private AfkManager afkManager;
    private FactionManager factionManager;
    private com.tricore.faction.war.WarManager warManager;
    private RegionGuard regionGuard;
    private TradeManager tradeManager;
    private ChatPrompt chatPrompt;
    private FactionGui factionGui;
    private WebDashboard webDashboard;
    private RoleSyncManager roleSyncManager;
    private SyncManager syncManager;
    private DiscordBot discordBot;
    private DiscordBridge discordBridge;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        // Merge any config keys added by a newer version into an existing install, then apply versioned
        // migrations. chat.tags / xray.blocks are admin-managed collections, so we never re-add defaults
        // an admin deleted from them (only restore the whole section if it was removed entirely).
        ConfigMigrator.mergeMissingKeys(this, "config.yml",
                java.util.Set.of("chat.tags", "xray.blocks", "discord.role-sync.mappings"));
        reloadConfig();
        ConfigMigrator.migrateConfig(this);
        messages = new Messages(this);

        database = StorageFactory.create(this);
        try {
            database.connect();
        } catch (SQLException e) {
            getLogger().severe("Could not open the database — disabling TriCore: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        auditLog = new AuditLog(this, database);
        floodgateHook = new FloodgateHook(this);
        ipGuard = new IpGuard(this, messages, auditLog);
        teleportManager = new TeleportManager(this, messages);
        authManager = new AuthManager(this, database, messages, floodgateHook, auditLog);
        homeManager = new HomeManager(this, database);
        warpManager = new WarpManager(this, database);
        tpaManager = new TpaManager(this, teleportManager, messages);
        chatManager = new ChatManager(this, database, messages);
        spawnManager = new SpawnManager(this);
        rtpManager = new RtpManager(this, teleportManager, messages);
        roleSyncManager = new RoleSyncManager(this, database);
        factionManager = new FactionManager(this, database);
        // Publish the faction API so other modules (Monument, events, quests) can read faction state and
        // record contributions without a hard dependency (Season 2).
        getServer().getServicesManager().register(FactionService.class, factionManager, this, ServicePriority.Normal);
        // Event-based faction wars (a scoreboard overlay — never changes block/PvP protection).
        warManager = new com.tricore.faction.war.WarManager(this, database, factionManager);
        factionManager.setWarManager(warManager);
        regionGuard = new RegionGuard(this);
        tradeManager = new TradeManager(this, messages, regionGuard); // WorldGuard-gated player trading
        chatManager.setFactionManager(factionManager); // coloured <faction> tag in chat/tab
        chatPrompt = new ChatPrompt(this); // shared text-input capture for GUIs
        factionGui = new FactionGui(this, factionManager, chatPrompt, messages);
        // Player-data transfer service (reaches the grave/dungeon/monument managers lazily, so it can be built here
        // before those modules are constructed below). Powers the dashboard "Transfer" tab.
        com.tricore.transfer.PlayerTransferService playerTransferService =
                new com.tricore.transfer.PlayerTransferService(this, database);
        webDashboard = new WebDashboard(this, database, factionManager, playerTransferService, auditLog); // LAN management dashboard (started below)
        discordBridge = new DiscordBridge(this, messages);
        factionManager.setDiscordBridge(discordBridge); // faction-list embed
        warManager.setDiscordBridge(discordBridge); // war announcements to the broadcast channel
        auditLog.setBridge(discordBridge); // high-severity events mirror to the security channel

        startDiscordBot(); // construct + connect the bot (also re-callable from /tricore reload)

        // Shared flag so VeinMiner's synthetic block breaks don't trip the nuker/X-ray checks below.
        breakGuard = new com.tricore.util.BreakGuard();
        // X-ray alerts mirror to Discord as embeds via the bridge (which no-ops if the bot is down).
        xrayManager = new XrayManager(this, messages, discordBridge, breakGuard);
        // Watchdog anti-cheat — alerts/kicks/(opt-in)bans, mirrored to Discord + the audit log.
        watchdogManager = new WatchdogManager(this, messages, discordBridge, auditLog, breakGuard);
        // VeinMiner custom enchantment (datapack auto-installed below) + admin GUI to edit all of TriCore.
        veinMinerManager = new VeinMinerManager(this, breakGuard);
        // Health indicator for players + entities (action bar on hit + temporary overhead nameplate).
        healthIndicatorManager = new com.tricore.health.HealthIndicatorManager(this);
        // Monument — physical 12-relic progression system (toggleable via modules.monument). Constructed here
        // so its /relic command and /tricore monument sub-dispatch are available before command registration.
        if (getConfig().getBoolean("modules.monument", true)) {
            monumentModule = new MonumentModule(this, messages, floodgateHook);
            monumentModule.enable();
        }
        // Graves — a player's would-be drops + XP become a recoverable grave (block + hologram) on any death.
        if (getConfig().getBoolean("modules.graves", true)) {
            graveManager = new com.tricore.grave.GraveManager(this);
        }
        // Combat tagging — PvP fights can't be escaped into WorldGuard safe zones, and logging out mid-fight
        // counts as a death (gear + XP go into a grave, or drop if the grave module is off).
        if (getConfig().getBoolean("modules.combat-log", true)) {
            combatManager = new com.tricore.combat.CombatManager(this);
        }
        // PickMeUp — sneak + right-click to carry an entity on your head, then set it down or throw it.
        if (getConfig().getBoolean("modules.pickmeup", true)) {
            pickMeUpManager = new com.tricore.pickmeup.PickMeUpManager(this);
        }
        // Crowns — craft a head-equippable crown from various materials; each grants a fixed armor bonus.
        if (getConfig().getBoolean("modules.crowns", true)) {
            crownManager = new com.tricore.crown.CrownManager(this);
        }
        // Dungeons + RPG custom-item framework (Phase 1 / Milestone A part 1). Off by default (modules.dungeon:
        // false) so nothing player-facing ships until the system is complete; even enabled, only admins can spawn
        // items via /tricore item. Registers the inert canon ids (materials/keys/templates/utilities) so they
        // exist as physical, PDC-identified, tradeable items — identity is by PDC, never name/lore/model.
        if (getConfig().getBoolean("modules.dungeon", false)) {
            com.tricore.item.ItemKeys itemKeys = new com.tricore.item.ItemKeys(this);
            com.tricore.item.CustomItemFactory itemFactory = new com.tricore.item.CustomItemFactory(itemKeys);
            itemFactory.setUseItemModels(getConfig().getBoolean("dungeon.use-item-models", false));
            customItemRegistry = new com.tricore.item.CustomItemRegistry(itemFactory);
            com.tricore.item.CanonItems.registerAll(customItemRegistry);
            getLogger().info("Dungeon item framework enabled: " + customItemRegistry.size()
                    + " canon items registered (modules.dungeon: true).");
            // RPG combat (Phase 2): weapon dispatcher + cooldowns + shortbow/longsword/greatsword handlers.
            rpgModule = new com.tricore.rpg.RpgModule(this, customItemRegistry, watchdogManager);
            rpgModule.enable();
            // Dungeon instance engine (Phase 3): void world (LOCK #1) + slot pool + instances + DungeonService. Same gate.
            dungeonModule = new com.tricore.dungeon.DungeonModule(this, customItemRegistry);
            dungeonModule.enable();
        }
        adminGui = new AdminGui(this, this::reloadAll, chatPrompt, veinMinerManager, factionManager);
        tabManager = new TabManager(this, chatManager);
        // Nametag — style the overhead nameplate like the tab list + show hearts under the name (modules.nametag).
        if (getConfig().getBoolean("modules.nametag", true)) {
            nametagManager = new com.tricore.nametag.NametagManager(this, chatManager);
        }
        vanishManager = new VanishManager(this, messages);
        vanishManager.setDiscordBridge(discordBridge);   // a vanish reads as a "left the server" in Discord
        discordBridge.setVanishManager(vanishManager);   // and vanished players drop out of Discord lists/counts
        tabManager.setVanishManager(vanishManager);      // and off the in-game tab player list
        // AFK depends on chat (tab-name refresh) + vanish (suppress broadcasts). Wire the back-references
        // via setters afterwards so there is no construction cycle.
        afkManager = new AfkManager(this, messages, chatManager, vanishManager);
        chatManager.setAfkManager(afkManager); // lets tabName() append the [AFK] marker
        tpaManager.setAfkManager(afkManager);  // lets /tpa note an AFK target
        syncManager = new SyncManager(this, homeManager, chatManager);
        syncManager.register();
        homeManager.setSyncManager(syncManager); // publish cache invalidations across backends
        chatManager.setSyncManager(syncManager);
        syncManager.setAuthManager(authManager);  // inbound AUTHED/LOGOUT/UNREGISTER apply to auth state (P5-3)
        authManager.setSyncManager(syncManager);  // publish auth-state changes across backends (P5-3)
        authManager.setAccountDeletedCallback(factionManager::handleAccountDeleted); // faction cleanup on unregister

        PluginManager pm = getServer().getPluginManager();
        pm.registerEvents(ipGuard, this); // IP allow/deny at PlayerLoginEvent, before the account loads
        pm.registerEvents(new AuthListener(this, authManager, messages), this);
        pm.registerEvents(new TeleportListener(teleportManager), this);
        pm.registerEvents(new CoreListener(homeManager, tpaManager, chatManager, factionManager, chatPrompt, tradeManager), this);
        pm.registerEvents(new GuiListener(), this);
        pm.registerEvents(new FactionEchestListener(factionManager), this); // persist shared ender chests on close
        pm.registerEvents(new com.tricore.faction.war.WarListener(warManager), this); // score KILLS-objective wars
        pm.registerEvents(new TradeListener(tradeManager), this); // dupe-safe trade window handling
        pm.registerEvents(new ChatPromptListener(chatPrompt), this);
        pm.registerEvents(new ChatListener(chatManager, factionManager, messages), this);
        pm.registerEvents(new BridgeListener(discordBridge, chatManager, vanishManager), this);
        pm.registerEvents(new CommandLogListener(discordBridge), this);
        pm.registerEvents(new com.tricore.discord.BroadcastRelayListener(this, discordBridge), this); // /bc + /broadcast → logs + Discord chat
        pm.registerEvents(new com.tricore.ban.BanAnnounceListener(this, messages, discordBridge), this); // announce /ban commands + ban logs
        pm.registerEvents(new com.tricore.ban.BanHammerListener(this), this); // Ban Hammer item: killing with it bans the victim
        pm.registerEvents(new XrayListener(xrayManager), this);
        pm.registerEvents(new WatchdogListener(watchdogManager), this); // anti-cheat detection
        pm.registerEvents(new com.tricore.veinminer.VeinMinerListener(veinMinerManager), this); // VeinMiner enchantment
        pm.registerEvents(new com.tricore.veinminer.VeinMinerLootListener(veinMinerManager), this); // VeinMiner book: loot + enchanting table
        pm.registerEvents(new com.tricore.health.HealthIndicatorListener(healthIndicatorManager), this); // health indicator on hit
        if (graveManager != null) pm.registerEvents(new com.tricore.grave.GraveListener(graveManager), this); // death → grave
        if (combatManager != null) pm.registerEvents(new com.tricore.combat.CombatListener(this, combatManager, graveManager), this); // combat tag + combat-log death
        if (pickMeUpManager != null) pm.registerEvents(new com.tricore.pickmeup.PickMeUpListener(this, pickMeUpManager), this); // carry/throw entities
        if (crownManager != null) pm.registerEvents(new com.tricore.crown.CrownListener(crownManager), this); // guard crowns from being crafted away + re-add recipes on datapack reload
        pm.registerEvents(new PluginReloadListener(this, messages, this::reloadAll), this); // /reload all|<plugin>
        pm.registerEvents(new TabListener(tabManager), this);
        if (nametagManager != null) pm.registerEvents(new com.tricore.nametag.NametagListener(nametagManager), this);
        pm.registerEvents(new com.tricore.server.JoinQuitListener(messages), this); // consistent join/leave broadcasts
        pm.registerEvents(new VanishListener(vanishManager), this);
        pm.registerEvents(new AfkListener(this, afkManager), this);

        register(new AuthCommands(authManager, messages, this::reloadAll),
                "register", "login", "logout", "unregister", "forgotpassword", "link", "unlink", "authadmin", "loginwithip");
        register(new HomeCommands(homeManager, teleportManager, authManager, messages),
                "sethome", "home", "delhome", "homes", "admindelhome", "adminlisthomes");
        register(new WarpCommands(warpManager, teleportManager, authManager, messages),
                "warp", "warps", "setwarp", "delwarp");
        register(new TpaCommands(tpaManager, messages, authManager, this::reloadAll),
                "tpa", "tpahere", "tpaccept", "tpdeny", "tpacancel", "tpareload");
        register(new ChatCommands(chatManager, messages), "chattag", "chatcolor");
        register(new SpawnCommands(spawnManager, teleportManager, authManager, messages), "spawn", "setspawn");
        register(new RtpCommand(rtpManager, authManager, messages), "rtp");
        register(new VanishCommand(vanishManager, messages), "vanish");
        register(new AfkCommand(afkManager, messages), "afk");
        register(new StatsCommands(this, messages), "playtime", "seen");
        register(new com.tricore.stats.command.PingCommand(), "ping");
        register(new HatCommand(authManager, messages), "hat");
        register(new FactionCommands(factionManager, authManager, messages, factionGui, warManager), "faction", "f");
        register(new FechestCommand(factionManager, authManager, messages), "fechest");
        register(new FactionChatCommand(factionManager, authManager, messages), "fc");
        register(new TradeCommands(tradeManager, messages, authManager), "trade", "tradeaccept");
        register(new TriCoreCommand(this, messages, this::reloadAll, roleSyncManager, webDashboard, database, adminGui,
                monumentModule != null ? monumentModule.monumentCommand() : null,
                new FactionAdminCommand(factionManager, messages, warManager), customItemRegistry, dungeonModule), "tricore");
        register(new WatchdogCommand(watchdogManager, messages, this::reloadAll), "watchdog");
        register(new com.tricore.veinminer.command.VeinMinerCommand(veinMinerManager, messages), "veinminer", "vm");
        if (graveManager != null) register(new com.tricore.grave.command.GraveCommand(graveManager, this::reloadAll), "graves");
        if (pickMeUpManager != null) register(new com.tricore.pickmeup.command.PickMeUpCommand(pickMeUpManager, this::reloadAll), "pickmeup");
        if (crownManager != null) register(new com.tricore.crown.command.CrownCommand(crownManager, this::reloadAll), "crown");
        if (monumentModule != null) {
            register(monumentModule.relicCommand(), "relic");
            // No player-facing /monument command: relic how-to + progress is shown by right-clicking the pedestal.
        }
        // Phase-0 dungeon prototype (admin/test only; not the shipped dungeon system — removed once Phase 3 lands).
        register(new com.tricore.dungeon.command.DungeonSpikeCommand(this), "dungeonspike");
        if (dungeonModule != null && dungeonModule.partyManager() != null) {
            register(new com.tricore.dungeon.command.DungeonPartyCommand(dungeonModule.partyManager()), "dparty");
            register(new com.tricore.dungeon.command.DungeonCommand(dungeonModule.manager(),
                    dungeonModule.partyManager(), dungeonModule.keyManager(), dungeonModule.rngMeter()), "dungeon");
        }

        // Handle a /reload while players are online: warm caches for anyone already connected.
        for (Player online : getServer().getOnlinePlayers()) {
            homeManager.loadPlayer(online.getUniqueId());
            chatManager.loadPlayer(online.getUniqueId());
            afkManager.handleJoin(online); // seed an activity baseline so auto-AFK/idle-kick work after a reload
        }
        tabManager.start(); // begin the tab-list refresh loop
        if (nametagManager != null) nametagManager.start(); // overhead nametag colours + belowName hearts
        afkManager.start(); // begin the auto-AFK / idle scan
        warManager.load();  // read persisted PREP/ACTIVE wars
        warManager.start(); // war prep→active + expiry ticker
        watchdogManager.start(); // begin the Watchdog "removed N cheaters" stats broadcast
        if (graveManager != null) graveManager.start(); // restore graves + start the expiry/heal timer
        if (crownManager != null) crownManager.registerRecipes(); // add the per-material crown crafting recipes
        veinMinerManager.installDatapack(); // write the VeinMiner datapack to <world>/datapacks if missing
        authManager.start(); // begin the pending-code / throttle sweep
        webDashboard.reload(); // start the LAN dashboard if web.enabled

        getLogger().info("TriCore enabled (auth" + (authManager.isEnabled() ? "" : ":off")
                + (floodgateHook.isEnabled() ? ", floodgate" : "") + ", homes, warps, tpa, afk, discord).");
    }

    /**
     * The anti-cheat manager, exposed so cross-module RPG/dungeon code can open a sanctioned-ability window
     * ({@link WatchdogManager#beginAbilityWindow}) and arm launch grace ({@link WatchdogManager#launchGrace})
     * for legitimate custom combat/mobility. May be null very early in startup / if construction failed.
     */
    public WatchdogManager getWatchdogManager() {
        return watchdogManager;
    }

    /**
     * The Dungeons + RPG custom-item registry (id → def, the single item builder), or null when the dungeon
     * module is off ({@code modules.dungeon: false}). Later dungeon/RPG systems (loot, keys, smithing) resolve
     * canon items through this; nothing here is player-facing on its own.
     */
    public com.tricore.item.CustomItemRegistry getCustomItemRegistry() {
        return customItemRegistry;
    }

    /** The Graves manager, or null when {@code modules.graves} is off. Used by the player-transfer tool. */
    public com.tricore.grave.GraveManager getGraveManager() {
        return graveManager;
    }

    /** The Monument module, or null when {@code modules.monument} is off. Used by the player-transfer tool. */
    public MonumentModule getMonumentModule() {
        return monumentModule;
    }

    /** The Dungeons module, or null when {@code modules.dungeon} is off. Used by the player-transfer tool. */
    public com.tricore.dungeon.DungeonModule getDungeonModule() {
        return dungeonModule;
    }

    @Override
    public void onDisable() {
        if (rpgModule != null) rpgModule.disable();
        if (dungeonModule != null) dungeonModule.disable();
        if (monumentModule != null) monumentModule.disable();
        if (pickMeUpManager != null) pickMeUpManager.shutdown();
        if (crownManager != null) crownManager.unregisterRecipes();
        if (graveManager != null) graveManager.stop();
        if (healthIndicatorManager != null) healthIndicatorManager.clearAll();
        if (webDashboard != null) webDashboard.stop();
        if (warManager != null) warManager.stop();
        if (tradeManager != null) tradeManager.shutdown(); // refund live trades before anything else tears down
        if (factionManager != null) factionManager.saveAllEchests(); // flush shared ender chests before the DB drains
        if (syncManager != null) syncManager.unregister();
        if (watchdogManager != null) watchdogManager.stop();
        if (afkManager != null) afkManager.stop();
        if (tabManager != null) tabManager.stop();
        if (nametagManager != null) nametagManager.stop();
        if (discordBridge != null) {
            discordBridge.announceServerStop(); // best-effort "server stopping" before the bot disconnects
            discordBridge.shutdown();
        }
        if (discordBot != null) discordBot.shutdown();
        if (teleportManager != null) teleportManager.shutdown();
        if (authManager != null) authManager.shutdown();
        if (tpaManager != null) tpaManager.shutdown();
        if (database != null) database.close();
    }

    /**
     * Reads the Discord bot token from {@code plugins/TriCore/.env} (auto-created empty on first
     * run), falling back to the {@code DISCORD_BOT_TOKEN} environment variable. Returns null if unset,
     * in which case the bot stays offline and Discord login reports as unavailable.
     */
    private String loadDiscordToken() {
        Path envFile = getDataFolder().toPath().resolve(".env");
        if (!Files.exists(envFile)) {
            try {
                Files.createDirectories(envFile.getParent());
                Files.writeString(envFile, """
                        # Paste your Discord bot token here, then run /tricore reload or restart.
                        # The bot needs the MESSAGE CONTENT privileged intent enabled in the
                        # Discord Developer Portal (Bot -> Privileged Gateway Intents).
                        DISCORD_BOT_TOKEN=
                        """, StandardCharsets.UTF_8);
                getLogger().info("Created " + envFile + " — add your Discord bot token there.");
            } catch (IOException e) {
                getLogger().warning("Could not create .env: " + e.getMessage());
            }
        }
        String token = DotEnv.get(envFile, "DISCORD_BOT_TOKEN");
        return token != null ? token : System.getenv("DISCORD_BOT_TOKEN");
    }

    /**
     * Constructs and connects TriCore's own Discord bot. Idempotent-safe to re-run from {@link #reloadAll()}
     * only when {@code discordBot} is null (i.e. it never came up) — so an admin who pastes their token into
     * {@code .env} and runs {@code /tricore reload} brings the bot online without a full restart.
     *
     * <p>A Discord/JDA failure must NEVER take down the plugin: a missing runtime library surfaces as an
     * Error (NoClassDefFoundError), so the whole init is guarded against any Throwable. On failure the bot
     * is left null and Discord features simply report as unavailable. The privileged GUILD_MEMBERS intent
     * is only requested when role sync or role-gated registration is configured.
     */
    private void startDiscordBot() {
        boolean needsGuildMembers = roleSyncManager.isEnabled()
                || !getConfig().getStringList("discord.require-role-ids").isEmpty();
        try {
            DiscordBot bot = new DiscordBot(this, loadDiscordToken(), getConfig().getString("discord.activity", ""),
                    needsGuildMembers, authManager::handleDiscordDm, discordBridge::onGuildMessage,
                    discordBridge::onSlashCommand);
            discordBridge.setBot(bot);
            // Interactive /faction manager (buttons/selects/modals) — registered before the gateway starts.
            bot.setExtraListener(new FactionDiscordController(this, factionManager));
            bot.setReadyCallback(() -> {
                discordBridge.announceServerStart(); // "server online" once connected
                // Hop to the main thread: publishList() reads faction fields that are written on the main thread.
                getServer().getScheduler().runTask(this, factionManager::publishList);
            });
            bot.setRoleUpdateHandler(roleSyncManager::onDiscordRolesChanged);
            if (bot.start()) {
                discordBot = bot;
                discordBridge.start();
            } else {
                bot.shutdown();     // no token / build failed — leave discordBot null so reload can retry
                discordBot = null;
            }
        } catch (Throwable t) {
            discordBot = null;
            getLogger().warning("Discord bot could not start (" + t + ") — Discord features unavailable.");
        }
        authManager.setDiscordBot(discordBot);
        roleSyncManager.setBot(discordBot);
        authManager.setAuthCallback(roleSyncManager::syncPlayer); // sync LuckPerms groups after auth
    }

    /** Reloads config + messages and pushes fresh settings into every subsystem. */
    public void reloadAll() {
        reloadConfig();
        messages.reload();
        auditLog.reload();
        ipGuard.reload();
        authManager.reload();
        homeManager.reload();
        tpaManager.reload();
        teleportManager.reload();
        chatManager.reload();
        spawnManager.reload();
        rtpManager.reload();
        xrayManager.reload();
        watchdogManager.reload();
        veinMinerManager.reload();
        healthIndicatorManager.reload();
        if (monumentModule != null) monumentModule.reload();
        if (graveManager != null) graveManager.reload();
        if (combatManager != null) combatManager.reload();
        if (pickMeUpManager != null) pickMeUpManager.reload();
        if (crownManager != null) {
            crownManager.reload();
            crownManager.registerRecipes(); // re-apply recipes with any changed config
        }
        // Re-read the item-model toggle so an admin can flip it live once the resource pack ships. (Enabling
        // modules.dungeon itself still needs a restart, matching every other module's construct-time gate.)
        if (customItemRegistry != null) {
            customItemRegistry.factory().setUseItemModels(getConfig().getBoolean("dungeon.use-item-models", false));
        }
        if (rpgModule != null) rpgModule.reload();
        if (dungeonModule != null) dungeonModule.reload();
        vanishManager.reload();
        warpManager.reload();
        roleSyncManager.reload();
        factionManager.reload();
        warManager.reload();
        regionGuard.reload();
        tradeManager.reload();
        syncManager.reload();
        syncManager.register(); // pick up a newly-enabled sync channel
        webDashboard.reload(); // apply web.* changes (start/stop/rebind)
        tabManager.stop();
        tabManager.reload();
        tabManager.start();
        if (nametagManager != null) {
            nametagManager.stop();
            nametagManager.reload();
            nametagManager.start();
        }
        afkManager.stop();
        afkManager.reload();
        afkManager.start();
        discordBridge.reload();
        // If the bot never started (e.g. token was missing at boot), a reload after adding the token to
        // .env brings it online — matching the .env instructions ("run /tricore reload or restart").
        if (discordBot == null) startDiscordBot();
    }

    private <T extends CommandExecutor> void register(T executor, String... names) {
        for (String name : names) {
            PluginCommand command = getCommand(name);
            if (command == null) {
                getLogger().warning("Command /" + name + " is missing from plugin.yml — skipping.");
                continue;
            }
            command.setExecutor(executor);
            if (executor instanceof TabCompleter completer) {
                command.setTabCompleter(completer);
            }
        }
    }
}
