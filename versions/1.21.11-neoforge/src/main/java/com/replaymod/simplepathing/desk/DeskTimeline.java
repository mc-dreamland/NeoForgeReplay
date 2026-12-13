package com.replaymod.simplepathing.desk;

import com.replaymod.replaystudio.pathing.path.Keyframe;
import com.replaymod.replaystudio.pathing.path.Path;
import com.replaymod.simplepathing.ReplayModSimplePathing;
import com.replaymod.simplepathing.SPTimeline;
import de.johni0702.minecraft.gui.GuiRenderer;
import de.johni0702.minecraft.gui.RenderInfo;
import de.johni0702.minecraft.gui.element.AbstractGuiElement;
import de.johni0702.minecraft.gui.function.Click;
import de.johni0702.minecraft.gui.function.Draggable;
import de.johni0702.minecraft.gui.function.Scrollable;
import de.johni0702.minecraft.gui.utils.lwjgl.Dimension;
import de.johni0702.minecraft.gui.utils.lwjgl.Point;
import de.johni0702.minecraft.gui.utils.lwjgl.ReadableDimension;
import de.johni0702.minecraft.gui.utils.lwjgl.ReadablePoint;

import java.util.function.BiConsumer;

/**
 * The one timeline of the desk: a ruler with the keyframes of the current mode and the playhead on it, above a bar
 * for the part of the whole which the ruler shows.
 * <ul>
 *     <li>Left button on the ruler moves the playhead, sticking to keyframes while shift is held.</li>
 *     <li>Left button on a keyframe selects it, twice edits it, dragging moves it.</li>
 *     <li>Right button moves the replay while the playhead stays put.</li>
 *     <li>Middle button pans, the wheel zooms.</li>
 * </ul>
 */
final class DeskTimeline extends AbstractGuiElement<DeskTimeline> implements Draggable, Scrollable {
    private static final int BORDER_LEFT = 6;
    private static final int BORDER_RIGHT = 5;
    private static final int BASELINE = 17;
    private static final int KEYFRAME_TOP = 12;
    private static final int RANGE_TOP = 23;
    static final int HEIGHT = RANGE_TOP + 6;

    private static final int MIN_LENGTH = 250;
    private static final int INITIAL_LENGTH = 30_000;
    private static final int GRAB_DISTANCE = 5;
    private static final int DRAG_THRESHOLD = 3;
    private static final long DOUBLE_CLICK_NANOS = 320_000_000;
    /** No two labels closer than this many pixels. */
    private static final int LABEL_SPACING = 56;
    private static final int[] TICK_UNITS = {
            1, 2, 5, 10, 20, 50, 100, 200, 500, 1000, 2000, 5000, 10000, 15000, 30000, 60000, 120000, 300000, 600000,
            1200000, 3600000, 7200000, 18000000, 36000000, 360000000, 1000000000,
    };

    private static final int COLOR_BACKGROUND = 0xff242a2f;
    private static final int COLOR_BASELINE = 0xff697780;
    private static final int COLOR_TICK = 0xff75838e;
    private static final int COLOR_TICK_MAJOR = 0xffc3cbd1;
    private static final int COLOR_LABEL = 0xffb6bfc5;
    private static final int COLOR_RANGE = 0xff657885;
    private static final int COLOR_RANGE_HANDLE = 0xffcbd4d8;
    private static final int COLOR_PLAYHEAD = 0xffed7665;
    private static final int COLOR_SELECTED = 0xffffebac;
    private static final int COLOR_DRAG_TARGET = 0xffffffff;

    private enum Kind {
        LENS(0xffb798e7), POSITION(0xffe7a24f), TIME(0xff71c9da);

        final int color;

        Kind(int color) {
            this.color = color;
        }
    }

    private enum Drag { NONE, SCRUB, SCRUB_REPLAY, KEYFRAME, PAN, RANGE, RANGE_START, RANGE_END }

    private final EditingDesk desk;

    /** The stretch of the timeline on the ruler, out of all there is. */
    private int offset, length, total;
    /** Whether to keep the playhead on the ruler. */
    private boolean following = true;

    private Drag drag = Drag.NONE;
    private int button;
    private int pressX, pressOffset, pressLength;
    private int pressReplayTime;
    private boolean snap;
    private long pressedKeyframe = -1;
    private long dragTarget = -1;
    private long lastClickedKeyframe = -1;
    private long lastClickNanos;

    DeskTimeline(EditingDesk desk) {
        this.desk = desk;
    }

    @Override
    protected DeskTimeline getThis() {
        return this;
    }

    @Override
    protected ReadableDimension calcMinSize() {
        return new Dimension(0, HEIGHT);
    }

    boolean isDragging() {
        return drag != Drag.NONE;
    }

    /** Whether the user is moving the replay on its own, see {@link Scrubber#seekReplay}. */
    boolean isScrubbingReplay() {
        return drag == Drag.SCRUB_REPLAY;
    }

    void cancelDrag() {
        drag = Drag.NONE;
        pressedKeyframe = dragTarget = -1;
    }

    /** Has the ruler keep up with the playhead again, after the user may have looked elsewhere. */
    void follow() {
        following = true;
    }

    void showAll() {
        if (total == 0) {
            return;
        }
        offset = 0;
        length = total;
        following = true;
    }

    /** Zooms on the playhead if it is in sight, on the middle otherwise. */
    void zoom(double factor) {
        if (length <= 0) {
            return;
        }
        int playhead = desk.getPlayhead();
        boolean inSight = playhead >= offset && playhead <= offset + length;
        zoom(inSight ? xOf(playhead) : BORDER_LEFT + rulerWidth() / 2, factor);
    }

    private void zoom(int x, double factor) {
        double fraction = Math.max(0, Math.min(1, (x - BORDER_LEFT) / (double) rulerWidth()));
        int newLength = clamp(Math.round(length * factor), Math.min(MIN_LENGTH, total), total);
        offset = clamp(offset + Math.round((length - newLength) * fraction), 0, total - newLength);
        length = newLength;
        following = length == total;
    }

    // Geometry

    private int rulerWidth() {
        ReadableDimension size = getLastSize();
        return size == null ? 1 : Math.max(1, size.getWidth() - BORDER_LEFT - BORDER_RIGHT);
    }

    private int xOf(long time) {
        return xOf(time, offset, length);
    }

    private int xOf(long time, int offset, int length) {
        return BORDER_LEFT + (int) Math.round((time - offset) * rulerWidth() / (double) length);
    }

    private int timeAt(int x) {
        return timeAt(x, offset, length);
    }

    private int timeAt(int x, int offset, int length) {
        return clamp(offset + Math.round((x - BORDER_LEFT) * (double) length / rulerWidth()), 0, total);
    }

    private Point toLocal(ReadablePoint position) {
        Point point = new Point(position);
        getContainer().convertFor(this, point);
        return point;
    }

    private boolean contains(ReadablePoint point) {
        ReadableDimension size = getLastSize();
        return size != null && point.getX() >= 0 && point.getY() >= 0
                && point.getX() < size.getWidth() && point.getY() < size.getHeight();
    }

    private static int clamp(long value, int min, int max) {
        return (int) Math.max(min, Math.min(max, value));
    }

    // Keyframes

    /** Goes over the keyframes which the mode the desk is in has on show. */
    private void forEachKeyframe(BiConsumer<Long, Kind> consumer) {
        SPTimeline timeline = desk.getTimeline();
        EditingDesk.Mode mode = desk.getMode();
        if (mode.lens != null) {
            for (Keyframe keyframe : mode.lens.getKeyframes(timeline.getTimeline())) {
                consumer.accept(keyframe.getTime(), Kind.LENS);
            }
            return;
        }
        if (mode != EditingDesk.Mode.TIME) {
            for (Keyframe keyframe : timeline.getPositionPath().getKeyframes()) {
                if (mode != EditingDesk.Mode.SUBJECT || timeline.isSpectatorKeyframe(keyframe.getTime())) {
                    consumer.accept(keyframe.getTime(), Kind.POSITION);
                }
            }
        }
        if (mode == EditingDesk.Mode.TIME || mode == EditingDesk.Mode.SHOT) {
            for (Keyframe keyframe : timeline.getTimePath().getKeyframes()) {
                // In a shot the two go together, drawing one for the pair
                if (mode != EditingDesk.Mode.SHOT || !timeline.isPositionKeyframe(keyframe.getTime())) {
                    consumer.accept(keyframe.getTime(), Kind.TIME);
                }
            }
        }
    }

    /** @return the time of the keyframe closest to the given position, {@code -1} if none is within reach */
    private long keyframeAt(int x) {
        long[] closest = {-1, GRAB_DISTANCE};
        forEachKeyframe((time, kind) -> {
            int distance = Math.abs(xOf(time) - x);
            if (distance < closest[1]) {
                closest[0] = time;
                closest[1] = distance;
            }
        });
        return closest[0];
    }

    private boolean isSelected(long time) {
        if (desk.getMode().lens != null) {
            return desk.getSelectedLensKeyframe() == time;
        }
        ReplayModSimplePathing mod = desk.pathing.getMod();
        return mod.getSelectedPath() != null && mod.getSelectedTime() == time;
    }

    // Drawing

    @Override
    public void draw(GuiRenderer renderer, ReadableDimension size, RenderInfo renderInfo) {
        super.draw(renderer, size, renderInfo);
        if (renderInfo.getLayer() != 0) {
            return;
        }

        int playhead = desk.getPlayhead();
        updateRange(playhead);
        // The classic timeline is where keyframes get added and playback sets out from, keep it in step
        if (desk.pathing.timeline.getLength() < total) {
            desk.pathing.timeline.setLength(total);
        }
        desk.pathing.timeline.setCursorPosition(playhead);

        renderer.drawRect(0, 0, size.getWidth(), RANGE_TOP, COLOR_BACKGROUND);
        drawTicks(renderer);
        if (length < total) {
            int from = xOf(offset, 0, total);
            int to = xOf((long) offset + length, 0, total);
            renderer.drawRect(from, RANGE_TOP + 2, Math.max(1, to - from), 2, COLOR_RANGE);
            renderer.drawRect(from - 1, RANGE_TOP + 1, 3, 4, COLOR_RANGE_HANDLE);
            renderer.drawRect(to - 1, RANGE_TOP + 1, 3, 4, COLOR_RANGE_HANDLE);
        }
        forEachKeyframe((time, kind) -> {
            if (time >= offset && time <= (long) offset + length) {
                drawKeyframe(renderer, xOf(time), isSelected(time) ? COLOR_SELECTED : kind.color);
            }
        });
        if (dragTarget >= 0) {
            drawKeyframe(renderer, xOf(dragTarget), COLOR_DRAG_TARGET);
        }
        int x = xOf(playhead);
        if (x >= BORDER_LEFT && x <= BORDER_LEFT + rulerWidth()) {
            renderer.drawRect(x, 0, 1, RANGE_TOP, COLOR_PLAYHEAD);
            renderer.drawRect(x - 2, 0, 5, 2, COLOR_PLAYHEAD);
        }
    }

    /** There is as much timeline as it takes to hold the playhead, the end of the replay and every keyframe. */
    private void updateRange(int playhead) {
        SPTimeline timeline = desk.getTimeline();
        long end = Math.max(playhead, ReplayClock.timeAt(timeline, desk.handler.getReplayDuration(), playhead));
        for (Path path : timeline.getTimeline().getPaths()) {
            for (Keyframe keyframe : path.getKeyframes()) {
                end = Math.max(end, keyframe.getTime());
            }
        }
        total = clamp(end, 1, Integer.MAX_VALUE);

        if (length == 0) {
            length = INITIAL_LENGTH;
        }
        length = Math.min(length, total);
        if (following && drag == Drag.NONE && (playhead < offset || playhead > (long) offset + length)) {
            offset = playhead - length / 6;
        }
        offset = clamp(offset, 0, total - length);
    }

    private void drawTicks(GuiRenderer renderer) {
        int width = rulerWidth();
        int unit = TICK_UNITS[TICK_UNITS.length - 1];
        for (int candidate : TICK_UNITS) {
            if ((long) candidate * width >= (long) LABEL_SPACING * length) {
                unit = candidate;
                break;
            }
        }
        int minor = Math.max(1, unit / 10);

        renderer.drawRect(BORDER_LEFT, BASELINE, width, 1, COLOR_BASELINE);
        for (long tick = (long) offset / minor * minor; tick <= (long) offset + length; tick += minor) {
            int x = xOf(tick);
            if (x < BORDER_LEFT) {
                continue;
            }
            boolean major = tick % unit == 0;
            int height = major ? 5 : tick % (minor * 5) == 0 ? 3 : 2;
            renderer.drawRect(x, BASELINE - height, 1, height, major ? COLOR_TICK_MAJOR : COLOR_TICK);
            if (major && x + 45 < BORDER_LEFT + width) {
                String label = formatTime((int) tick, unit < 1000);
                if (unit < 100) {
                    label += tick / 10 % 10;
                }
                renderer.drawString(x + 1, 1, COLOR_LABEL, label);
            }
        }
    }

    private static void drawKeyframe(GuiRenderer renderer, int x, int color) {
        for (int dy = -3; dy <= 3; dy++) {
            int reach = 3 - Math.abs(dy);
            renderer.drawRect(x - reach, BASELINE + dy, 2 * reach + 1, 1, color);
        }
    }

    /** @param tenths whether to go beyond seconds */
    static String formatTime(int millis, boolean tenths) {
        int minutes = millis / 60000;
        int seconds = millis / 1000 % 60;
        return minutes + ":" + (seconds < 10 ? "0" : "") + seconds + (tenths ? "." + millis / 100 % 10 : "");
    }

    // Input

    @Override
    public boolean mouseClick(Click click) {
        Point point = toLocal(click);
        if (!contains(point) || point.getX() < BORDER_LEFT - 2 || !desk.isEditable() || length <= 0) {
            return false;
        }
        if (drag != Drag.NONE || click.button < 0 || click.button > 2) {
            return false;
        }
        int x = point.getX();
        button = click.button;
        pressX = x;
        pressOffset = offset;
        pressLength = length;

        if (button == 2) {
            drag = Drag.PAN;
        } else if (button == 1) {
            drag = Drag.SCRUB_REPLAY;
            pressReplayTime = desk.scrubber.getReplayTime(desk.handler.getReplaySender().currentTimeStamp());
            lastClickedKeyframe = -1;
            desk.clearSelection();
            scrub(x);
        } else if (point.getY() >= RANGE_TOP && length < total) {
            pressRange(x);
        } else {
            snap = click.hasShift();
            long keyframe = !snap && point.getY() >= KEYFRAME_TOP && point.getY() < RANGE_TOP ? keyframeAt(x) : -1;
            if (keyframe < 0) {
                drag = Drag.SCRUB;
                lastClickedKeyframe = -1;
                desk.clearSelection();
                scrub(x);
            } else {
                pressKeyframe(keyframe);
            }
        }
        return true;
    }

    private void pressRange(int x) {
        int from = xOf(offset, 0, total);
        int to = xOf((long) offset + length, 0, total);
        if (Math.abs(x - from) <= DRAG_THRESHOLD && x - from <= to - x) {
            drag = Drag.RANGE_START;
        } else if (Math.abs(x - to) <= DRAG_THRESHOLD) {
            drag = Drag.RANGE_END;
        } else {
            drag = Drag.RANGE;
            if (x < from || x > to) {
                offset = pressOffset = clamp(timeAt(x, 0, total) - length / 2, 0, total - length);
            }
        }
        following = false;
    }

    private void pressKeyframe(long keyframe) {
        drag = Drag.KEYFRAME;
        desk.select(keyframe);
        long now = System.nanoTime();
        if (lastClickedKeyframe == keyframe && now - lastClickNanos < DOUBLE_CLICK_NANOS) {
            lastClickedKeyframe = -1;
            desk.editKeyframe();
        } else {
            lastClickedKeyframe = keyframe;
            lastClickNanos = now;
            pressedKeyframe = keyframe;
        }
    }

    private void scrub(int x) {
        if (drag == Drag.SCRUB_REPLAY) {
            // At the scale of the ruler, so the replay moves by as much as the pointer covers
            long moved = Math.round((x - pressX) * (double) pressLength / rulerWidth());
            desk.scrubber.seekReplay(clamp(pressReplayTime + moved, 0, Integer.MAX_VALUE));
        } else {
            long keyframe = snap ? keyframeAt(x) : -1;
            desk.scrubber.seek(keyframe >= 0 ? (int) keyframe : timeAt(x));
        }
    }

    @Override
    public boolean mouseDrag(Click click) {
        if (click.button != button || drag == Drag.NONE || length <= 0) {
            return false;
        }
        int x = toLocal(click).getX();
        int minLength = Math.min(MIN_LENGTH, total);
        // At the scale of the bar below the ruler
        long moved = Math.round((x - pressX) * (double) total / rulerWidth());
        switch (drag) {
            case SCRUB:
            case SCRUB_REPLAY:
                scrub(x);
                break;
            case KEYFRAME:
                if (pressedKeyframe >= 0 && (Math.abs(x - pressX) >= DRAG_THRESHOLD || dragTarget >= 0)) {
                    dragTarget = timeAt(x);
                    lastClickedKeyframe = -1;
                }
                break;
            case PAN:
                following = false;
                offset = clamp(pressOffset + Math.round((pressX - x) * (double) length / rulerWidth()), 0, total - length);
                break;
            case RANGE:
                offset = clamp(pressOffset + moved, 0, total - length);
                break;
            case RANGE_START:
                int end = pressOffset + pressLength;
                offset = clamp(pressOffset + moved, 0, end - minLength);
                length = end - offset;
                break;
            case RANGE_END:
                length = clamp(pressLength + moved, minLength, total - offset);
                break;
            default:
                break;
        }
        return true;
    }

    @Override
    public boolean mouseRelease(Click click) {
        if (click.button != button || drag == Drag.NONE) {
            return false;
        }
        if (drag == Drag.KEYFRAME && pressedKeyframe >= 0) {
            if (dragTarget >= 0) {
                desk.moveKeyframe(pressedKeyframe, dragTarget);
            } else {
                desk.scrubber.seek((int) pressedKeyframe);
            }
        } else if (drag == Drag.SCRUB || drag == Drag.SCRUB_REPLAY) {
            scrub(toLocal(click).getX());
            desk.scrubber.hurry();
        }
        cancelDrag();
        return true;
    }

    @Override
    public boolean scroll(ReadablePoint mousePosition, int dWheel) {
        Point point = toLocal(mousePosition);
        if (!contains(point) || !desk.isEditable() || length <= 0 || dWheel == 0) {
            return false;
        }
        zoom(point.getX(), Math.pow(0.8, dWheel / 120.0));
        return true;
    }
}
