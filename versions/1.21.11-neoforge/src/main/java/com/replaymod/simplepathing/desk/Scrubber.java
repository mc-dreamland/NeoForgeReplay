package com.replaymod.simplepathing.desk;

import com.replaymod.replay.FullReplaySender;
import com.replaymod.replay.ReplaySender;
import net.minecraft.client.resource.language.I18n;

/**
 * Takes the replay wherever the user points on the desk's timeline.
 * <p>
 * Doing so pins the playhead: it stays at the chosen time on the timeline, paired with a time in the replay, until
 * the replay is set in motion again. By default that pairing is the one the time keyframes dictate, but the replay
 * can also be moved on its own, which is how a moment in it is lined up with one on the timeline before keying it.
 * <p>
 * Jumping within the replay can take a while, so requests are throttled and only the most recent one is carried out.
 */
final class Scrubber {
    /** How far, in milliseconds, the replay may end up from where it was sent before that is considered a miss. */
    private static final int TOLERANCE = 50;
    /** Jumps further ahead than this, as well as any jump backwards, have the replay rebuild the world. */
    private static final int CHEAP_JUMP = 5000;
    private static final long MIN_JUMP_INTERVAL_NANOS = 100_000_000;

    private final EditingDesk desk;

    private int time = -1;
    private int replayTime = -1;
    /** Where the replay is yet to be sent. */
    private int pending = -1;
    /** Where the replay has been sent, to be checked on once it had the chance to get there. */
    private int requested = -1;
    private boolean retried;
    private long nextJump;

    Scrubber(EditingDesk desk) {
        this.desk = desk;
    }

    boolean isPinned() {
        return time >= 0;
    }

    /** The time on the timeline the playhead is pinned to. */
    int getTime() {
        return time;
    }

    /** @return the time in the replay which is, or is about to be, on screen */
    int getReplayTime(int actual) {
        return isPinned() ? replayTime : actual;
    }

    boolean isSeeking() {
        return pending >= 0 || requested >= 0 || isHurrying(desk.handler.getReplaySender());
    }

    /** Has the playhead follow the replay again. */
    void release() {
        time = replayTime = pending = requested = -1;
    }

    /** Moves the playhead to the given time on the timeline, and the game to what the timeline has for that time. */
    void seek(int time) {
        this.time = time;
        this.replayTime = ReplayClock.replayTimeAt(desk.getTimeline(), time, desk.handler.getReplayDuration());
        LensProperty.applyAll(desk.getTimeline().getTimeline(), time, desk.handler);
        request();
    }

    /** Moves the replay to the given time while the playhead stays where it is. */
    void seekReplay(int replayTime) {
        if (!isPinned()) {
            time = desk.getPlayhead();
        }
        this.replayTime = Math.max(0, Math.min(desk.handler.getReplayDuration(), replayTime));
        request();
    }

    /** Has the most recent request carried out on the next tick, however recent the jump before it. */
    void hurry() {
        nextJump = 0;
    }

    private void request() {
        // The classic timeline's cursor is where keyframes are added and playback sets out from
        desk.pathing.timeline.setCursorPosition(time);
        pending = replayTime;
        requested = -1;
        retried = false;
        pause(desk.handler.getReplaySender());
    }

    /**
     * To be called once per frame.
     *
     * @param dragging whether the user is still at it, in which case expensive jumps are put off until they let go
     */
    void tick(boolean dragging) {
        ReplaySender sender = desk.handler.getReplaySender();
        if (!desk.isEditable() || !sender.isAsyncMode() || isHurrying(sender)) {
            return;
        }

        if (requested >= 0) {
            int expected = requested;
            requested = -1;
            pause(sender);
            int actual = sender.currentTimeStamp();
            if (Math.abs(actual - expected) > TOLERANCE) {
                if (!retried) {
                    retried = true;
                    pending = expected;
                } else {
                    // Settle for where the replay is, e.g. short of an end which is not where the meta data has it
                    time = ReplayClock.timeAt(desk.getTimeline(), actual, time);
                    replayTime = actual;
                    desk.showStatus(I18n.translate("replaymod.gui.desk.seekfailed", DeskTimeline.formatTime(actual, true)));
                }
            }
        }

        if (pending < 0) {
            if (isPinned() && !sender.paused() && !dragging) {
                release();
            }
            return;
        }
        if (System.nanoTime() < nextJump) {
            return;
        }
        int distance = pending - sender.currentTimeStamp();
        if (dragging && (distance < 0 || distance >= CHEAP_JUMP)) {
            return;
        }
        int target = pending;
        pending = -1;
        if (distance == 0) {
            return;
        }
        requested = target;
        pause(sender);
        desk.handler.doJump(target, true, false);
        nextJump = System.nanoTime() + MIN_JUMP_INTERVAL_NANOS;
    }

    private static void pause(ReplaySender sender) {
        if (!sender.paused() && !isHurrying(sender)) {
            sender.setReplaySpeed(0);
        }
    }

    private static boolean isHurrying(ReplaySender sender) {
        return sender instanceof FullReplaySender && ((FullReplaySender) sender).isHurrying();
    }
}
