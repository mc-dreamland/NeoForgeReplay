package com.replaymod.simplepathing.desk;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.replaymod.pathing.properties.CameraProperties;
import com.replaymod.pathing.properties.SpectatorProperty;
import com.replaymod.replay.ReplayHandler;
import com.replaymod.replay.camera.CameraEntity;
import com.replaymod.replaystudio.pathing.path.Keyframe;
import com.replaymod.replaystudio.pathing.path.Path;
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
    /** @return the playhead if any of the path is left to be played from there, its very start otherwise */
    static int previewStart(int playhead, SPTimeline project) {
        long end = 0;
        for (Path path : project.getTimeline().getPaths()) {
            for (Keyframe keyframe : path.getKeyframes()) {
                end = Math.max(end, keyframe.getTime());
            }
        }
        return playhead < end ? playhead : 0;
    }

    private PlaybackTimeline() {
    }

    /** @return the given timeline if it is fit for playback already or beyond help, a completed copy otherwise */
    public static SPTimeline complete(SPTimeline project, ReplayHandler handler) {
        return complete(project, handler.getReplayDuration(), handler.getCameraEntity(), false);
    }

    /**
     * A video is rendered from the very beginning of its timeline, whereas what the user has keyed is what they want
     * to see of the replay, and no more.
     *
     * @return as with {@link #complete(SPTimeline, ReplayHandler)}, yet beginning with the first keyframe there is
     */
    public static SPTimeline forExport(SPTimeline project, ReplayHandler handler) {
        return complete(project, handler.getReplayDuration(), handler.getCameraEntity(), true);
    }

    /**
     * @param camera where to have the camera if the timeline does not say, may be {@code null}
     * @param fromFirstKeyframe whether the result is to begin with the first keyframe, as opposed to keeping its times
     */
    static SPTimeline complete(SPTimeline project, int duration, CameraEntity camera, boolean fromFirstKeyframe) {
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
        long from = fromFirstKeyframe ? start : 0;
        if (from == end) {
            // A lone moment in time, give it some room to be watched and rendered
            end = from + Math.max(1, Math.min(1000, duration));
        }

        Path timePath = project.getTimePath();
        if (from == 0 && !project.getPositionPath().getSegments().isEmpty()
                && timePath.getKeyframe(0) != null && timePath.getKeyframe(end) != null) {
            return project;
        }

        SPTimeline copy = copy(project, 0);
        // Only ever applies to the stretches added below, across each of which the camera stays put
        copy.setDefaultInterpolatorType(InterpolatorType.LINEAR);
        completeTime(project, copy, duration, (int) from, (int) end);
        completePosition(copy, camera, from, end);
        return from == 0 ? copy : copy(copy, -from);
    }

    /** @param shift by how much to move every keyframe of the copy along the timeline */
    private static SPTimeline copy(SPTimeline project, long shift) {
        try {
            TimelineSerialization serialization = new TimelineSerialization(project, null);
            String serialized = serialization.serialize(Collections.singletonMap("", project.getTimeline()));
            if (shift != 0) {
                JsonObject root = JsonParser.parseString(serialized).getAsJsonObject();
                for (JsonElement path : root.getAsJsonArray("")) {
                    for (JsonElement element : path.getAsJsonObject().getAsJsonArray("keyframes")) {
                        JsonObject keyframe = element.getAsJsonObject();
                        keyframe.addProperty("time", keyframe.get("time").getAsLong() + shift);
                    }
                }
                serialized = root.toString();
            }
            SPTimeline copy = new SPTimeline(serialization.deserialize(serialized).get(""));
            if (project.getEntityTracker() != null) {
                copy.setEntityTracker(project.getEntityTracker());
            }
            return copy;
        } catch (IOException e) {
            throw new IllegalStateException("Copying timeline", e);
        }
    }

    /** Spells out what {@link ReplayClock} assumes of the time before the first and after the last time keyframe. */
    private static void completeTime(SPTimeline project, SPTimeline copy, int duration, int from, int end) {
        Collection<Keyframe> keyframes = project.getTimePath().getKeyframes();
        int first = -1;
        int last = -1;
        for (Keyframe keyframe : keyframes) {
            if (first < 0) {
                first = (int) keyframe.getTime();
            }
            last = (int) keyframe.getTime();
        }

        if (first != from) {
            copy.addTimeKeyframe(from, ReplayClock.replayTimeAt(project, from, duration));
            if (first > from) {
                // Counting back from the first keyframe, the replay may be at its beginning before the timeline is
                int replayStart = first - ReplayClock.replayTimeAt(project, first, duration);
                if (replayStart > from && replayStart < first) {
                    copy.addTimeKeyframe(replayStart, 0);
                }
            }
        }
        if (last < end) {
            // and likewise at its end before the timeline is, counting on from the last one
            int running = Math.max(from, last);
            long replayEnd = (long) running + duration - ReplayClock.replayTimeAt(project, running, duration);
            if (replayEnd > running && replayEnd < end) {
                copy.addTimeKeyframe(replayEnd, duration);
            }
            copy.addTimeKeyframe(end, ReplayClock.replayTimeAt(project, end, duration));
        }
    }

    /** Has a camera which is keyed once or not at all stay where it is for the whole of the timeline. */
    private static void completePosition(SPTimeline copy, CameraEntity camera, long from, long end) {
        Path path = copy.getPositionPath();
        if (path.getKeyframes().isEmpty()) {
            if (camera == null) {
                return; // left for the regular validation to complain about
            }
            copy.addPositionKeyframe(from, camera.getX(), camera.getY(), camera.getZ(),
                    camera.getYaw(), camera.getPitch(), camera.roll, -1);
        }
        if (path.getKeyframes().size() == 1) {
            Keyframe only = path.getKeyframes().iterator().next();
            Triple<Double, Double, Double> position = only.getValue(CameraProperties.POSITION).orElseThrow(IllegalStateException::new);
            Triple<Float, Float, Float> rotation = only.getValue(CameraProperties.ROTATION).orElseThrow(IllegalStateException::new);
            int spectated = only.getValue(SpectatorProperty.PROPERTY).orElse(-1);
            for (long time : new long[]{from, end}) {
                if (only.getTime() != time) {
                    copy.addPositionKeyframe(time, position.getLeft(), position.getMiddle(), position.getRight(),
                            rotation.getLeft(), rotation.getMiddle(), rotation.getRight(), spectated);
                }
            }
        }
    }
}
