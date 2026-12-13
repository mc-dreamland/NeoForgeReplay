package com.replaymod.simplepathing.desk;

import com.replaymod.replaystudio.pathing.path.Timeline;
import de.johni0702.minecraft.gui.GuiRenderer;
import de.johni0702.minecraft.gui.RenderInfo;
import de.johni0702.minecraft.gui.container.GuiPanel;
import de.johni0702.minecraft.gui.element.GuiButton;
import de.johni0702.minecraft.gui.layout.CustomLayout;
import de.johni0702.minecraft.gui.utils.lwjgl.Color;
import de.johni0702.minecraft.gui.utils.lwjgl.ReadableDimension;
import net.minecraft.client.resource.language.I18n;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The column next to the preview: what clicking the timeline is about, what can be done to the keyframe it has
 * selected and what to the project as a whole, with a line at the bottom telling how things stand.
 */
final class DeskInspector extends GuiPanel {
    /** Kept clear at the top, for the overlay's button to leave the replay. */
    static final int HEADER_HEIGHT = 20;
    private static final int TITLE_HEIGHT = 13;
    private static final int STATUS_HEIGHT = 14;
    private static final int COLUMNS = 2;
    private static final int MIN_ROW_HEIGHT = 10;
    private static final int MAX_ROW_HEIGHT = 18;
    private static final int MAX_GROUP_SPACING = 9;
    private static final long STATUS_MILLIS = 4500;

    private static final int COLOR_TITLE = 0xffefdfc0;
    private static final int COLOR_STATUS = 0xffecd193;
    private static final int COLOR_LABEL = 0xffd6dcdf;
    static final int COLOR_LABEL_ACTIVE = 0xffe7b266;

    private final EditingDesk desk;
    /** Each a group of buttons which belong together, two to a row. */
    private final List<List<GuiButton>> groups = new ArrayList<>();
    private final Map<EditingDesk.Mode, GuiButton> modeButtons = new EnumMap<>(EditingDesk.Mode.class);

    private final GuiButton decreaseButton, increaseButton;
    private final GuiButton editButton, deleteButton;
    private final GuiButton undoButton, redoButton;
    private final GuiButton speedButton;

    private String status = "";
    private long statusUntil;

    DeskInspector(EditingDesk desk) {
        this.desk = desk;
        setBackgroundColor(new Color(32, 38, 43));

        List<GuiButton> modes = group();
        for (EditingDesk.Mode mode : EditingDesk.Mode.values()) {
            modeButtons.put(mode, button(modes, mode.key, () -> desk.setMode(mode)));
        }

        List<GuiButton> keyframe = group();
        decreaseButton = button(keyframe, "decrease", () -> desk.adjustLens(-1));
        increaseButton = button(keyframe, "increase", () -> desk.adjustLens(1));
        editButton = button(keyframe, "edit", desk::editKeyframe);
        deleteButton = button(keyframe, "delete", desk::deleteKeyframe);
        undoButton = button(keyframe, "undo", desk::undo);
        redoButton = button(keyframe, "redo", desk::redo);

        List<GuiButton> project = group();
        button(project, "save", desk::saveSnapshot);
        button(project, "load", desk::loadSnapshot);
        button(project, "repository", desk.pathing::keyframeRepoButtonPressed);
        button(project, "render", () -> desk.pathing.renderButton.getOnClick().consume(null));
        button(project, "showall", desk.ruler::showAll);
        speedButton = button(project, "speed", desk::cycleSpeed);

        setLayout(new CustomLayout<GuiPanel>() {
            @Override
            protected void layout(GuiPanel container, int width, int height) {
                int rows = 0;
                for (List<GuiButton> group : groups) {
                    rows += (group.size() + COLUMNS - 1) / COLUMNS;
                }
                int available = height - HEADER_HEIGHT - TITLE_HEIGHT - STATUS_HEIGHT;
                int rowHeight = Math.max(MIN_ROW_HEIGHT, Math.min(MAX_ROW_HEIGHT, available / rows));
                int spacing = Math.max(0, Math.min(MAX_GROUP_SPACING, (available - rows * rowHeight) / groups.size()));
                int columnWidth = (width - 3 * (COLUMNS + 1)) / COLUMNS;

                int y = HEADER_HEIGHT + TITLE_HEIGHT;
                for (List<GuiButton> group : groups) {
                    for (int i = 0; i < group.size(); i++) {
                        int x = 3 + i % COLUMNS * (columnWidth + 3);
                        set(group.get(i), x, y + i / COLUMNS * rowHeight, columnWidth, rowHeight - 1);
                    }
                    y += (group.size() + COLUMNS - 1) / COLUMNS * rowHeight + spacing;
                }
            }
        });
    }

    private List<GuiButton> group() {
        List<GuiButton> group = new ArrayList<>();
        groups.add(group);
        return group;
    }

    private GuiButton button(List<GuiButton> group, String key, Runnable onClick) {
        GuiButton button = new GuiButton(this).setI18nLabel("replaymod.gui.desk." + key).onClick(onClick);
        group.add(button);
        return button;
    }

    /** Has the given message take the place of the status line for a moment. */
    void showStatus(String message) {
        status = message;
        statusUntil = System.currentTimeMillis() + STATUS_MILLIS;
    }

    @Override
    public void draw(GuiRenderer renderer, ReadableDimension size, RenderInfo renderInfo) {
        if (renderInfo.getLayer() == 0) {
            updateButtons();
        }
        super.draw(renderer, size, renderInfo);
        if (renderInfo.getLayer() != 0) {
            return;
        }
        renderer.drawString(5, HEADER_HEIGHT + 2, COLOR_TITLE, I18n.translate("replaymod.gui.desk.title"));
        renderer.drawString(5, size.getHeight() - STATUS_HEIGHT + 2, COLOR_STATUS, currentStatus());
    }

    private void updateButtons() {
        boolean editable = desk.isEditable();
        LensProperty lens = desk.getMode().lens;
        Timeline timeline = desk.getTimeline().getTimeline();
        for (List<GuiButton> group : groups) {
            for (GuiButton button : group) {
                button.setEnabled(editable);
            }
        }
        for (Map.Entry<EditingDesk.Mode, GuiButton> entry : modeButtons.entrySet()) {
            entry.getValue().setLabelColor(entry.getKey() == desk.getMode() ? COLOR_LABEL_ACTIVE : COLOR_LABEL);
        }
        decreaseButton.setEnabled(editable && lens != null);
        increaseButton.setEnabled(editable && lens != null);
        editButton.setEnabled(editable && desk.hasSelection());
        deleteButton.setEnabled(editable && desk.hasSelection());
        undoButton.setEnabled(editable && timeline.peekUndoStack() != null);
        redoButton.setEnabled(editable && timeline.peekRedoStack() != null);
        speedButton.setLabel(desk.overlay.getSpeedSliderValue() + "x");
    }

    private String currentStatus() {
        boolean scrubbingReplay = desk.ruler.isScrubbingReplay();
        boolean hasMessage = System.currentTimeMillis() < statusUntil;
        if (scrubbingReplay || desk.getMode() == EditingDesk.Mode.TIME && !hasMessage) {
            // Down to the millisecond, lining up a moment in the replay is what this is for
            int replayTime = desk.scrubber.getReplayTime(desk.handler.getReplaySender().currentTimeStamp());
            return I18n.translate("replaymod.gui.desk.replaytime",
                    DeskTimeline.formatTime(replayTime, true) + replayTime / 10 % 10 + replayTime % 10);
        }
        if (hasMessage) {
            return status;
        }
        LensProperty lens = desk.getMode().lens;
        String mode = I18n.translate("replaymod.gui.desk." + desk.getMode().key);
        return lens == null ? mode : mode + " " + Math.round(lens.get(desk.handler)) + "°";
    }
}
