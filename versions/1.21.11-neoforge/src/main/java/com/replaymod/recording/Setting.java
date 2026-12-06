package com.replaymod.recording;

import com.replaymod.core.SettingsRegistry;

public final class Setting<T> extends SettingsRegistry.SettingKeys<T> {
    // Login-time recording is not available in this build (recordings only start mid-session, see InstantRecording);
    // these remain solely because the shared ConnectionEventHandler references them, and are hidden from the GUI.
    public static final Setting<Boolean> RECORD_SINGLEPLAYER = make("recordSingleplayer", null, false);
    public static final Setting<Boolean> RECORD_SERVER = make("recordServer", null, false);
    public static final Setting<Boolean> AUTO_START_RECORDING = make("autoStartRecording", null, false);

    /** Whether a server may start recordings through the recording control channel. Stopping is always allowed. */
    public static final Setting<Boolean> AUTO_RECORD_MATCHES = make("autoRecordMatches", "autorecordmatches", false);
    public static final Setting<Boolean> INDICATOR = make("indicator", "indicator", true);
    public static final Setting<Boolean> AUTO_POST_PROCESS = make("autoPostProcess", null, true);
    public static final Setting<Boolean> RENAME_DIALOG = make("renameDialog", "rename_recording_dialog", true);
    /** Whether instant recordings start with the local player's inventory, experience and health. */
    public static final Setting<Boolean> RECORD_PLAYER_STATUS = make("recordPlayerStatus", "recordplayerstatus", true);

    private static <T> Setting<T> make(String key, String displayName, T defaultValue) {
        return new Setting<>(key, displayName, defaultValue);
    }

    public Setting(String key, String displayString, T defaultValue) {
        super("recording", key, displayString == null ? null : "replaymod.gui.settings." + displayString,
                defaultValue);
    }
}
