package studio.replaydesk;

import com.replaymod.pathing.properties.TimestampProperty;
import com.replaymod.replaystudio.pathing.path.Keyframe;
import com.replaymod.simplepathing.SPTimeline;

/** Replay's time path is a piecewise linear map from shot time to recording time. */
final class ClipClock {
    static int recordingAt(SPTimeline model, int shot, int duration) {
        Keyframe before = null;
        for (Keyframe key : model.getTimePath().getKeyframes()) {
            if (key.getTime() >= shot) {
                if (before == null) return bound(stamp(key) + shot - key.getTime(), duration);
                double f = (shot - before.getTime()) / (double)(key.getTime() - before.getTime());
                return bound(Math.round(stamp(before) + f * (stamp(key) - stamp(before))), duration);
            }
            before = key;
        }
        return bound(before == null ? shot : stamp(before) + shot - before.getTime(), duration);
    }

    static int shotAt(SPTimeline model, int stamp, int hint) {
        Keyframe before = null;
        long best = -1;
        for (Keyframe key : model.getTimePath().getKeyframes()) {
            int end = stamp(key);
            if (before == null) {
                if (stamp < end) best = Math.max(0, key.getTime() + stamp - end);
            } else {
                int start = stamp(before);
                if (stamp >= Math.min(start, end) && stamp <= Math.max(start, end)) {
                    long candidate = start == end ? Math.clamp((long)hint, before.getTime(), key.getTime())
                            : before.getTime() + Math.round((double)(stamp - start) / (end - start) * (key.getTime() - before.getTime()));
                    if (best < 0 || Math.abs(candidate - hint) < Math.abs(best - hint)) best = candidate;
                }
            }
            if (stamp == end && (best < 0 || Math.abs(key.getTime() - hint) < Math.abs(best - hint))) best = key.getTime();
            before = key;
        }
        if (best >= 0) return bound(best, Integer.MAX_VALUE);
        return bound(before == null ? stamp : before.getTime() + stamp - stamp(before), Integer.MAX_VALUE);
    }

    private static int stamp(Keyframe key) {
        return key.getValue(TimestampProperty.PROPERTY).orElseThrow();
    }

    private static int bound(long value, int max) { return Math.clamp(value, 0, max); }
}
