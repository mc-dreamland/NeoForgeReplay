package com.replaymod.simplepathing.desk;

import com.replaymod.pathing.properties.CameraProperties;
import com.replaymod.pathing.properties.SpectatorProperty;
import com.replaymod.replay.ReplayHandler;
import com.replaymod.replay.camera.CameraEntity;
import com.replaymod.replaystudio.pathing.path.Keyframe;
import com.replaymod.replaystudio.pathing.path.Path;
import com.replaymod.replaystudio.pathing.path.Timeline;
import com.replaymod.replaystudio.pathing.serialize.TimelineSerialization;
import com.replaymod.simplepathing.InterpolatorType;
import com.replaymod.simplepathing.SPTimeline;
import org.apache.commons.lang3.tuple.Triple;

import java.io.IOException;
import java.util.Collection;
import java.util.Collections;

/**
 * The desk lets the user key as little as a single value, whereas a path can only be played with the camera and the
 * replay time both spelled out from start to end. This fills in the rest the way the desk shows it while scrubbing,
 * on a copy, so none of it ends up in the user's timeline or its history.
 */
public final class PlaybackTimeline {
    private PlaybackTimeline() {
    }

    /** @return the given timeline if it is fit for playback already or beyond help, a completed copy otherwise */
    public static SPTimeline complete(SPTimeline project, ReplayHandler handler) {
        return complete(project, handler.getReplayDuration(), handler.getCameraEntity());
    }

    /** @param camera where to have the camera if the timeline does not say, may be {@code null} */
    static SPTimeline complete(SPTimeline project, int duration, CameraEntity camera) {
        long start = Long.MAX_VALUE;
        long end = -1;
        for (Path path : project.getTimeline().getPaths()) {
            for (Keyframe keyframe : path.getKeyframes()) {
                start = Math.min(start, keyframe.getTime());
                end = Math.max(end, keyframe.getTime());
            }
        }
        if (end < 0) {
            return project; // nothing to play
        }
        if (start == end) {
            // A lone moment in time, give it some room to be watched and rendered
            end = Math.max(end, Math.max(1, Math.min(1000, duration)));
        }

        Path timePath = project.getTimePath();
        if (!project.getPositionPath().getSegments().isEmpty()
                && timePath.getKeyframe(0) != null && timePath.getKeyframe(end) != null) {
            return project;
        }

        SPTimeline copy = copy(project);
        // Only ever applies to the stretches added below, across each of which the camera stays put
        copy.setDefaultInterpolatorType(InterpolatorType.LINEAR);
        if (project.getEntityTracker() != null) {
            copy.setEntityTracker(project.getEntityTracker());
        }
        completeTime(project, copy, duration, (int) end);
        completePosition(copy, camera, end);
        return copy;
    }

    private static SPTimeline copy(SPTimeline project) {
        try {
            TimelineSerialization serialization = new TimelineSerialization(project, null);
            String serialized = serialization.serialize(Collections.singletonMap("", project.getTimeline()));
            Timeline timeline = serialization.deserialize(serialized).get("");
            return new SPTimeline(timeline);
        } catch (IOException e) {
            throw new IllegalStateException("Copying timeline", e);
        }
    }

    /** Spells out what {@link ReplayClock} assumes of the time before the first and after the last time keyframe. */
    private static void completeTime(SPTimeline project, SPTimeline copy, int duration, int end) {
        Collection<Keyframe> keyframes = project.getTimePath().getKeyframes();
        int first = -1;
        int last = -1;
        for (Keyframe keyframe : keyframes) {
            if (first < 0) {
                first = (int) keyframe.getTime();
            }
            last = (int) keyframe.getTime();
        }

        if (first != 0) {
            copy.addTimeKeyframe(0, ReplayClock.replayTimeAt(project, 0, duration));
            if (first > 0) {
                // Counting back from the first keyframe, the replay may be at its beginning before the timeline is
                int replayStart = first - ReplayClock.replayTimeAt(project, first, duration);
                if (replayStart > 0 && replayStart < first) {
                    copy.addTimeKeyframe(replayStart, 0);
                }
            }
        }
        if (last < end) {
            // and likewise at its end before the timeline is, counting on from the last one
            int from = Math.max(0, last);
            long replayEnd = (long) from + duration - ReplayClock.replayTimeAt(project, from, duration);
            if (replayEnd > from && replayEnd < end) {
                copy.addTimeKeyframe(replayEnd, duration);
            }
            copy.addTimeKeyframe(end, ReplayClock.replayTimeAt(project, end, duration));
        }
    }

    /** Has a camera which is keyed once or not at all stay where it is for the whole of the timeline. */
    private static void completePosition(SPTimeline copy, CameraEntity camera, long end) {
        Path path = copy.getPositionPath();
        if (path.getKeyframes().isEmpty()) {
            if (camera == null) {
                return; // left for the regular validation to complain about
            }
            copy.addPositionKeyframe(0, camera.getX(), camera.getY(), camera.getZ(),
                    camera.getYaw(), camera.getPitch(), camera.roll, -1);
        }
        if (path.getKeyframes().size() == 1) {
            Keyframe only = path.getKeyframes().iterator().next();
            Triple<Double, Double, Double> position = only.getValue(CameraProperties.POSITION).orElseThrow(IllegalStateException::new);
            Triple<Float, Float, Float> rotation = only.getValue(CameraProperties.ROTATION).orElseThrow(IllegalStateException::new);
            int spectated = only.getValue(SpectatorProperty.PROPERTY).orElse(-1);
            for (long time : new long[]{0, end}) {
                if (only.getTime() != time) {
                    copy.addPositionKeyframe(time, position.getLeft(), position.getMiddle(), position.getRight(),
                            rotation.getLeft(), rotation.getMiddle(), rotation.getRight(), spectated);
                }
            }
        }
    }
}
