package com.replaymod.simplepathing.desk;

import com.replaymod.pathing.properties.TimestampProperty;
import com.replaymod.replaystudio.pathing.path.Keyframe;
import com.replaymod.replaystudio.pathing.path.Path;
import com.replaymod.simplepathing.InterpolatorType;
import com.replaymod.simplepathing.SPTimeline;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class PlaybackTimelineTest {
    private static final int REPLAY_DURATION = 180_000;

    private static SPTimeline project() {
        SPTimeline timeline = new SPTimeline();
        timeline.setDefaultInterpolatorType(InterpolatorType.LINEAR);
        return timeline;
    }

    private static void shot(SPTimeline timeline, long time, int replayTime) {
        timeline.addPositionKeyframe(time, time / 1000d, 64, 0, 0, 0, 0, -1);
        timeline.addTimeKeyframe(time, replayTime);
    }

    private static List<Long> times(Path path) {
        List<Long> times = new ArrayList<>();
        for (Keyframe keyframe : path.getKeyframes()) {
            times.add(keyframe.getTime());
        }
        return times;
    }

    private static List<Integer> replayTimes(SPTimeline timeline) {
        List<Integer> times = new ArrayList<>();
        for (Keyframe keyframe : timeline.getTimePath().getKeyframes()) {
            times.add(keyframe.getValue(TimestampProperty.PROPERTY).orElseThrow(IllegalStateException::new));
        }
        return times;
    }

    @Test
    public void previewStartsAtThePlayheadWhileThereIsPathLeft() {
        SPTimeline project = project();
        shot(project, 5_000, 60_000);
        shot(project, 20_000, 80_000);

        assertEquals(12_000, PlaybackTimeline.previewStart(12_000, project));
        // ahead of the first keyframe is as good a place to start as any
        assertEquals(1_000, PlaybackTimeline.previewStart(1_000, project));
        // whereas at or past the end there would be nothing to see
        assertEquals(0, PlaybackTimeline.previewStart(20_000, project));
        assertEquals(0, PlaybackTimeline.previewStart(25_000, project));
        assertEquals(0, PlaybackTimeline.previewStart(3_000, project()));
    }

    @Test
    public void exportCoversOnlyWhatIsKeyed() {
        SPTimeline project = project();
        shot(project, 60_000, 60_000);
        shot(project, 80_000, 80_000);

        SPTimeline export = PlaybackTimeline.complete(project, REPLAY_DURATION, null, true);

        assertEquals(Arrays.asList(0L, 20_000L), times(export.getTimePath()));
        assertEquals(Arrays.asList(60_000, 80_000), replayTimes(export));
        assertEquals(Arrays.asList(0L, 20_000L), times(export.getPositionPath()));
        assertEquals(1, export.getPositionPath().getSegments().size());
        // none of which is to show in what the user is working on
        assertEquals(Arrays.asList(60_000L, 80_000L), times(project.getTimePath()));
        assertEquals(Arrays.asList(60_000L, 80_000L), times(project.getPositionPath()));
    }

    @Test
    public void exportOfPartlyKeyedTimelineIsCompletedFromItsFirstKeyframe() {
        SPTimeline project = project();
        project.addTimeKeyframe(5_000, 30_000);
        project.addTimeKeyframe(15_000, 50_000);
        project.addPositionKeyframe(10_000, 1, 64, 0, 0, 0, 0, -1);

        SPTimeline export = PlaybackTimeline.complete(project, REPLAY_DURATION, null, true);

        assertEquals(Arrays.asList(0L, 10_000L), times(export.getTimePath()));
        assertEquals(Arrays.asList(30_000, 50_000), replayTimes(export));
        assertEquals(Arrays.asList(0L, 5_000L, 10_000L), times(export.getPositionPath()));
    }

    @Test
    public void exportOfCameraOnlyTimelineKeepsReplayInStep() {
        SPTimeline project = project();
        project.addPositionKeyframe(60_000, 1, 64, 0, 0, 0, 0, -1);
        project.addPositionKeyframe(80_000, 2, 64, 0, 0, 0, 0, -1);

        SPTimeline export = PlaybackTimeline.complete(project, REPLAY_DURATION, null, true);

        assertEquals(Arrays.asList(0L, 20_000L), times(export.getTimePath()));
        assertEquals(Arrays.asList(60_000, 80_000), replayTimes(export));
    }

    @Test
    public void playbackKeepsTimesOfTimeline() {
        SPTimeline project = project();
        shot(project, 60_000, 60_000);
        shot(project, 80_000, 80_000);

        SPTimeline playback = PlaybackTimeline.complete(project, REPLAY_DURATION, null, false);

        assertEquals(Arrays.asList(0L, 60_000L, 80_000L), times(playback.getTimePath()));
        assertEquals(Arrays.asList(0, 60_000, 80_000), replayTimes(playback));
        assertEquals(Arrays.asList(60_000L, 80_000L), times(playback.getPositionPath()));
    }
}
