package com.replaymod.simplepathing.desk;

import com.replaymod.pathing.properties.TimestampProperty;
import com.replaymod.replaystudio.pathing.path.Keyframe;
import com.replaymod.simplepathing.SPTimeline;

/**
 * Relates time on the timeline to time in the replay, as laid down by the time keyframes.
 * <p>
 * Between two of them the replay advances linearly. Where the timeline does not say, i.e. before the first and after
 * the last one, the replay is taken to run at normal speed, which for a timeline without any makes the two the same.
 */
final class ReplayClock {
    private ReplayClock() {
    }

    /** @return the time in the replay which is showing at the given time on the timeline */
    static int replayTimeAt(SPTimeline timeline, int time, int replayDuration) {
        Keyframe before = null;
        for (Keyframe keyframe : timeline.getTimePath().getKeyframes()) {
            if (keyframe.getTime() >= time) {
                if (before == null) {
                    return clamp(replayTime(keyframe) + time - keyframe.getTime(), replayDuration);
                }
                double fraction = (time - before.getTime()) / (double) (keyframe.getTime() - before.getTime());
                int from = replayTime(before);
                return clamp(Math.round(from + fraction * (replayTime(keyframe) - from)), replayDuration);
            }
            before = keyframe;
        }
        return clamp(before == null ? time : replayTime(before) + time - before.getTime(), replayDuration);
    }

    /**
     * @param near the replay may show the same time more than once, e.g. while it is held still or after having been
     *             taken backwards, of which the occasion closest to this time on the timeline is chosen
     * @return the time on the timeline at which the given time in the replay is showing
     */
    static int timeAt(SPTimeline timeline, int replayTime, int near) {
        Keyframe before = null;
        long best = -1;
        for (Keyframe keyframe : timeline.getTimePath().getKeyframes()) {
            int to = replayTime(keyframe);
            long candidate = -1;
            if (before == null) {
                if (replayTime < to) {
                    candidate = Math.max(0, keyframe.getTime() + replayTime - to);
                }
            } else {
                int from = replayTime(before);
                if (from == to) {
                    if (replayTime == from) {
                        candidate = Math.max(before.getTime(), Math.min(keyframe.getTime(), near));
                    }
                } else if (replayTime >= Math.min(from, to) && replayTime <= Math.max(from, to)) {
                    double fraction = (replayTime - from) / (double) (to - from);
                    candidate = before.getTime() + Math.round(fraction * (keyframe.getTime() - before.getTime()));
                }
            }
            if (candidate >= 0 && (best < 0 || Math.abs(candidate - near) < Math.abs(best - near))) {
                best = candidate;
            }
            before = keyframe;
        }
        if (best < 0) {
            best = before == null ? replayTime : before.getTime() + replayTime - replayTime(before);
        }
        return clamp(best, Integer.MAX_VALUE);
    }

    private static int replayTime(Keyframe keyframe) {
        return keyframe.getValue(TimestampProperty.PROPERTY).orElseThrow(IllegalStateException::new);
    }

    private static int clamp(long value, int max) {
        return (int) Math.max(0, Math.min(max, value));
    }
}
