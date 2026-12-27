package com.replaymod.simplepathing.desk;

import com.replaymod.core.SettingsRegistry;
import com.replaymod.core.events.PreRenderCallback;
import com.replaymod.render.hooks.EntityRendererHandler;
import com.replaymod.replay.ReplayHandler;
import com.replaymod.replay.ReplayModReplay;
import com.replaymod.replay.ReplaySender;
import com.replaymod.replay.camera.CameraEntity;
import com.replaymod.replay.events.ReplayClosedCallback;
import com.replaymod.replay.gui.overlay.GuiReplayOverlay;
import com.replaymod.replaystudio.pathing.change.Change;
import com.replaymod.replaystudio.pathing.change.CombinedChange;
import com.replaymod.replaystudio.pathing.path.Path;
import com.replaymod.replaystudio.pathing.path.Timeline;
import com.replaymod.replaystudio.replay.ReplayFile;
import com.replaymod.simplepathing.ReplayModSimplePathing;
import com.replaymod.simplepathing.SPTimeline;
import com.replaymod.simplepathing.SPTimeline.SPPath;
import com.replaymod.simplepathing.Setting;
import com.replaymod.simplepathing.gui.GuiPathing;
import de.johni0702.minecraft.gui.GuiRenderer;
import de.johni0702.minecraft.gui.RenderInfo;
import de.johni0702.minecraft.gui.container.GuiContainer;
import de.johni0702.minecraft.gui.container.GuiPanel;
import de.johni0702.minecraft.gui.element.GuiButton;
import de.johni0702.minecraft.gui.element.GuiLabel;
import de.johni0702.minecraft.gui.element.GuiTooltip;
import de.johni0702.minecraft.gui.function.KeyHandler;
import de.johni0702.minecraft.gui.function.KeyInput;
import de.johni0702.minecraft.gui.layout.CustomLayout;
import de.johni0702.minecraft.gui.layout.Layout;
import de.johni0702.minecraft.gui.layout.VerticalLayout;
import de.johni0702.minecraft.gui.popup.GuiYesNoPopup;
import de.johni0702.minecraft.gui.utils.Colors;
import de.johni0702.minecraft.gui.utils.EventRegistrations;
import de.johni0702.minecraft.gui.utils.lwjgl.Color;
import de.johni0702.minecraft.gui.utils.lwjgl.ReadableDimension;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.entity.Entity;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.replaymod.simplepathing.ReplayModSimplePathing.LOGGER;

/**
 * An editor for camera paths built around one timeline, as an alternative front end to {@link GuiPathing}.
 * <p>
 * The game is shown in a {@link DeskPreview} with a {@link DeskInspector} to its side and a {@link DeskTimeline}
 * below. What the timeline holds and what a click on it means depends on the {@link Mode}: a shot is the camera
 * together with the time in the replay, which is all it takes to get going, while each of them and the lens can be
 * keyed by itself as well. Paths need not be complete to be played, see {@link PlaybackTimeline}.
 * <p>
 * The classic interface stays available at the press of a button, the two work on the same timeline.
 */
public final class EditingDesk extends EventRegistrations {
    enum Mode {
        /** Camera and replay time as one, each keyframe being both. */
        SHOT("shot", null),
        TIME("time", null),
        CAMERA("camera", null),
        ROLL("roll", LensProperty.ROLL),
        FOV("fov", LensProperty.FOV),
        /** The camera following an entity, the keyframes of which are camera keyframes all the same. */
        SUBJECT("subject", null);

        /** For translation. */
        final String key;
        final LensProperty lens;

        Mode(String key, LensProperty lens) {
            this.key = key;
            this.lens = lens;
        }
    }

    private static final int BAR_HEIGHT = 20 + DeskTimeline.HEIGHT;
    /** Below which the bar is too crowded to tell the time as well. */
    private static final int MIN_WIDTH_FOR_CLOCK = 288;
    private static final int COLOR_CLOCK = 0xffecd8af;
    private static final int COLOR_LABEL = 0xffd6dcdf;
    /** In degrees, for the buttons which adjust the lens. */
    private static final float LENS_STEP = 5;
    /** Positions of the overlay's speed slider to go through, being 0.2, 0.5, 1 and 2 times normal speed. */
    private static final int[] SPEED_PRESETS = {1, 4, 9, 13};
    private static final double MIN_FLIGHT_SPEED = 0.1;
    private static final double MAX_FLIGHT_SPEED = 8;

    private final MinecraftClient mc = MinecraftClient.getInstance();
    final GuiPathing pathing;
    final ReplayHandler handler;
    final GuiReplayOverlay overlay;
    /** The overlay's layout with the classic interface in it. */
    private final Layout classicLayout;

    final Scrubber scrubber = new Scrubber(this);
    final DeskTimeline ruler = new DeskTimeline(this);
    final DeskPreview preview = new DeskPreview(this);
    final DeskInspector inspector;

    private final Bar bar = new Bar();
    private final GuiButton playButton = new GuiButton(bar).onClick(this::togglePlayback);
    private final GuiButton keyframeButton = new GuiButton(bar).onClick(this::addKeyframe)
            .setI18nLabel("replaymod.gui.desk.addkeyframe");
    private final GuiButton pathButton = new GuiButton(bar).onClick(this::togglePathPreview)
            .setI18nLabel("replaymod.gui.desk.path");
    private final GuiButton zoomOutButton = new GuiButton(bar).onClick(() -> ruler.zoom(1.6)).setLabel("-")
            .setTooltip(new GuiTooltip().setI18nText("replaymod.gui.ingame.menu.zoomout"));
    private final GuiButton zoomInButton = new GuiButton(bar).onClick(() -> ruler.zoom(1 / 1.6)).setLabel("+")
            .setTooltip(new GuiTooltip().setI18nText("replaymod.gui.ingame.menu.zoomin"));
    private final GuiButton previewButton = new GuiButton(bar).onClick(this::togglePreview);
    private final GuiButton classicButton = new GuiButton(bar).onClick(this::showClassic)
            .setI18nLabel("replaymod.gui.desk.classic");
    private final GuiButton deskButton = new GuiButton().onClick(this::showDesk)
            .setI18nLabel("replaymod.gui.desk.back");

    /** Whether the desk is up, as opposed to the classic interface. */
    private boolean active;
    private Mode mode = Mode.SHOT;
    private long selectedLensKeyframe = -1;
    /** NaN for as long as the game's option is to apply. */
    private float fov = Float.NaN;
    private double flightSpeed = 1;

    public EditingDesk(GuiPathing pathing, ReplayHandler handler) {
        this.pathing = pathing;
        this.handler = handler;
        this.overlay = pathing.overlay;
        this.classicLayout = overlay.getLayout();
        this.inspector = new DeskInspector(this);

        bar.setBackgroundColor(new Color(30, 33, 36));
        bar.addElements(null, ruler);
        bar.setLayout(new CustomLayout<GuiPanel>() {
            @Override
            protected void layout(GuiPanel container, int width, int height) {
                set(playButton, 3, 2, 38, 16);
                set(keyframeButton, 44, 2, 48, 16);
                set(pathButton, width - 167, 2, 40, 16);
                set(zoomOutButton, width - 125, 2, 18, 16);
                set(zoomInButton, width - 105, 2, 18, 16);
                set(previewButton, width - 84, 2, 40, 16);
                set(classicButton, width - 42, 2, 39, 16);
                set(ruler, 3, 19, width - 6, DeskTimeline.HEIGHT);
            }
        });

        on(PreRenderCallback.EVENT, this::beforeFrame);
        on(ReplayClosedCallback.EVENT, closed -> {
            if (closed == handler) {
                close();
            }
        });
        register();

        showDesk();
    }

    /** @return the desk of the given replay, of which there is one for as long as the replay is open */
    public static EditingDesk of(ReplayHandler handler) {
        ReplayModSimplePathing mod = ReplayModSimplePathing.instance;
        GuiPathing pathing = mod == null ? null : mod.getGuiPathing();
        EditingDesk desk = pathing == null ? null : pathing.getDesk();
        return desk != null && desk.handler == handler ? desk : null;
    }

    private static EditingDesk current() {
        ReplayHandler handler = ReplayModReplay.instance.getReplayHandler();
        return handler == null ? null : of(handler);
    }

    private void close() {
        unregister();
        preview.viewport.close();
    }

    // Hooks into the game

    /** To be called ahead of the world being rendered to the window. */
    public static void beginWorldPreview() {
        EditingDesk desk = current();
        if (desk != null && desk.isPreviewShowing()) {
            desk.preview.viewport.beginWorld();
        }
    }

    /** To be called ahead of the hud being drawn to the window. */
    public static void beginHudPreview(DrawContext context) {
        EditingDesk desk = current();
        if (desk != null && desk.isPreviewShowing()) {
            desk.preview.viewport.beginHud(context);
        }
    }

    /** @param fov the field of view the game has settled on, going by its options and what the player is up to */
    public static float adjustFov(float fov) {
        EditingDesk desk = current();
        if (desk == null || Float.isNaN(desk.fov)) {
            return fov;
        }
        return fov * desk.fov / desk.mc.options.getFov().getValue();
    }

    private boolean isPreviewShowing() {
        // A video is rendered by the same means as the frames the game presents, yet is to get all of each frame
        if (((EntityRendererHandler.IEntityRenderer) mc.gameRenderer).replayModRender_getHandler() != null) {
            return false;
        }
        return active && overlay.isVisible() && !overlay.isHidden() && !mc.options.hudHidden
                && mc.world != null && mc.getOverlay() == null
                && (mc.currentScreen == null || overlay.isUserInputScreenOpen());
    }

    private void beforeFrame() {
        if (ReplayModReplay.instance.getReplayHandler() != handler) {
            return;
        }
        CameraEntity camera = handler.getCameraEntity();
        if (camera != null && !(camera.getCameraController() instanceof DeskCameraController)) {
            // Anew whenever the camera or its controller has been replaced
            camera.setCameraController(new DeskCameraController(this, camera, camera.getCameraController()));
        }
        if (!active) {
            return;
        }

        // The desk is worked with the mouse throughout, there is nothing to it without
        if (mc.world != null && mc.currentScreen == null && mc.getOverlay() == null
                && overlay.isVisible() && !mc.options.hudHidden && !overlay.isMouseVisible()) {
            overlay.setMouseVisible(true);
        }
        scrubber.tick(ruler.isDragging());

        boolean playingPath = pathing.getPlayer().isActive();
        playButton.setEnabled(!playingPath)
                .setI18nLabel(handler.getReplaySender().paused() ? "replaymod.gui.desk.play" : "replaymod.gui.desk.pause");
        keyframeButton.setEnabled(!playingPath);
        classicButton.setEnabled(!playingPath);
        previewButton.setI18nLabel(playingPath ? "replaymod.gui.desk.stop" : "replaymod.gui.desk.preview");
        pathButton.setLabelColor(isPathPreviewEnabled() ? DeskInspector.COLOR_LABEL_ACTIVE : COLOR_LABEL);
    }

    // The two interfaces

    private void showDesk() {
        active = true;
        overlay.removeElement(deskButton);
        overlay.removeElement(overlay.topPanel);
        overlay.removeElement(pathing.panel);
        // What remains of the overlay goes on top of the desk
        overlay.removeElement(overlay.statusIndicatorPanel);
        overlay.removeElement(overlay.exitButton);
        overlay.addElements(null, preview, inspector, bar, overlay.statusIndicatorPanel, overlay.exitButton);
        overlay.setLayout(new CustomLayout<GuiReplayOverlay>() {
            @Override
            protected void layout(GuiReplayOverlay container, int width, int height) {
                int barTop = height - BAR_HEIGHT;
                int inspectorWidth = Math.max(99, Math.min(152, width / 5));
                int previewWidth = width - inspectorWidth;
                set(preview, 0, 0, previewWidth, barTop);
                set(inspector, previewWidth, 0, inspectorWidth, barTop);
                set(bar, 0, barTop, width, BAR_HEIGHT);
                set(overlay.exitButton, previewWidth + 3, 2, inspectorWidth - 6, DeskInspector.HEADER_HEIGHT - 4);
                set(overlay.statusIndicatorPanel, previewWidth / 2, barTop - 18, previewWidth / 2 - 5, 16);
            }
        });
    }

    private void showClassic() {
        if (!isEditable()) {
            return;
        }
        active = false;
        preview.cancelDrag();
        ruler.cancelDrag();
        preview.viewport.close();
        overlay.removeElement(preview);
        overlay.removeElement(inspector);
        overlay.removeElement(bar);
        overlay.addElements(null, overlay.topPanel, pathing.panel, deskButton);
        overlay.setLayout(new CustomLayout<GuiReplayOverlay>(classicLayout) {
            @Override
            protected void layout(GuiReplayOverlay container, int width, int height) {
                set(deskButton, 4, height - 22, Math.max(67, deskButton.getMinSize().getWidth() + 10), 18);
            }
        });
    }

    private final class Bar extends GuiPanel implements KeyHandler {
        @Override
        public void draw(GuiRenderer renderer, ReadableDimension size, RenderInfo renderInfo) {
            super.draw(renderer, size, renderInfo);
            if (renderInfo.getLayer() == 0 && size.getWidth() >= MIN_WIDTH_FOR_CLOCK) {
                renderer.drawString(101, 6, COLOR_CLOCK, DeskTimeline.formatTime(getPlayhead(), true));
            }
        }

        @Override
        public boolean handleKey(KeyInput keyInput) {
            // With the mouse a given, escape has nothing to release it from and goes straight to the menu
            if (!keyInput.isEscape() || !hasInput()) {
                return false;
            }
            preview.cancelDrag();
            ruler.cancelDrag();
            overlay.setMouseVisible(false);
            mc.openGameMenu(false);
            return true;
        }
    }

    // State

    SPTimeline getTimeline() {
        return pathing.getMod().getCurrentTimeline();
    }

    Mode getMode() {
        return mode;
    }

    void setMode(Mode mode) {
        this.mode = mode;
        clearSelection();
    }

    /** Whether the user is free to change things, which they are not while a path plays or a popup is open. */
    boolean isEditable() {
        return active && overlay.isCloseable() && overlay.isAllowUserInput() && overlay.getMaxLayer() == 0
                && ReplayModReplay.instance.getReplayHandler() == handler;
    }

    /** Whether, beyond that, mouse and keyboard are the desk's and not some other screen's. */
    boolean hasInput() {
        return isEditable() && mc.world != null && mc.getOverlay() == null && !mc.options.hudHidden
                && overlay.isUserInputScreenOpen();
    }

    public float getFov() {
        return Float.isNaN(fov) ? mc.options.getFov().getValue() : fov;
    }

    public void setFov(float fov) {
        this.fov = fov;
    }

    double getFlightSpeed() {
        return flightSpeed;
    }

    void changeFlightSpeed(double steps) {
        flightSpeed = Math.max(MIN_FLIGHT_SPEED, Math.min(MAX_FLIGHT_SPEED, flightSpeed * Math.pow(1.25, steps)));
        showStatus(I18n.translate("replaymod.gui.desk.flightspeed", String.format(Locale.ROOT, "%.2f", flightSpeed)));
    }

    void showStatus(String message) {
        inspector.showStatus(message);
    }

    /** @return the time on the timeline which is on screen */
    int getPlayhead() {
        int replayTime = handler.getReplaySender().currentTimeStamp();
        return getPlayhead(Math.max(0, Math.min(handler.getReplayDuration(), replayTime)));
    }

    private int getPlayhead(int replayTime) {
        if (pathing.getPlayer().isActive()) {
            return (int) pathing.getPlayer().getTimePassed();
        }
        if (scrubber.isPinned() && (handler.getReplaySender().paused() || scrubber.isSeeking())) {
            return scrubber.getTime();
        }
        // The replay is running freely, go by wherever on the timeline it would be showing what it is
        return ReplayClock.timeAt(getTimeline(), replayTime, pathing.timeline.getCursorPosition());
    }

    /** Lets go of wherever the user has put the playhead, for it to move along with the replay. */
    private void releasePlayhead() {
        selectedLensKeyframe = -1;
        scrubber.release();
        ruler.follow();
    }

    // Selection

    long getSelectedLensKeyframe() {
        return selectedLensKeyframe;
    }

    boolean hasSelection() {
        return mode.lens != null ? selectedLensKeyframe >= 0 : pathing.getMod().getSelectedPath() != null;
    }

    void clearSelection() {
        selectedLensKeyframe = -1;
        pathing.getMod().setSelected(null, 0);
    }

    /** Selects the keyframe which the current mode has at the given time. */
    void select(long time) {
        SPTimeline timeline = getTimeline();
        if (mode.lens != null) {
            selectedLensKeyframe = time;
            Float value = mode.lens.valueAt(timeline.getTimeline(), time);
            if (value != null) {
                mode.lens.set(handler, value);
            }
        } else {
            boolean position = mode != Mode.TIME && timeline.isPositionKeyframe(time);
            pathing.getMod().setSelected(position ? SPPath.POSITION : SPPath.TIME, time);
        }
    }

    // Keyframes

    /** Keys what is on screen at the playhead, as far as the current mode is concerned. */
    public void addKeyframe() {
        if (!isEditable()) {
            return;
        }
        ReplaySender sender = handler.getReplaySender();
        int replayTime = Math.max(0, Math.min(handler.getReplayDuration(), sender.currentTimeStamp()));
        int time = getPlayhead(replayTime);
        int pairedReplayTime = scrubber.getReplayTime(replayTime);

        CameraEntity camera = handler.getCameraEntity();
        if (camera == null) {
            return;
        }
        if (mode.lens != null) {
            mode.lens.setKeyframe(getTimeline().getTimeline(), time, mode.lens.get(handler));
            // Selected so it can be adjusted right away, which while the replay runs would leave it behind
            selectedLensKeyframe = sender.paused() ? time : -1;
            return;
        }

        Entity view = mc.getCameraEntity();
        int spectated = handler.isCameraView() || view == null ? -1 : view.getId();
        if (mode == Mode.SUBJECT && spectated == -1) {
            showStatus(I18n.translate("replaymod.gui.desk.subjecthint"));
            return;
        }
        double x = camera.getX(), y = camera.getY(), z = camera.getZ();
        float yaw = camera.getYaw(), pitch = camera.getPitch(), roll = camera.roll;
        Mode keyed = this.mode;
        SPTimeline timeline = getTimeline();
        Runnable add = () -> {
            if (!isEditable() || getTimeline() != timeline) {
                return; // things have moved on while the entity tracker was loading
            }
            boolean position = false;
            if (keyed != Mode.TIME) {
                if (!timeline.isPositionKeyframe(time)) {
                    timeline.addPositionKeyframe(time, x, y, z, yaw, pitch, roll, spectated);
                    position = true;
                } else if (!timeline.isSpectatorKeyframe(time) && spectated == -1) {
                    timeline.getTimeline().pushChange(timeline.updatePositionKeyframe(time, x, y, z, yaw, pitch, roll));
                    position = true;
                }
            }
            if (keyed == Mode.TIME || keyed == Mode.SHOT) {
                if (timeline.isTimeKeyframe(time)) {
                    timeline.getTimeline().pushChange(timeline.updateTimeKeyframe(time, pairedReplayTime));
                } else {
                    timeline.addTimeKeyframe(time, pairedReplayTime);
                }
                if (position) {
                    combineLastTwoChanges(timeline.getTimeline());
                }
            }
            pathing.getMod().setSelected(keyed == Mode.TIME ? SPPath.TIME : SPPath.POSITION, time);
        };
        // Spectator keyframes need the tracker for where their entity is, which may take a moment to load
        if (timeline.getEntityTracker() != null || pathing.loadEntityTracker(add)) {
            add.run();
        }
    }

    void editKeyframe() {
        if (mode.lens != null) {
            showStatus(I18n.translate("replaymod.gui.desk.lenshint"));
            return;
        }
        SPPath path = pathing.getMod().getSelectedPath();
        long time = pathing.getMod().getSelectedTime();
        if (path != null && getTimeline().getKeyframe(path, time) != null) {
            pathing.openEditKeyframePopup(path, time);
        }
    }

    void deleteKeyframe() {
        SPTimeline timeline = getTimeline();
        if (mode.lens != null) {
            if (mode.lens.isKeyframe(timeline.getTimeline(), selectedLensKeyframe)) {
                mode.lens.removeKeyframe(timeline.getTimeline(), selectedLensKeyframe);
            }
        } else if (pathing.getMod().getSelectedPath() != null) {
            long time = pathing.getMod().getSelectedTime();
            if (mode == Mode.SHOT && timeline.isPositionKeyframe(time) && timeline.isTimeKeyframe(time)) {
                timeline.removePositionKeyframe(time);
                timeline.removeTimeKeyframe(time);
                combineLastTwoChanges(timeline.getTimeline());
            } else {
                pathing.deleteButtonPressed();
            }
        }
        clearSelection();
    }

    /** Moves the keyframe which the current mode has at the one time to the other, unless there is one already. */
    void moveKeyframe(long from, long to) {
        SPTimeline timeline = getTimeline();
        if (!isEditable() || from == to) {
            return;
        }
        if (mode.lens != null) {
            Timeline lensTimeline = timeline.getTimeline();
            if (mode.lens.isKeyframe(lensTimeline, from) && !mode.lens.isKeyframe(lensTimeline, to)) {
                mode.lens.moveKeyframe(lensTimeline, from, to);
                selectedLensKeyframe = to;
            }
            return;
        }

        boolean position = mode != Mode.TIME && timeline.isPositionKeyframe(from);
        boolean time = (mode == Mode.TIME || mode == Mode.SHOT) && timeline.isTimeKeyframe(from);
        if (!position && !time || position && timeline.isPositionKeyframe(to) || time && timeline.isTimeKeyframe(to)) {
            return;
        }
        // A shot which moves takes the camera along but not the replay, which is to show what it did at that time
        int replayTime = ReplayClock.replayTimeAt(timeline, (int) to, handler.getReplayDuration());
        List<Change> changes = new ArrayList<>();
        try {
            if (position) {
                changes.add(timeline.moveKeyframe(SPPath.POSITION, from, to));
            }
            if (time) {
                changes.add(timeline.moveKeyframe(SPPath.TIME, from, to));
                if (mode == Mode.SHOT) {
                    changes.add(timeline.updateTimeKeyframe(to, replayTime));
                }
            }
        } catch (RuntimeException e) {
            for (int i = changes.size() - 1; i >= 0; i--) {
                changes.get(i).undo(timeline.getTimeline());
            }
            throw e;
        }
        timeline.getTimeline().pushChange(CombinedChange.createFromApplied(changes.toArray(new Change[0])));
        pathing.getMod().setSelected(position ? SPPath.POSITION : SPPath.TIME, to);
    }

    /** Changes the lens which the current mode is about, and with it the selected keyframe. */
    void adjustLens(int direction) {
        LensProperty lens = mode.lens;
        if (lens == null) {
            return;
        }
        if (!handler.getReplaySender().paused()) {
            selectedLensKeyframe = -1; // long gone
        }
        float value = lens.clamp(lens.get(handler) + LENS_STEP * direction);
        lens.set(handler, value);
        if (selectedLensKeyframe >= 0) {
            lens.setKeyframe(getTimeline().getTimeline(), selectedLensKeyframe, value);
        }
    }

    void undo() {
        Timeline timeline = getTimeline().getTimeline();
        if (timeline.peekUndoStack() != null) {
            timeline.undoLastChange();
        }
        clearSelection();
    }

    void redo() {
        Timeline timeline = getTimeline().getTimeline();
        if (timeline.peekRedoStack() != null) {
            timeline.redoLastChange();
        }
        clearSelection();
    }

    /** Has the two most recent changes undone and redone as one. */
    private static void combineLastTwoChanges(Timeline timeline) {
        Change second = timeline.peekUndoStack();
        timeline.undoLastChange();
        Change first = timeline.peekUndoStack();
        timeline.undoLastChange();
        timeline.applyChange(CombinedChange.create(first, second));
    }

    // Playback

    private void togglePlayback() {
        releasePlayhead();
        overlay.playPauseButton.getOnClick().consume(null);
    }

    void cycleSpeed() {
        int current = overlay.speedSlider.getValue();
        int next = SPEED_PRESETS[0];
        for (int preset : SPEED_PRESETS) {
            if (preset > current) {
                next = preset;
                break;
            }
        }
        overlay.speedSlider.setValue(next);
    }

    /** Plays the path from the playhead, or stops it if it is playing. */
    private void togglePreview() {
        if (overlay.getMaxLayer() != 0) {
            return;
        }
        if (!pathing.getPlayer().isActive() && isKeyingOnePartOnly()) {
            new PreviewPrompt(overlay, I18n.translate("replaymod.gui.desk." + mode.key),
                    () -> setMode(Mode.SHOT), this::togglePathPlayback);
        } else {
            togglePathPlayback();
        }
    }

    /** Whether the user appears to be at putting a path together from parts, where shots would have done both. */
    private boolean isKeyingOnePartOnly() {
        SPTimeline timeline = getTimeline();
        if (mode.lens != null) {
            return !mode.lens.getKeyframes(timeline.getTimeline()).isEmpty();
        }
        return mode == Mode.CAMERA && !timeline.getPositionPath().getKeyframes().isEmpty();
    }

    private void togglePathPlayback() {
        if (!pathing.getPlayer().isActive()) {
            int start = PlaybackTimeline.previewStart(getPlayhead(), getTimeline());
            releasePlayhead();
            // Which is where the classic interface's button has the path set out from
            pathing.timeline.setCursorPosition(start);
        }
        pathing.playPauseButton.getOnClick().consume(null);
    }

    private boolean isPathPreviewEnabled() {
        return pathing.getMod().getCore().getSettingsRegistry().get(Setting.PATH_PREVIEW);
    }

    private void togglePathPreview() {
        SettingsRegistry settings = pathing.getMod().getCore().getSettingsRegistry();
        settings.set(Setting.PATH_PREVIEW, !settings.get(Setting.PATH_PREVIEW));
        settings.save();
    }

    private static final class PreviewPrompt extends GuiYesNoPopup {
        PreviewPrompt(GuiContainer container, String mode, Runnable switchToShots, Runnable preview) {
            super(container);
            setBackgroundColor(Colors.DARK_TRANSPARENT);
            getInfo().addElements(new VerticalLayout.Data(0.5),
                    new GuiLabel().setI18nText("replaymod.gui.desk.prompt.mode", mode).setColor(Colors.BLACK),
                    new GuiLabel().setI18nText("replaymod.gui.desk.prompt.message").setColor(Colors.BLACK));
            setYesI18nLabel("replaymod.gui.desk.prompt.shots").onAccept(switchToShots);
            setNoI18nLabel("replaymod.gui.desk.prompt.preview").onReject(preview);
            open();
        }

        @Override
        public boolean handleKey(KeyInput keyInput) {
            if (keyInput.isEscape()) {
                close(); // without taking either choice
                return true;
            }
            return super.handleKey(keyInput);
        }
    }

    // Snapshots

    /**
     * The timeline is saved as it changes, so what the snapshot offers is a state to come back to. It goes into the
     * replay file next to the timelines of the keyframe repository, which is also where to find it should it not be
     * the most recent one that is wanted.
     */
    void saveSnapshot() {
        SPTimeline timeline = getTimeline();
        ReplayFile replayFile = handler.getReplayFile();
        try {
            synchronized (replayFile) {
                Map<String, Timeline> timelines = replayFile.getTimelines(timeline);
                timelines.put(snapshotName(), timeline.getTimeline());
                replayFile.writeTimelines(timeline, timelines);
            }
            showStatus(I18n.translate("replaymod.gui.desk.saved"));
        } catch (IOException e) {
            LOGGER.error("Saving desk snapshot:", e);
            showStatus(I18n.translate("replaymod.gui.desk.ioerror"));
        }
    }

    void loadSnapshot() {
        SPTimeline timeline = getTimeline();
        ReplayFile replayFile = handler.getReplayFile();
        Timeline snapshot;
        try {
            synchronized (replayFile) {
                snapshot = replayFile.getTimelines(timeline).get(snapshotName());
            }
        } catch (IOException e) {
            LOGGER.error("Loading desk snapshot:", e);
            showStatus(I18n.translate("replaymod.gui.desk.ioerror"));
            return;
        }
        if (snapshot == null) {
            showStatus(I18n.translate("replaymod.gui.desk.nosnapshot"));
            return;
        }

        Runnable load = () -> {
            SPTimeline loaded = new SPTimeline(snapshot);
            if (pathing.getEntityTracker() != null) {
                loaded.setEntityTracker(pathing.getEntityTracker());
            }
            pathing.getMod().setCurrentTimeline(loaded);
            releasePlayhead();
            clearSelection();
            showStatus(I18n.translate("replaymod.gui.desk.loaded"));
        };
        boolean empty = true;
        for (Path path : timeline.getTimeline().getPaths()) {
            empty &= path.getKeyframes().isEmpty();
        }
        if (empty) {
            load.run();
        } else {
            // Takes the place of the timeline for good, there is no undoing it
            GuiYesNoPopup.open(overlay,
                    new GuiLabel().setI18nText("replaymod.gui.desk.loadprompt").setColor(Colors.BLACK)
            ).setYesI18nLabel("gui.yes").setNoI18nLabel("gui.no").onAccept(load);
        }
    }

    private static String snapshotName() {
        return I18n.translate("replaymod.gui.desk.snapshotname");
    }
}
