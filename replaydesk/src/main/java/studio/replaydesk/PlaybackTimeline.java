package studio.replaydesk;

import com.replaymod.pathing.properties.CameraProperties;
import com.replaymod.pathing.properties.SpectatorProperty;
import com.replaymod.replay.ReplayHandler;
import com.replaymod.replaystudio.pathing.path.Keyframe;
import com.replaymod.replaystudio.pathing.serialize.TimelineSerialization;
import com.replaymod.simplepathing.InterpolatorType;
import com.replaymod.simplepathing.SPTimeline;
import java.io.IOException;
import java.util.Map;

/** Adapt the authored keys to Replay's player without adding defaults to editor history. */
final class PlaybackTimeline {
    static SPTimeline build(SPTimeline project, ReplayHandler handler) throws IOException {
        var timeline = project.getTimeline();
        var keys = timeline.getPaths().stream()
                .flatMap(path -> path.getKeyframes().stream())
                .mapToLong(Keyframe::getTime).summaryStatistics();
        if (keys.getCount() == 0) return null;

        int duration = handler.getReplayDuration();
        int end = Math.toIntExact(keys.getMax());
        // Give a single pose near the origin enough time to preview and render.
        if (keys.getMin() == end) end = Math.max(end, Math.max(1, Math.min(1000, duration)));
        var times = project.getTimePath();
        if (!project.getPositionPath().getSegments().isEmpty()
                && times.getKeyframe(0) != null && times.getKeyframe(end) != null) return null;

        var codec = new TimelineSerialization(project, null);
        var copy = new SPTimeline(codec.deserialize(codec.serialize(Map.of("preview", timeline))).get("preview"));
        copy.setDefaultInterpolatorType(InterpolatorType.LINEAR);
        if (project.getEntityTracker() != null) copy.setEntityTracker(project.getEntityTracker());

        fillClock(project, copy, duration, end);
        if (copy.getPositionPath().getKeyframes().isEmpty()) {
            var camera = handler.getCameraEntity();
            if (camera == null) throw new IllegalStateException("No replay camera");
            copy.addPositionKeyframe(0, camera.getX(), camera.getY(), camera.getZ(),
                    camera.getYRot(), camera.getXRot(), camera.roll, -1);
        }
        if (copy.getPositionPath().getKeyframes().size() == 1) {
            Keyframe pose = copy.getPositionPath().getKeyframes().iterator().next();
            var pos = pose.getValue(CameraProperties.POSITION).orElseThrow();
            var rot = pose.getValue(CameraProperties.ROTATION).orElseThrow();
            int subject = pose.getValue(SpectatorProperty.PROPERTY).orElse(-1);
            for (int time : new int[]{0, end}) {
                if (pose.getTime() != time) {
                    copy.addPositionKeyframe(time, pos.getLeft(), pos.getMiddle(), pos.getRight(),
                            rot.getLeft(), rot.getMiddle(), rot.getRight(), subject);
                }
            }
        }
        return copy;
    }

    private static void fillClock(SPTimeline project, SPTimeline copy, int duration, int end) {
        // Match scrubbing, including clamped holds before and after the recording.
        int first = Integer.MAX_VALUE;
        int last = -1;
        for (var key : project.getTimePath().getKeyframes()) {
            int time = Math.toIntExact(key.getTime());
            first = Math.min(first, time);
            last = Math.max(last, time);
        }
        if (first > 0) {
            copy.addTimeKeyframe(0, ClipClock.recordingAt(project, 0, duration));
            if (last >= 0) {
                int zero = first - ClipClock.recordingAt(project, first, duration);
                if (zero > 0 && zero < first) copy.addTimeKeyframe(zero, 0);
            }
        }
        if (last < end) {
            int anchor = Math.max(0, last);
            long limit = (long)anchor + duration - ClipClock.recordingAt(project, anchor, duration);
            if (limit > anchor && limit < end) copy.addTimeKeyframe(limit, duration);
            copy.addTimeKeyframe(end, ClipClock.recordingAt(project, end, duration));
        }
    }
}
