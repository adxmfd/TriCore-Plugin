@echo off
setlocal enableextensions
REM ============================================================================
REM  Swap TriCore -> 4.12.0   (DEV server C:\vanillamcdev)
REM  4.12.0 = ADMIN GUI faction management (cumulative: also carries the 4.11.x
REM  dungeon room-local/vex, NBT-discovery, vanish, and release-blocker fixes).
REM
REM  NEW: /tricore gui  ->  "Manage Factions" button:
REM    - Browse every faction (paged); click one to manage it.
REM    - "View / Edit Ender Chest": opens that faction's shared ender chest (the same
REM      one members use) - edits are saved when you close it.
REM    - "Add Player": type a player name to force-add them to the faction (bypasses
REM      invites; respects the member cap).
REM    - "Manage Members": paged player heads; left-click a non-leader to remove them
REM      from the faction (the leader is protected - transfer/disband first).
REM  All gated behind the existing tricore.admin GUI permission.
REM  340 JVM tests pass. Adversarial review applied.
REM
REM  RESOURCE PACK: UNCHANGED by this script (jar-only swap; server.properties + pack untouched).
REM  Run ONLY while the server is STOPPED, then start.bat. NEVER deletes plugins\TriCore\.
REM ============================================================================

set "BASE=C:\vanillamcdev"
set "STAGING=%BASE%\staging"

if not exist "%STAGING%\TriCore-4.12.0.jar" (
  echo ERROR: staged jar %STAGING%\TriCore-4.12.0.jar not found. Aborting.
  pause
  exit /b 1
)

if not exist "%BASE%\backups" mkdir "%BASE%\backups"

echo Backing up config + database (rollback point)...
if exist "%BASE%\plugins\TriCore\config.yml"   copy /Y "%BASE%\plugins\TriCore\config.yml"   "%BASE%\backups\config.yml.bak-pre-4.12.0"   >nul
if exist "%BASE%\plugins\TriCore\messages.yml" copy /Y "%BASE%\plugins\TriCore\messages.yml" "%BASE%\backups\messages.yml.bak-pre-4.12.0" >nul
if exist "%BASE%\plugins\TriCore\monument.yml" copy /Y "%BASE%\plugins\TriCore\monument.yml" "%BASE%\backups\monument.yml.bak-pre-4.12.0" >nul
if exist "%BASE%\plugins\TriCore\spawn.yml"    copy /Y "%BASE%\plugins\TriCore\spawn.yml"    "%BASE%\backups\spawn.yml.bak-pre-4.12.0"    >nul
if exist "%BASE%\plugins\TriCore\tricore.db"   copy /Y "%BASE%\plugins\TriCore\tricore.db"   "%BASE%\backups\tricore.db.bak-pre-4.12.0"   >nul

echo Removing old TriCore jar(s) from plugins...
del /Q "%BASE%\plugins\TriCore-*.jar" 2>nul

echo Installing TriCore-4.12.0.jar...
move /Y "%STAGING%\TriCore-4.12.0.jar" "%BASE%\plugins\TriCore-4.12.0.jar" >nul

echo Clearing any other stale staged TriCore jars...
del /Q "%STAGING%\TriCore-*.jar" 2>nul

echo.
echo Installed jar(s) in plugins:
dir "%BASE%\plugins\TriCore-*.jar"

echo.
echo Resource pack + server.properties: UNCHANGED by this script (jar-only swap).
echo Backups written to %BASE%\backups (config/messages/monument/spawn/db, -pre-4.12.0).
echo NEW in 4.12.0: /tricore gui -> Manage Factions (view ender chests + add/remove members).
echo      Done. Verify exactly ONE TriCore jar (4.12.0) above, then run start.bat.
pause
endlocal
