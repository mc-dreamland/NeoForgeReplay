# Replay Desk for NeoForge 1.21.11

Optional client companion for the lite branch. The editor uses one ruler for
camera, time, roll and FOV. Tools opens the original path editor.
Playback fills missing paths in a temporary copy. Keep the extension installed
when opening projects with custom roll or FOV properties.

## Build

Initialize the pinned submodules. Use JDK 21 and Python 3.11+.
From the repository root run

```sh
./gradlew -Preplaymod.targetVersion=1.21.11-neoforge :1.21.11-neoforge:build
python replaydesk/build.py GAME_DIR REPLAY_JAR
```

Use the final remapped Replay jar, including relocated jGui, for REPLAY_JAR.
GAME_DIR must contain a local 1.21.11 installation with versions/1.21.11/1.21.11.json
and the patched Minecraft client and NeoForge universal jars for 21.11.45
under libraries. Compilation uses runtime names. The script reads the base
mod version and pins the companion to that build. Install both jars in mods.
Remove the companion to restore the default UI.

## Manual checks

1. Open a recording. Click without dragging, then drag and release. Check for drift.
2. Scrub without creating a key. Add roll keys at 0 and 10 degrees.
3. Continue preview from the prompt. Confirm a 5 degree midpoint and no extra saved keys.
4. Save and reload the project. Verify the preview sky and a short PNG export.
