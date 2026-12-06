package com.replaymod.replay.production;

public enum ReplaySessionState {
    LIVE_IDLE,
    STARTING_RECORDING,
    LIVE_RECORDING,
    LIVE_PAUSED,
    FINALIZING_RECORDING,
    REPLAY_TRANSITION,
    REPLAY,
    RETURNING
}
