package studio.replaydesk;

import com.replaymod.lib.de.johni0702.minecraft.gui.container.GuiPanel;
import com.replaymod.lib.de.johni0702.minecraft.gui.element.GuiButton;
import com.replaymod.lib.de.johni0702.minecraft.gui.layout.CustomLayout;
import com.replaymod.lib.de.johni0702.minecraft.gui.layout.Layout;
import com.replaymod.lib.de.johni0702.minecraft.gui.utils.lwjgl.Color;
import com.replaymod.replay.ReplayHandler;
import com.replaymod.replay.ReplayModReplay;
import com.replaymod.replay.gui.overlay.GuiReplayOverlay;
import com.replaymod.simplepathing.SPTimeline;
import com.replaymod.simplepathing.SPTimeline.SPPath;
import com.replaymod.simplepathing.gui.GuiPathing;
import com.replaymod.replaystudio.pathing.change.Change;
import com.replaymod.replaystudio.pathing.change.CombinedChange;
import java.util.ArrayList;
import net.minecraft.client.resources.language.I18n;

public final class EditingDesk {
    final GuiPathing path;
    final ReplayHandler handler;
    private final GuiReplayOverlay overlay;
    private final Layout original;
    private final GuiPanel bar = new GuiPanel() {
        @Override public void draw(com.replaymod.lib.de.johni0702.minecraft.gui.GuiRenderer g,
                com.replaymod.lib.de.johni0702.minecraft.gui.utils.lwjgl.ReadableDimension size,
                com.replaymod.lib.de.johni0702.minecraft.gui.RenderInfo info) {
            super.draw(g, size, info);
            if (info.getLayer() == 0 && size.getWidth() >= 288)
                g.drawString(101, 6, 0xffecd8af, ShotRuler.clock(path.timeline.getCursorPosition(), true));
        }
    };
    private final GuiButton playback = new GuiButton();
    private final GuiButton mark = new GuiButton();
    private final GuiButton preview = new GuiButton();
    private final GuiButton zoomOut = new GuiButton();
    private final GuiButton zoomIn = new GuiButton();
    private final GuiButton tools = new GuiButton();
    private final GuiButton back = new GuiButton();
    final ShotRuler ruler;
    private boolean compact = true;
    public boolean showCameraPath;
    enum Mode {
        SHOT("shot"), TIME("time"), CAMERA("camera"), ROLL("roll"), FOV("fov"), SUBJECT("spectate");
        final String key;
        Mode(String key){this.key=key;}
    }
    Mode mode=Mode.SHOT;
    int selectedLens=-1;
    float fov;
    final PreviewPane view;
    final ProjectPanel inspector;

    void clearSelection(){selectedLens=-1;path.getMod().setSelected(null,0);}
    void mode(Mode next){mode=next;clearSelection();}
    LensKeys lens(){return mode==Mode.ROLL?LensKeys.ROLL:mode==Mode.FOV?LensKeys.FOV:null;}
    void adjust(int sign){
        var cam=handler.getCameraEntity();
        if(cam==null)return;
        if(!handler.getReplaySender().paused())selectedLens=-1;
        if(mode==Mode.ROLL) {
            cam.roll=Math.clamp(cam.roll+5*sign,-180,180);
            if(ruler.seeking())ruler.rememberRoll();
        }
        if(mode==Mode.FOV)fov=Math.clamp(fov+5*sign,15,150);
        if(selectedLens>=0 && lens()!=null)lens().put(model().getTimeline(),selectedLens,
                Math.round(100*(mode==Mode.ROLL?cam.roll:fov)));
    }
    void editKey(){
        if(lens()!=null) {inspector.message(I18n.get("replaydesk.adjust"));return;}
        var track=path.getMod().getSelectedPath();
        if(track!=null && model().getKeyframe(track,path.getMod().getSelectedTime())!=null)
            path.openEditKeyframePopup(track,path.getMod().getSelectedTime());
    }
    void deleteKey(){
        if(lens()!=null) {
            var p=lens().path(model().getTimeline());
            if(p!=null && p.getKeyframe(selectedLens)!=null)
                model().getTimeline().applyChange(com.replaymod.replaystudio.pathing.change.RemoveKeyframe.create(p,p.getKeyframe(selectedLens)));
        } else if(path.getMod().getSelectedPath()!=null) {
            long at=path.getMod().getSelectedTime();
            if(mode==Mode.SHOT && model().isPositionKeyframe(at) && model().isTimeKeyframe(at)) {
                model().removePositionKeyframe(at);
                model().removeTimeKeyframe(at);
                groupLastPair();
            } else path.deleteButtonPressed();
        }
        clearSelection();
    }

    private void groupLastPair() {
        var t=model().getTimeline();
        var second=t.peekUndoStack();
        t.undoLastChange();
        var first=t.peekUndoStack();
        t.undoLastChange();
        t.applyChange(CombinedChange.create(first,second));
    }

    public EditingDesk(GuiPathing path, ReplayHandler handler) {
        this.path = path;
        this.handler = handler;
        overlay = path.overlay;
        fov=overlay.getMinecraft().options.fov().get();
        view=new PreviewPane(this);
        inspector=new ProjectPanel(this);
        original = overlay.getLayout();
        ruler = new ShotRuler(this);
        zoomOut.setLabel("-").onClick(() -> ruler.zoomBy(1.6));
        zoomIn.setLabel("+").onClick(() -> ruler.zoomBy(0.625));
        zoomOut.setTooltip(new com.replaymod.lib.de.johni0702.minecraft.gui.element.GuiTooltip().setI18nText("replaydesk.out"));
        zoomIn.setTooltip(new com.replaymod.lib.de.johni0702.minecraft.gui.element.GuiTooltip().setI18nText("replaydesk.in"));
        playback.onClick(() -> {
            ruler.resume();
            overlay.playPauseButton.getOnClick().consume(null);
        });
        mark.setI18nLabel("replaydesk.add").onClick(this::markLive);
        preview.onClick(this::requestPreview);
        tools.setI18nLabel("replaydesk.tools").onClick(this::showTools);
        back.setI18nLabel("replaydesk.back").onClick(this::showCompact);
        var pathToggle = new GuiButton().setI18nLabel("replaydesk.path");
        pathToggle.onClick(() -> {
            showCameraPath = !showCameraPath;
            pathToggle.setLabelColor(showCameraPath ? 0xffe7b266 : 0xffd6dcdf);
        });
        bar.setBackgroundColor(new Color(30,33,36,255)).addElements(null, playback, mark, preview, tools, zoomOut, zoomIn, pathToggle, ruler);
        bar.setLayout(new CustomLayout<GuiPanel>() {
            @Override protected void layout(GuiPanel c, int w, int h) {
                set(playback, 3, 2, 38, 16);
                set(mark, 44, 2, 48, 16);
                set(preview, w - 84, 2, 40, 16);
                set(tools, w - 42, 2, 39, 16);
                set(zoomOut, w - 125, 2, 18, 16);
                set(pathToggle, w - 167, 2, 40, 16);
                set(zoomIn, w - 105, 2, 18, 16);
                set(ruler, 3, 19, w - 6, ShotRuler.HEIGHT);
            }
        });
        showCompact();
    }

    private void requestPreview() {
        if (overlay.getMaxLayer() != 0) return;
        if (overlay.isCloseable() && switch (mode) {
            case ROLL, FOV -> !lens().keys(model().getTimeline()).isEmpty();
            case CAMERA -> !model().getPositionPath().getKeyframes().isEmpty();
            default -> false;
        }) {
            new PreviewPrompt(overlay, I18n.get("replaydesk." + mode.key),
                    () -> mode(Mode.SHOT), this::togglePreview);
            return;
        }
        togglePreview();
    }

    private void togglePreview() {
        if (overlay.isCloseable()) { ruler.resume(); path.timeline.setCursorPosition(0); }
        path.playPauseButton.getOnClick().consume(null);
    }

    private void showCompact() {
        compact = true;
        overlay.removeElement(back);
        overlay.removeElement(overlay.topPanel);
        overlay.removeElement(path.panel);
        overlay.addElements(null, view,inspector,bar);
        overlay.setLayout(new CustomLayout<GuiReplayOverlay>() {
            @Override protected void layout(GuiReplayOverlay screen, int w, int h) {
                int top = h - (20 + ShotRuler.HEIGHT);
                int side=Math.clamp(w/5,99,152);
                set(view,0,0,w-side,top);
                set(inspector,w-side,0,side,top);
                set(bar, 0, top, w, h - top);
                // The native exit control is available inside Tools.
                set(overlay.exitButton, w + 4, top, 40, 16);
                set(overlay.statusIndicatorPanel, w / 2, top - 18, w / 2 - 5, 16);
                boolean active = !overlay.isCloseable();
                playback.setLabel(I18n.get(handler.getReplaySender().paused() ? "replaydesk.play" : "replaydesk.pause"));
                preview.setLabel(I18n.get(active ? "replaydesk.stop" : "replaydesk.preview"));
                playback.setEnabled(!active);
                mark.setEnabled(!active);
                tools.setEnabled(!active);
                var mc=overlay.getMinecraft();
                if(mc.level!=null && mc.screen==null && mc.getOverlay()==null && overlay.isVisible()
                        && !mc.options.hideGui && !overlay.isMouseVisible()) overlay.setMouseVisible(true);
            }
        });
    }

    private void showTools() {
        if (!overlay.isCloseable()) return;
        compact = false;
        view.closeFrame();
        overlay.removeElement(view);
        overlay.removeElement(inspector);
        overlay.removeElement(bar);
        overlay.addElements(null, overlay.topPanel, path.panel, back);
        overlay.setLayout(new CustomLayout<GuiReplayOverlay>(original) {
            @Override protected void layout(GuiReplayOverlay screen, int w, int h) {
                set(back, 4, h - 22, Math.max(67, back.getMinSize().getWidth()+10), 18);
            }
        });
    }

    public void closePreview(ReplayHandler closing) {
        if (handler == closing) view.closeFrame();
    }

    public static EditingDesk current() {
        var mod = com.replaymod.simplepathing.ReplayModSimplePathing.instance;
        if (mod == null || mod.getGuiPathing() == null) return null;
        var desk = ((DeskAccess)mod.getGuiPathing()).replaydesk$getDesk();
        if (desk == null || !desk.compact || !desk.overlay.isVisible()) return null;
        if (ReplayModReplay.instance.getReplayHandler() != desk.handler) return null;
        return desk;
    }

    public boolean hasInput() {
        var mc = overlay.getMinecraft();
        return editable() && mc.level != null && mc.getOverlay() == null && !mc.options.hideGui
                && mc.screen instanceof DeskScreen;
    }

    public boolean controlsCamera() { return hasInput() && handler.isCameraView(); }

    public boolean openMenu() {
        for (var child : overlay.getChildren()) {
            if (child instanceof PreviewPrompt prompt && prompt.getLayer() == overlay.getMaxLayer()) {
                prompt.dismiss();
                return true;
            }
        }
        if (!hasInput()) return false;
        view.release();
        ruler.cancelDrag();
        overlay.getMinecraft().setScreen(new net.minecraft.client.gui.screens.PauseScreen(true));
        return true;
    }

    public boolean jumping(ReplayHandler replay) {
        return handler == replay && ruler.jumping();
    }

    public void motion(long window, double x, double y) {
        if (window == overlay.getMinecraft().getWindow().handle()) view.motion(x, y);
    }

    public boolean scroll(long window, double steps) {
        return window == overlay.getMinecraft().getWindow().handle() && hasInput() && view.changeSpeed(steps);
    }

    public WorldView worldView() {
        var mc = overlay.getMinecraft();
        return mc.level != null && !mc.options.hideGui && mc.getOverlay() == null
                && (mc.screen == null || mc.screen instanceof DeskScreen)
                ? view.world : null;
    }

    void beforeFrame() {
        view.moveKeys();
        ruler.flushSeek();
    }

    SPTimeline model() { return path.getMod().getCurrentTimeline(); }

    public SPTimeline playbackCopy() throws java.io.IOException {
        return PlaybackTimeline.build(model(), handler);
    }
    boolean editable() {
        return compact && overlay.isCloseable() && overlay.isAllowUserInput()
                && overlay.getMaxLayer() == 0 && handler == ReplayModReplay.instance.getReplayHandler();
    }

    int playhead(int source) {
        var player = ((DeskAccess)path).replaydesk$getPlayer();
        if (player.isActive()) return (int)player.getTimePassed();
        if (ruler.pinned() && (handler.getReplaySender().paused() || ruler.seeking())) return ruler.projectTime();
        return ClipClock.shotAt(model(), source, path.timeline.getCursorPosition());
    }

    public void markLive() {
        if (!editable()) return;
        int source = Math.clamp(handler.getReplaySender().currentTimeStamp(), 0, handler.getReplayDuration());
        insert(playhead(source), ruler.sourceTime(source));
    }

    void insert(int time, int source) {
        if (!editable()) return;
        var camera = handler.getCameraEntity();
        if (camera == null) return;
        Mode capture=mode;
        if(lens()!=null) {
            lens().put(model().getTimeline(),time,Math.round(100*(mode==Mode.ROLL?camera.roll:fov)));
            selectedLens=handler.getReplaySender().paused()?time:-1;
            return;
        }
        var subject = overlay.getMinecraft().getCameraEntity();
        int entity = handler.isCameraView() || subject == null ? -1 : subject.getId();
        if(capture==Mode.SUBJECT && entity<0){inspector.message(I18n.get("replaydesk.pick"));return;}
        double x = camera.getX(), y = camera.getY(), z = camera.getZ();
        float yaw = camera.getYRot(), pitch = camera.getXRot(), roll = camera.roll;
        var snapshot = model();
        Runnable commit = () -> {
            if (!editable() || model() != snapshot) return;
            boolean pose=capture!=Mode.TIME;
            if (pose) {
                if (!snapshot.isPositionKeyframe(time)) snapshot.addPositionKeyframe(time,x,y,z,yaw,pitch,roll,entity);
                else if (!snapshot.isSpectatorKeyframe(time) && entity < 0)
                    snapshot.getTimeline().pushChange(snapshot.updatePositionKeyframe(time,x,y,z,yaw,pitch,roll));
                else pose=false;
            }
            if (capture==Mode.TIME || capture==Mode.SHOT) {
                if (snapshot.isTimeKeyframe(time)) snapshot.getTimeline().pushChange(snapshot.updateTimeKeyframe(time,source));
                else snapshot.addTimeKeyframe(time,source);
                if(pose)groupLastPair();
            }
            path.getMod().setSelected(capture==Mode.TIME?SPPath.TIME:SPPath.POSITION,time);
        };
        if (snapshot.getEntityTracker() != null || path.loadEntityTracker(commit)) commit.run();
    }

    void move(int from, int to) {
        var m = model();
        if(!editable() || from==to)return;
        if(lens()!=null){
            var p=lens().path(m.getTimeline());
            if(p!=null && p.getKeyframe(to)==null){lens().move(m.getTimeline(),from,to);selectedLens=to;}
            return;
        }
        boolean position = mode!=Mode.TIME && m.isPositionKeyframe(from);
        boolean time = (mode==Mode.TIME || mode==Mode.SHOT) && m.isTimeKeyframe(from);
        if((position && m.isPositionKeyframe(to)) || (time && m.isTimeKeyframe(to)))return;
        if (!position && !time) return;
        int stamp = ClipClock.recordingAt(m,to,handler.getReplayDuration());
        ArrayList<Change> changes = new ArrayList<>();
        try {
            if (position) changes.add(m.moveKeyframe(SPPath.POSITION,from,to));
            if (time) {
                changes.add(m.moveKeyframe(SPPath.TIME,from,to));
                if(mode==Mode.SHOT)changes.add(m.updateTimeKeyframe(to,stamp));
            }
        } catch (RuntimeException ex) {
            for (var change : changes.reversed()) change.undo(m.getTimeline());
            throw ex;
        }
        m.getTimeline().pushChange(CombinedChange.createFromApplied(changes.toArray(Change[]::new)));
        path.getMod().setSelected(position ? SPPath.POSITION : SPPath.TIME,to);
    }
}
