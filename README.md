# TriCore

**An all-in-one server-essentials plugin for PaperMC** — Discord-linked authentication (offline/Floodgate), homes, warps, teleport requests, player trading, factions, chat/tab formatting, spawn, RTP, AFK, playtime, vanish, X-ray alerts, a self-hosted Discord bridge, a LAN web dashboard, and pluggable SQLite/MySQL storage. One config, one message file, one database, one live `/tricore reload`.

TriCore replaces a whole stack of separate plugins (an auth plugin, Essentials, a TPA plugin, a Discord bridge, a factions plugin, …) with a single coherent codebase where every subsystem shares the same teleport pipeline, storage layer, and injection-safe MiniMessage renderer.

---

## Table of Contents

- [Features](#features)
- [Requirements](#requirements)
- [Building from Source](#building-from-source)
- [Installation](#installation)
- [Discord Bot Setup](#discord-bot-setup)
- [Commands](#commands)
- [Permissions](#permissions)
- [Configuration](#configuration)
- [Storage](#storage)
- [Web Dashboard](#web-dashboard)
- [Module Overview](#module-overview)

---

## Features

### Authentication (`com.tricore.auth`)
- **Discord-linked registration:** `/register` issues a one-time code the player DMs to the bot; the bot links their Discord, generates a password, DMs it back, and logs them in.
- **Password login:** `/login <password>` works even when Discord is down. Players rotate their password by DMing the bot `changepassword <new>` (strength policy enforced).
- **Account linking:** `/link` attaches a Discord account to an existing account **without** rotating the password (so Floodgate / force-registered / pre-Discord accounts can gain a link for role-sync and 2FA); `/unlink` clears it.
- **Recovery:** `/forgotpassword` in-game, or DMing the bot `forgotpassword`, re-issues a password to the linked Discord. `/authadmin resetpassword` does an admin reset without flipping auto-login.
- **Brute-force lockout:** a persisted per-account+IP sliding-window throttle with escalating backoff that survives reconnects (`/authadmin unlock <player|ip>` clears it; `tricore.auth.bypass.lockout` exempts).
- **Managed sessions:** returning from a trusted IP within the window skips the login prompt; sessions are **revocable** — logout, password change/reset, `/unregister`, and `/authadmin logout` all invalidate them.
- **Discord 2FA (opt-in):** a login from a new IP (or every login) DMs the linked user a yes/no approval before completing. Trusted-IP pinning remembers every IP an account has succeeded from.
- **IP allow/deny + alt detection:** CIDR allow/deny lists checked at connect (before the account loads); optional staff alert when more than *N* accounts share a login IP.
- **Security audit log:** logins, lockouts, registrations, password changes, links, and every `/authadmin` action are recorded to the database (`/authadmin audit [player|recent]`) and high-severity events mirror to a Discord security channel.
- **Lockdown of unauthenticated players:** movement freeze, chat/command block (with an allow-list), and blocking of interaction, block changes, inventory, drops/pickup, damage, and hunger — each toggleable, plus a blindness effect.
- **Bedrock pass-through:** Floodgate players are auto-authenticated on join (soft dependency).
- **Security:** PBKDF2-HMAC-SHA256 (210k iterations, 16-byte salt) with constant-time verification. Tokens live in `.env`, never `config.yml`. A Discord/JDA failure never disables the plugin.

### Homes & Spawn (`com.tricore.home`)
- Multiple named homes with per-rank limits (`tricore.home.limit.<n>`, `tricore.home.unlimited`, else the config default); smart `/home` disambiguation; admin variants work on offline players. Server spawn stored in its own `spawn.yml`.

### Warps (`com.tricore.warp`)
- Server-wide named teleports: `/warp <name>`, `/warps` (clickable menu), `/setwarp <name> [restricted]`, `/delwarp`. Optional per-warp access gate (`tricore.warp.access.<name>`), and a one-shot EssentialsX importer (`/warps import`). Routed through the shared teleport pipeline.

### Teleport, TPA & Trade (`com.tricore.teleport`, `.tpa`, `.trade`)
- **Shared pipeline:** warm-up (cancel-on-move / cancel-on-damage), post-teleport cooldown, confirmation sound, and bypass permissions — used by `/home`, `/spawn`, `/warp`, `/rtp`, and accepted `/tpa`.
- **TPA:** `/tpa`, `/tpahere`, accept/deny/cancel, expiry, per-sender cooldown, optional cross-world restriction.
- **Trade:** `/trade <player>` → `/tradeaccept` opens a **dupe-safe** dual trade window (each player edits only their own offer slots, the other side is a read-only mirror, both must confirm; any change resets both confirmations; every exit path refunds items). **Global by default** — works anywhere, cross-world. Can optionally be restricted to a **WorldGuard region** (`trade.region.require`), re-checked on move and at completion.

### Factions (`com.tricore.faction`)
- Identity + relations factions (no land/claims): `/faction` (`/f`) with `create`, `tag`, `color`, `invite`, `join`, `leave`, `kick`, `transfer`, `ally`/`enemy`/`neutral`, `info`, `list`, `disband`, plus an in-game GUI and an admin editor. A coloured `[TAG]` (a **1-6 character** label) shows in chat/tab and can be made **bold** and/or **italic** (`/f bold`, `/f italic`, or the GUI).
- **Roles & permissions (RBAC):** the leader defines custom ranked roles (`/f role create|delete|list|perm`) and assigns them (`/f setrole`, `/f roles`, or the GUI). Each role grants a bitmask of permissions — `INVITE`, `KICK`, `SET_RELATION`, `SET_TAG`, `SET_COLOR`, `SET_STYLE`, `MANAGE_ROLES`, `ASSIGN_ROLES`, `USE_ECHEST`. The leader implicitly has every permission; rank-based anti-escalation means a member can only manage roles/members strictly below their own rank and can't promote anyone to their level. Existing members default to a built-in "Member" role that keeps ender-chest access.
- **Faction chat:** `/fc` (or `/faction chat` / `/faction c`) with no arguments toggles a private members-only chat channel; with a message it sends a single line. Faction chat never leaks to global chat or the Discord relay.
- **Shared ender chest:** `/fechest` (or `/faction echest`) opens one inventory every member shares (persisted; size via `factions.echest-rows`; gated by the `USE_ECHEST` permission).
- Discord: a live faction-list embed, and an interactive `/faction` manager (buttons/selects/modals) for staff.

### Chat & Tab (`com.tricore.chat`, `.tab`)
- Per-message MiniMessage renderer with `<tag>`, `<faction>`, `<name>`, `<message>` placeholders; permission-gated prefix **tags** (gradients/rainbow/hex) and **name colours**; player input inserted injection-safe. Custom tab header/footer + coloured, tagged list names refreshed periodically.

### Quality of Life (`.afk`, `.stats`, `.hat`, `.rtp`, `.vanish`, `.xray`)
- **AFK:** `/afk [msg]`, auto-AFK after inactivity, optional idle-kick, `[AFK]` tab marker.
- **Playtime/Seen:** `/playtime [player]` (online **and** offline, read from vanilla stats) and `/seen <player>`.
- **Hat:** `/hat` wears the held item as a helmet.
- **RTP:** `/rtp` finds a random safe surface spot in a configurable ring (async chunk loading, area-uniform distribution).
- **Vanish:** `/vanish [player]` staff invisibility with buffs and fake join/leave.
- **X-ray alerts:** rate-based ore-mining detection to staff and optionally a Discord channel.

### Watchdog Anti-Cheat (`com.tricore.watchdog`)
- Automated, server-side anti-cheat modelled on Hypixel's Watchdog. Six checks — **reach**, **killaura** (look-angle + multi-target), **autoclick** (CPS), **fly**, **speed**, **nuker** — feed a per-player **violation level (VL)** that decays over time, so only *sustained* cheating escalates: staff **alert** → **kick** → **ban**.
- **Safety-first:** automatic bans are gated behind `watchdog.enable-auto-ban` (**off by default** — it alerts + kicks until you opt in). Extensive exemptions (creative/flight, elytra, riptide, vehicles, levitation, ice, water, climbables), a low-TPS guard, and post-teleport/knockback grace keep false positives away from legitimate players. Bans dispatch through a configurable command (any ban plugin) and mirror to Discord + the audit log; removals broadcast a Hypixel-style "removed a cheater" line, with a periodic "removed N cheaters in the last 24h" summary.
- Inspect live with `/watchdog` (`status` · `check <player>` · `reload`). Staff get `tricore.watchdog.bypass` (never checked) and `tricore.watchdog.alert` (see flags).

### VeinMiner enchantment (`com.tricore.veinminer`)
- A custom **`tricore:vein_miner`** enchantment (defined by a datapack TriCore auto-installs to `<world>/datapacks/`, driven by the plugin). Goes **only on pickaxes**. Breaking a block with it: an **ore** breaks the whole connected **vein**; anything else breaks a **3×3 area** (hammer/excavator style, aligned to the mined face).
- Extra blocks drop, cost durability, and respect region protection exactly like a normal mine — and are excluded from the Watchdog nuker and X-ray checks (via a shared break-guard) so vein-mining never flags you.
- Obtainable naturally: a VeinMiner **enchanted book** can roll into freshly generated (unlooted) Overworld chest loot, and **enchanting a pickaxe** at an enchanting table has a configurable chance to also grant it (`veinminer.loot.*`, `veinminer.enchanting-table.*`).
- Players can **shift + right-click** a VeinMiner pickaxe to toggle it **on/off for themselves** (saved across relogs); disable the toggle with `veinminer.allow-toggle: false`.
- Fully configurable (`veinminer.*`) and editable in the admin GUI: one-click **give** to a held pickaxe, **give an enchanted book**, and **remove** the enchantment from a held item. Or apply it with `/enchant <player> tricore:vein_miner 1` after the datapack loads (needs a restart or `/minecraft:reload`).

### Admin GUI (`com.tricore.admin`)
- `/tricore gui` opens an in-game editor for **(almost) every TriCore setting** — booleans toggle, numbers nudge on click (shift = ×10), strings are typed via a chat prompt. Every change writes `config.yml` and live-applies via `reloadAll`. **Discord is intentionally excluded** (it stays config-file-only).

### Discord Bridge (`com.tricore.discord`)
- Self-hosted JDA bot (no DiscordSRV). Two-way chat relay (embeds or a player-skin webhook), join/leave/death feeds (per-channel routing + custom embed colours), a batched **console feed** with remote command execution, and a **live server-status message** with player count (shows a ⚪ **whitelisted** state while the whitelist is on).
- Slash commands: `/mc`, `/players`, `/online`, `/say`, `/whitelist`, `/seen`, `/playtime`, and moderation `/ban`/`/kick`/`/unban`/`/tempban` (allowlist- or mod-role-gated). Optional staff-alert, security, and command-log channels — the command log can mirror **every player's** commands (`discord.command-log.all-players`) or only those with a permission node.
- **Role sync:** map Discord roles → LuckPerms groups (opt-in), reconciled on join and role change. Optional role-gated registration.

### Web Dashboard

New installations default to a disabled, loopback-only dashboard. Set a unique password from the server console with `tricore web password <new>`, then enable `web.enabled` and restart. Existing installations retain their local settings. Rotate any password previously shared in a configuration file. (`com.tricore.web`)
- A dependency-free LAN web page (JDK HTTP server) to view live stats and manage factions, players, and LuckPerms roles. PBKDF2 login + CSRF + HttpOnly/SameSite cookies + per-IP lockout. See [Web Dashboard](#web-dashboard).

---

## Requirements

| Requirement | Details |
|---|---|
| Server | **PaperMC**, `api-version` **26.2** |
| Java | **Java 25** |
| Bedrock (optional) | [Floodgate](https://geysermc.org/) / Geyser — Bedrock login pass-through (soft dependency) |
| Permissions (optional) | [LuckPerms](https://luckperms.net/) — required only for Discord role → group sync |
| Regions (optional) | [WorldGuard](https://enginehub.org/worldguard) 7.0.x — required only for region-gated `/trade` (soft dependency) |
| Discord (optional) | A self-hosted bot application with the **MESSAGE CONTENT** intent (plus **SERVER MEMBERS** if you use role sync / role-gated registration) |

Runtime libraries (`sqlite-jdbc`, `JDA`, and — for the MySQL backend — `HikariCP` + the MariaDB driver) are downloaded automatically by Paper via `plugin.yml`'s `libraries:` block; you do not shade them. WorldGuard/WorldEdit are provided by the server at runtime.

---

## Building from Source

TriCore builds with Gradle (Kotlin DSL) on the Java 25 toolchain:

```bash
./gradlew build
```

The output jar is `build/libs/TriCore-<version>.jar` (e.g. `TriCore-1.3.0.jar`). `processResources` expands `${version}` into `plugin.yml`.

> If your default `JAVA_HOME` isn't a JDK 25, point Gradle at one: `JAVA_HOME="/path/to/jdk-25" ./gradlew build`.

---

## Installation

1. Build the jar (above) or download a release.
2. Drop `TriCore-<version>.jar` into `plugins/`.
3. Start the server **once**. TriCore generates `plugins/TriCore/` with `config.yml`, `messages.yml`, `.env` (empty — for the Discord token), `tricore.db` (SQLite), and, after the first `/setspawn`, `spawn.yml`.
4. Stop, edit `config.yml` (and `.env` for Discord), then start again.
5. Apply changes at runtime with **`/reload TriCore`**, **`/tricore reload`** (alias `/tc`), or **`/tpareload`**.

> Messages use **MiniMessage** (not legacy `&` codes). Set a message to an empty string to silence it. **Config upgrades are automatic:** new keys added by a TriCore update are merged into your existing `config.yml`/`messages.yml` on start **without touching your existing values** (a `config-version` + migrator handles renames).
>
> Deploying to a live server? See **[docs/DEPLOYMENT.md](docs/DEPLOYMENT.md)** — build, SSH, jar-swap, and how the config is preserved on every upgrade.

---

## Discord Bot Setup

The Discord bridge is optional; without a token the plugin runs normally and Discord features report unavailable.

1. Create an application + bot in the [Discord Developer Portal](https://discord.com/developers/applications) and copy its **token**.
2. Enable the **MESSAGE CONTENT** privileged intent (required to read DMed codes and relay chat). Enable **SERVER MEMBERS** too if you use role sync or role-gated registration.
3. Invite the bot with the `bot` and `applications.commands` scopes.
4. Put the token in `plugins/TriCore/.env`:
   ```dotenv
   DISCORD_BOT_TOKEN=your-bot-token-here
   ```
   (Falls back to the `DISCORD_BOT_TOKEN` environment variable if the `.env` value is blank.)
5. Set the channel snowflake IDs you want under `discord:` in `config.yml` (chat, console, status, security, staff, command-log, faction-list, join-leave, death). Blank disables that feature.

**Access tiers:** `discord.console-command-users` (Discord user IDs) get RCON-equivalent power (`/mc` + the console channel); `discord.mod-role-ids` (role IDs) may use only the moderation slash commands.

---

## Commands

Player commands default to everyone; admin/staff commands default to op. When `auth.enabled` is true, gameplay commands additionally require the player to be logged in.

| Command | Description | Aliases |
|---|---|---|
| `/register` | Start Discord registration (issues a code to DM the bot) | `reg` |
| `/login <password>` | Log in with the bot-issued password | `l` |
| `/logout` | End your session and re-lock | — |
| `/unregister confirm` | Delete your account (two-step) | — |
| `/forgotpassword` | DM a new password to your linked Discord | — |
| `/link` / `/unlink` | Link/unlink a Discord account (no password change) | — |
| `/authadmin <forceregister\|unregister\|forcelogin\|resetpassword\|unlock\|logout\|audit\|reload> …` | Auth admin tools (work on offline players) | `authme` |
| `/sethome [name]` · `/home [name]` · `/delhome [name]` · `/homes` | Manage/teleport to your homes | — |
| `/admindelhome <player> <home>` · `/adminlisthomes <player>` | Manage others' homes (offline OK) | — |
| `/warp [name]` · `/warps` · `/setwarp <name> [restricted]` · `/delwarp <name>` | Server warps (`/warps import` imports EssentialsX) | — |
| `/tpa <player>` · `/tpahere <player>` · `/tpaccept` · `/tpdeny` · `/tpacancel` | Teleport requests | `tpyes`, `tpno`/`tpadeny` |
| `/trade <player\|accept\|deny\|cancel> [player]` · `/tradeaccept [player]` | Player trading (global by default; optional region gate) | `tradeyes` |
| `/faction …` | Factions (create/tag/color/bold/italic/invite/join/leave/kick/transfer/ally/enemy/neutral/role/setrole/roles/echest/chat/info/list/disband/gui/admin) | `f` |
| `/fc [message]` | Toggle faction chat, or send one faction-chat line | `factionchat` |
| `/fechest` | Open your faction's shared ender chest | `factionechest` |
| `/hat` | Wear the held item as a hat | — |
| `/chattag <tag\|none>` / `/chattag <player> <tag\|none>` · `/chatcolor <color\|none>` | Chat tag & name colour | `chatcolour` |
| `/spawn` · `/setspawn` | Teleport to / set the server spawn | — |
| `/rtp` | Random safe surface teleport | `wild`, `randomtp` |
| `/afk [message]` | Toggle AFK | — |
| `/playtime [player]` · `/seen <player>` | Playtime (online/offline) and last-seen | — |
| `/vanish [player]` | Toggle staff vanish | `v` |
| `/watchdog <status\|check <player>\|reload>` | Inspect/control the Watchdog anti-cheat | `wd`, `anticheat` |
| `/reload <all\|plugin>` | Reload every plugin's config, or one plugin by folder name | — |
| `/tricore <gui\|reload\|info\|rolesync <player>\|web [password <new>]\|migrate mysql>` | Plugin admin (`gui` = in-game settings editor) | `tc` |
| `/tpareload` | Runtime config reload (console-usable) | — |

---

## Permissions

Player nodes default **true**; staff/admin nodes default **op**.

| Node | Default | Node | Default |
|---|:--:|---|:--:|
| `tricore.auth.register` / `.login` / `.logout` / `.unregister` | true | `tricore.auth.admin` | op |
| `tricore.auth.bypass.lockout` | op | `tricore.auth.alerts` | op |
| `tricore.home.set` / `.use` / `.delete` / `.list` | true | `tricore.home.admin` / `.unlimited` | op |
| `tricore.home.limit.<n>` | — | `tricore.tpa.request`/`.here`/`.accept`/`.deny`/`.cancel` | true |
| `tricore.teleport.bypass.warmup` / `.cooldown` | op | `tricore.trade.use` | true |
| `tricore.warp.use` | true | `tricore.warp.set` / `.access.*` | op |
| `tricore.faction.use` | true | `tricore.faction.admin` | op |
| `tricore.hat.use` | true | `tricore.chat.use` | true |
| `tricore.chat.tag.*` / `.color.*` / `.admin` | op | `tricore.spawn.set` | op |
| `tricore.afk.use` | true | `tricore.afk.exempt` | op |
| `tricore.playtime` / `tricore.seen` | true | `tricore.mod` | op |
| `tricore.xray.alert` / `.bypass` | op | `tricore.vanish.use` / `.others` / `.see` | op |
| `tricore.watchdog.admin` / `.alert` / `.bypass` | op | `tricore.admin` / `.reload` | op |
| `tricore.reload` | op | | |

> `/spawn`, `/rtp`, `/link`, `/unlink`, and `/forgotpassword` have no dedicated use-node — they're gated only by authentication. Teleport commands share one cooldown; grant the bypass nodes to skip warm-up/cooldown.

---

## Configuration

`config.yml` is heavily commented; the main sections:

- **`storage`** — `type: sqlite` (default) or `mysql` (with `mysql.host/port/database/username/password`). See [Storage](#storage).
- **`sync`** — cross-server cache invalidation for proxy networks (`enabled`, needs a shared MySQL backend).
- **`auth`** — timeouts, brute-force lockout (`max-login-attempts`, `attempt-window-minutes`, `lockout-*`), `register`/`forgot` cooldowns, `alt-threshold`, `trusted-ip`, `audit`, `ip.allow`/`ip.deny`, `session-duration-minutes`, `restrictions.*`, and the pre-auth `allowed-commands`.
- **`floodgate`** — `auto-login` for Bedrock players.
- **`discord`** — bot `activity`, code/password settings, `2fa.*`, `role-sync.*`, `require-role-ids`, all channel IDs (chat/console/status/security/staff/command-log/faction-list/join-leave/death), `command-log.{all-players, watched-permissions}`, `embed-colors.*`, an optional `chat-webhook-url`, `status-whitelisted`, and the DM reply `messages.*`.
- **`homes`** — `default-max-homes`.
- **`tpa`** — request timeout/cooldown, `allow-cross-world`.
- **`trade`** — request timeout/cooldown and `region.{require,id,allow-if-wg-missing}` (the WorldGuard gate; `id` defaults to `spawn`).
- **`teleport`** — `warmup-seconds` (default 5), `cancel-on-move`/`cancel-on-damage`, `cooldown-seconds` (default 20), `play-sound`/`sound`.
- **`rtp`** — `world`, `min/max-radius`, `center-x/z`, `max-attempts`.
- **`chat`** — `enabled`, `format`, `default-color`, `free-color`, `tab-format`, selectable `tags` (full MiniMessage) and `colors`.
- **`factions`** — `max-members`, `echest-rows`, `chat-format` (faction-chat MiniMessage layout), `free-color`, `colors`.
- **`web`** — the LAN dashboard (see [Web Dashboard](#web-dashboard)).
- **`tab`** — `enabled`, `refresh-seconds`, `header`/`footer`.
- **`afk`** — `auto-afk-seconds`, `idle-kick-seconds`, `check-seconds`, `broadcast`, `tab-marker`.
- **`vanish`** — buff toggles + `fake-messages`.
- **`xray`** — `enabled`, `discord-channel-id`, default `time-limit-seconds`, and per-block `blocks.<id>.{alert-every, time-limit-seconds}`.
- **`ban-announce`** — the in-game "ban hammer" broadcast + sound for EssentialsX/vanilla bans (`enabled`, `broadcast`, `to-discord-chat`, `play-sound`, `sound`).
- **`watchdog`** — the anti-cheat: `enabled`, `enable-auto-ban` (default false), `ban-command`, `broadcast-removals`, `discord-channel-id`, `min-tps`, `grace-millis`, `vl-decay.{amount, every-seconds}`, per-check `checks.<reach|killaura|autoclick|fly|speed|nuker>.{enabled, alert-vl, kick-vl, ban-vl, …}`, and `stats-broadcast.{enabled, interval-minutes, window-hours}`.
- **`veinminer`** — the VeinMiner enchantment: `enabled`, `vein.{enabled, max-blocks}`, `area.{enabled, size}`, `tool-appropriate-only`, `require-sneak`, `ignore-creative`, `allow-toggle` (shift+right-click on/off), `loot.{enabled, chance, overworld-only}` (book in chest loot), `enchanting-table.{enabled, chance}` (roll from a table). (Also editable via `/tricore gui`.)

---

## Storage

TriCore uses a pluggable `Storage` layer selected by `storage.type`:

- **SQLite** (default) — one file at `plugins/TriCore/tricore.db`, opened with `PRAGMA journal_mode = WAL`; every access is serialized.
- **MySQL / MariaDB** (`storage.type: mysql`) — a HikariCP pool via the MariaDB driver (LGPL; speaks the MySQL protocol), with case-insensitive collation to match SQLite. Removes the single-writer limit and is the prerequisite for cross-server sync.

Both back the same tables: `accounts`, `homes`, `chat_prefs`, `warps`, `login_attempts`, `sessions`, `audit_log`, `trusted_ips`, `factions`, `faction_members`, `faction_relations`, `faction_roles`, and `faction_echest`. Account deletion (`/unregister`) removes all of a player's child rows in one transaction (and disbands a faction they led), so a reused offline UUID can never inherit the previous owner's data. Additive migrations upgrade databases created by older versions.

**Migrating SQLite → MySQL:** configure `storage.mysql.*`, then run **`/tricore migrate mysql`** (non-destructive — it copies all persistent data into MySQL and never touches the SQLite file). When it finishes, set `storage.type: mysql` and restart.

The server spawn is stored separately in `plugins/TriCore/spawn.yml`.

---

## Web Dashboard

An optional local web page (JDK built-in HTTP server — no external service) for live stats and managing factions, players, and LuckPerms roles.

```yaml
web:
  enabled: false
  bind-address: "127.0.0.1"
  port: 8765
  username: "admin"
  password-hash: ""   # never plaintext; rotate with /tricore web password <new>
  session-minutes: 120
```

Login is PBKDF2-hashed with a CSRF token and an `HttpOnly; SameSite=Strict` cookie, plus per-IP lockout. **Security:** it can moderate players and edit permissions and it serves plain HTTP — **keep it on your LAN and never port-forward it to the public internet.** Rotate the password with `/tricore web password <new>`; check status with `/tricore web`.

---

## Module Overview

| Package | Responsibility |
|---|---|
| `com.tricore` | Plugin main class; wires managers, listeners, and commands; `reloadAll()` and shutdown. |
| `com.tricore.auth` | Authentication: register/login/lockdown, lockout, sessions, 2FA, trusted-IP, `IpGuard`, recovery, `/authadmin`, Floodgate hook. |
| `com.tricore.audit` | Security audit log + Discord security-channel mirroring. |
| `com.tricore.storage` | `Storage` interface, `SqliteStorage`, `MySqlStorage`, `StorageFactory`, `StorageMigrator`, and the data types. |
| `com.tricore.config` | `Messages` (injection-safe MiniMessage) and `ConfigMigrator` (config/messages upgrade-merge). |
| `com.tricore.home` / `.warp` | Homes + spawn; server warps (with EssentialsX import). |
| `com.tricore.teleport` / `.tpa` / `.trade` | Shared teleport pipeline; TPA requests; dupe-safe player trading. |
| `com.tricore.faction` | Factions (identity + relations), shared ender chest, GUI, Discord controller. |
| `com.tricore.region` | `RegionGuard` — WorldGuard soft-dependency bridge for region-gated features. |
| `com.tricore.chat` / `.tab` | Chat renderer + tags/colours; tab header/footer and list names. |
| `com.tricore.afk` / `.stats` / `.hat` / `.rtp` / `.vanish` / `.xray` | AFK; playtime/seen; `/hat`; random teleport; vanish; X-ray alerts. |
| `com.tricore.ban` / `.watchdog` | Ban-hammer announcer; automated Watchdog anti-cheat (VL-based reach/killaura/autoclick/fly/speed/nuker). |
| `com.tricore.veinminer` / `.admin` | VeinMiner enchantment (datapack + logic); `/tricore gui` in-game settings editor. |
| `com.tricore.monument` | Physical 12-relic progression Monument: PDC relic items, floating `ItemDisplay`s, pedestal lights, energy paths, Core stages + completion cinematic, `MonumentService` + events. Toggle `modules.monument`; see [docs/monument.md](docs/monument.md). |
| `com.tricore.health` | On-hit health indicator (action bar + temporary overhead nameplate) for players/entities. |
| `com.tricore.discord` | Self-hosted JDA bot + bridge: chat/join/leave/death, console feed, slash commands, status, faction controller, command log. |
| `com.tricore.role` | Discord role → LuckPerms group sync. |
| `com.tricore.sync` | Cross-server cache/auth-state propagation over plugin messaging. |
| `com.tricore.web` | LAN management dashboard (HTTP server, auth, JSON API, LuckPerms integration). |
| `com.tricore.gui` | Reusable chest-menu framework (`Menu`, `Items`, `ChatPrompt`). |
| `com.tricore.util` | `DotEnv`, `Durations`, and other dependency-free helpers. |

---

*TriCore — all-in-one server essentials for PaperMC. Version 2.3.0.*
