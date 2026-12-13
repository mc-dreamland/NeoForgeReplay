package com.replaymod.simplepathing.desk;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import com.replaymod.replay.ReplayHandler;
import com.replaymod.replay.camera.CameraEntity;
import com.replaymod.replaystudio.pathing.change.AddKeyframe;
import com.replaymod.replaystudio.pathing.change.AddPath;
import com.replaymod.replaystudio.pathing.change.Change;
import com.replaymod.replaystudio.pathing.change.CombinedChange;
import com.replaymod.replaystudio.pathing.change.RemoveKeyframe;
import com.replaymod.replaystudio.pathing.change.SetInterpolator;
import com.replaymod.replaystudio.pathing.change.UpdateKeyframeProperties;
import com.replaymod.replaystudio.pathing.interpolation.Interpolator;
import com.replaymod.replaystudio.pathing.interpolation.LinearInterpolator;
import com.replaymod.replaystudio.pathing.path.Keyframe;
import com.replaymod.replaystudio.pathing.path.Path;
import com.replaymod.replaystudio.pathing.path.PathSegment;
import com.replaymod.replaystudio.pathing.path.Timeline;
import com.replaymod.replaystudio.pathing.property.AbstractProperty;
import com.replaymod.replaystudio.pathing.property.AbstractPropertyPart;
import com.replaymod.replaystudio.pathing.property.PropertyPart;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * An angle of the camera's lens, in degrees, which is keyed independently of where the camera is.
 * <p>
 * Each one has a path of its own, on which it changes linearly from one keyframe to the next and, unlike the camera's
 * position, keeps the value of the nearest keyframe before the first and after the last one. That is more than a
 * timeline applies by itself, hence {@link #applyAll} which is to follow wherever one is applied to the game.
 */
public abstract class LensProperty extends AbstractProperty<Float> {
    /** How far the camera is turned around the direction it is looking in. Takes precedence over position keyframes. */
    public static final LensProperty ROLL = new LensProperty("roll", 2, -180, 180) {
        @Override
        public float get(ReplayHandler handler) {
            CameraEntity camera = handler.getCameraEntity();
            return camera == null ? 0 : camera.roll;
        }

        @Override
        public void set(ReplayHandler handler, float value) {
            CameraEntity camera = handler.getCameraEntity();
            if (camera != null) {
                camera.roll = value;
            }
        }
    };

    /** The vertical field of view, in place of the one from the game's options. */
    public static final LensProperty FOV = new LensProperty("fov", 3, 15, 150) {
        @Override
        public float get(ReplayHandler handler) {
            EditingDesk desk = EditingDesk.of(handler);
            return desk == null ? 0 : desk.getFov();
        }

        @Override
        public void set(ReplayHandler handler, float value) {
            EditingDesk desk = EditingDesk.of(handler);
            if (desk != null) {
                desk.setFov(value);
            }
        }
    };

    private static final List<LensProperty> ALL = Collections.unmodifiableList(Arrays.asList(ROLL, FOV));

    public static List<LensProperty> all() {
        return ALL;
    }

    public static void registerAll(Timeline timeline) {
        for (LensProperty property : ALL) {
            timeline.registerProperty(property);
        }
    }

    /** Sets up the lens for the given time on the timeline, to be called once the timeline itself has been applied. */
    public static void applyAll(Timeline timeline, long time, Object replayHandler) {
        for (LensProperty property : ALL) {
            Float value = property.valueAt(timeline, time);
            if (value != null) {
                property.applyToGame(value, replayHandler);
            }
        }
    }

    /** Where in a timeline's list of paths this property has its own, behind those of {@code SPTimeline.SPPath}. */
    private final int pathIndex;
    private final float min;
    private final float max;
    private final PropertyPart<Float> part = new AbstractPropertyPart<Float>(this, true) {
        @Override
        public double toDouble(Float value) {
            return value;
        }

        @Override
        public Float fromDouble(Float value, double d) {
            return (float) d;
        }
    };

    private LensProperty(String id, int pathIndex, float min, float max) {
        super(id, "replaymod.gui.desk." + id, null, 0f);
        this.pathIndex = pathIndex;
        this.min = min;
        this.max = max;
    }

    /** The value currently in effect. */
    public abstract float get(ReplayHandler handler);

    public abstract void set(ReplayHandler handler, float value);

    public float clamp(float value) {
        return Math.max(min, Math.min(max, value));
    }

    @Override
    public Collection<PropertyPart<Float>> getParts() {
        return Collections.singletonList(part);
    }

    @Override
    public void applyToGame(Float value, Object replayHandler) {
        set((ReplayHandler) replayHandler, value);
    }

    @Override
    public void toJson(JsonWriter writer, Float value) throws IOException {
        writer.value(value);
    }

    @Override
    public Float fromJson(JsonReader reader) throws IOException {
        return (float) reader.nextDouble();
    }

    public Collection<Keyframe> getKeyframes(Timeline timeline) {
        Path path = getPath(timeline);
        return path == null ? Collections.emptyList() : path.getKeyframes();
    }

    public boolean isKeyframe(Timeline timeline, long time) {
        Path path = getPath(timeline);
        return path != null && path.getKeyframe(time) != null;
    }

    /** @return {@code null} if this property is not keyed at all, leaving it at whatever the user has set up */
    public Float valueAt(Timeline timeline, long time) {
        Keyframe before = null;
        for (Keyframe keyframe : getKeyframes(timeline)) {
            if (keyframe.getTime() >= time) {
                float value = valueOf(keyframe);
                if (before == null || keyframe.getTime() == time) {
                    return value;
                }
                double fraction = (time - before.getTime()) / (double) (keyframe.getTime() - before.getTime());
                float valueBefore = valueOf(before);
                return (float) (valueBefore + (value - valueBefore) * fraction);
            }
            before = keyframe;
        }
        return before == null ? null : valueOf(before);
    }

    /** Adds a keyframe with the given value, or gives that value to the one already there. */
    public void setKeyframe(Timeline timeline, long time, float value) {
        new Edit(timeline) {
            @Override
            void make() {
                set(time, value);
            }
        }.run();
    }

    public void removeKeyframe(Timeline timeline, long time) {
        new Edit(timeline) {
            @Override
            void make() {
                remove(time);
            }
        }.run();
    }

    /** Moves the keyframe from one time to another one, which must not have a keyframe of its own yet. */
    public void moveKeyframe(Timeline timeline, long from, long to) {
        new Edit(timeline) {
            @Override
            void make() {
                float value = valueOf(getPath(timeline).getKeyframe(from));
                remove(from);
                set(to, value);
            }
        }.run();
    }

    private Path getPath(Timeline timeline) {
        List<Path> paths = timeline.getPaths();
        return paths.size() > pathIndex ? paths.get(pathIndex) : null;
    }

    private float valueOf(Keyframe keyframe) {
        return keyframe.getValue(this).orElse(0f);
    }

    /** A change made in steps yet undone as one, also by itself should one of the steps fail. */
    private abstract class Edit {
        private final Timeline timeline;
        private final List<Change> applied = new ArrayList<>();

        Edit(Timeline timeline) {
            this.timeline = timeline;
        }

        abstract void make();

        void run() {
            try {
                make();
            } catch (RuntimeException e) {
                for (int i = applied.size() - 1; i >= 0; i--) {
                    applied.get(i).undo(timeline);
                }
                throw e;
            }
            timeline.pushChange(CombinedChange.createFromApplied(applied.toArray(new Change[0])));
        }

        void set(long time, float value) {
            while (timeline.getPaths().size() <= pathIndex) {
                apply(AddPath.create());
            }
            Path path = getPath(timeline);
            if (path.getKeyframe(time) == null) {
                apply(AddKeyframe.create(path, time));
            }
            apply(UpdateKeyframeProperties.create(path, path.getKeyframe(time))
                    .setValue(LensProperty.this, value)
                    .done());
            // A new segment inherits the interpolator of its neighbour, all but the very first one
            for (PathSegment segment : path.getSegments()) {
                if (segment.getInterpolator() == null) {
                    Interpolator interpolator = new LinearInterpolator();
                    interpolator.registerProperty(LensProperty.this);
                    apply(SetInterpolator.create(segment, interpolator));
                }
            }
        }

        void remove(long time) {
            Path path = getPath(timeline);
            apply(RemoveKeyframe.create(path, path.getKeyframe(time)));
        }

        private void apply(Change change) {
            change.apply(timeline);
            applied.add(change);
        }
    }
}
