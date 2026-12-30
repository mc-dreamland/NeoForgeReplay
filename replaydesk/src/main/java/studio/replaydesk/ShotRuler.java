package studio.replaydesk;

import com.replaymod.lib.de.johni0702.minecraft.gui.GuiRenderer;
import com.replaymod.lib.de.johni0702.minecraft.gui.RenderInfo;
import com.replaymod.lib.de.johni0702.minecraft.gui.container.GuiPanel;
import com.replaymod.lib.de.johni0702.minecraft.gui.function.Click;
import com.replaymod.lib.de.johni0702.minecraft.gui.function.Draggable;
import com.replaymod.lib.de.johni0702.minecraft.gui.function.Scrollable;
import com.replaymod.lib.de.johni0702.minecraft.gui.utils.lwjgl.Point;
import com.replaymod.lib.de.johni0702.minecraft.gui.utils.lwjgl.ReadableDimension;
import com.replaymod.lib.de.johni0702.minecraft.gui.utils.lwjgl.ReadablePoint;
import com.replaymod.simplepathing.SPTimeline.SPPath;

final class ShotRuler extends GuiPanel implements Draggable, Scrollable {
    private final EditingDesk desk;
    private int start, span, total;
    private int pressed = -1, dragTo = -1, pressX;
    private int priorClick = -1;
    private long clickNanos;
    private static final int LEFT = 6;
    private static final int RANGE_TOP = 23;
    static final int HEIGHT = RANGE_TOP + 6;
    private enum Drag { NONE, PROJECT, SOURCE, KEY, PAN, LEFT_EDGE, RIGHT_EDGE, RANGE }
    private Drag drag = Drag.NONE;
    private int panStart, panSpan;
    private boolean following = true;
    private int pinnedTime = -1, pinnedSource = -1, pending = -1;
    private int requested = -1;
    private float seekRoll = Float.NaN;
    private boolean retried;
    private long nextSeek;
    private boolean jumping;
    private int sourceAtPress;
    private boolean snap;
    private int activeButton = -1;

    boolean dragging() { return drag != Drag.NONE; }
    boolean jumping() { return jumping; }
    boolean adjustingSource() { return drag == Drag.SOURCE; }

    ShotRuler(EditingDesk desk) { this.desk = desk; }

    private int pixels() { return Math.max(1, getLastSize().getWidth() - LEFT - 5); }
    private int x(long t) { return pixel(t, start, span); }
    private int pixel(long t, int offset, int length) {
        return LEFT + (int)Math.round((t-offset)*pixels()/(double)length);
    }
    private int time(int px, int offset, int length, int limit) {
        return Math.clamp(offset+Math.round((px-LEFT)*(double)length/pixels()), 0, limit);
    }
    private int duration() { return Math.max(1, desk.handler.getReplayDuration()); }
    boolean pinned() { return pinnedTime >= 0; }
    int projectTime() { return pinnedTime; }
    int sourceTime(int actual) { return pinned() ? pinnedSource : actual; }
    boolean seeking() {
        return pending >= 0 || requested >= 0 || jumping || (desk.handler.getReplaySender() instanceof com.replaymod.replay.FullReplaySender full && full.isHurrying());
    }
    void resume() {
        desk.selectedLens = -1;
        seekRoll = Float.NaN;
        pinnedTime = pinnedSource = pending = requested = -1;
        following = true;
    }

    private void scrub(int px) {
        if (drag == Drag.SOURCE) {
            // Adjust the recording at a fixed edit time using the ruler's current scale.
            long delta = Math.round((px - pressX) * (double)panSpan / pixels());
            pinnedSource = Math.clamp(sourceAtPress + delta, 0, duration());
            queueSeek();
        } else {
            int nearby = snap ? hit(px) : -1;
            seekProject(nearby >= 0 ? nearby : time(px, start, span, total));
        }
    }

    private void seekProject(int project) {
        pinnedTime = project;
        pinnedSource = ClipClock.recordingAt(desk.model(), pinnedTime, duration());
        LensKeys.applyLens(desk.model().getTimeline(), project, desk.handler);
        queueSeek();
    }

    private void queueSeek() {
        var sender = desk.handler.getReplaySender();
        rememberRoll();
        desk.path.timeline.setCursorPosition(pinnedTime);
        pending = pinnedSource;
        retried = false;
        requested = -1;
        if (!sender.paused() && !(sender instanceof com.replaymod.replay.FullReplaySender full && full.isHurrying()))
            sender.setReplaySpeed(0);
    }

    void rememberRoll() {
        var camera = desk.handler.getCameraEntity();
        seekRoll = camera == null ? Float.NaN : camera.roll;
    }

    void flushSeek() {
        if (jumping || !desk.editable()) return;
        var sender = desk.handler.getReplaySender();
        if (sender instanceof com.replaymod.replay.FullReplaySender full && full.isHurrying()) return;
        if (!sender.isAsyncMode()) return;
        if (requested >= 0) {
            // A backwards seek can replace Replay's camera, resetting its roll.
            var camera = desk.handler.getCameraEntity();
            if (camera != null && Float.isFinite(seekRoll)) camera.roll = seekRoll;
            if (!sender.paused()) sender.setReplaySpeed(0);
            int actual = sender.currentTimeStamp();
            int expected = requested;
            requested = -1;
            if (Math.abs(actual - expected) > 50) {
                if (!retried) {
                    retried = true;
                    pending = expected;
                } else {
                    pinnedTime = ClipClock.shotAt(desk.model(), actual, pinnedTime);
                    pinnedSource = actual;
                    desk.inspector.message(net.minecraft.client.resources.language.I18n.get(
                            "replaydesk.seek_failed", clock(actual, true)));
                }
            }
        }
        if (pending < 0) {
            if (pinned() && !sender.paused() && drag == Drag.NONE) resume();
            return;
        }
        if (System.nanoTime() < nextSeek) return;
        // Defer expensive world rebuilds until the pointer is released.
        int distance = pending - sender.currentTimeStamp();
        if (dragging() && (distance < 0 || distance >= 5000)) return;
        int target = pending;
        pending = -1;
        if (distance == 0) return;
        requested = target;
        jumping = true;
        try {
            if (!sender.paused()) sender.setReplaySpeed(0);
            desk.handler.doJump(target, true);
        } finally {
            jumping = false;
            nextSeek = System.nanoTime()+100_000_000L;
        }
    }

    void fit() {
        if (total == 0) return;
        start = 0;
        span = total;
        following = true;
    }

    void zoomBy(double factor) {
        if (span <= 0) return;
        int now = desk.playhead(desk.handler.getReplaySender().currentTimeStamp());
        zoom(now >= start && now <= start+span ? x(now) : LEFT+pixels()/2, factor);
    }

    private void zoom(int px, double factor) {
        double fraction = Math.clamp((px-LEFT)/(double)pixels(), 0, 1);
        int next = Math.clamp(Math.round(span*factor), Math.min(250,total), total);
        start = Math.clamp(start+Math.round((span-next)*fraction), 0, total-next);
        span = next;
        following = span == total;
    }

    private Point local(ReadablePoint screen) {
        Point pt = new Point(screen);
        getContainer().convertFor(this, pt);
        return pt;
    }

    private boolean inside(Point p) {
        return getLastSize() != null && p.getX() >= 0 && p.getY() >= 0
                && p.getX() < getLastSize().getWidth() && p.getY() < getLastSize().getHeight();
    }

    private int hit(int px) {
        int distance = 5;
        int result = -1;
        if(desk.lens()!=null) {
            for(var k:desk.lens().keys(desk.model().getTimeline())) {
                int d=Math.abs(x(k.getTime())-px);
                if(d<distance){distance=d;result=(int)k.getTime();}
            }
            return result;
        }
        for (SPPath track : SPPath.values()) {
            if(!show(track))continue;
            for (var k : desk.model().getPath(track).getKeyframes()) {
                if (desk.mode==EditingDesk.Mode.SUBJECT && !desk.model().isSpectatorKeyframe(k.getTime())) continue;
                int diff = Math.abs(x(k.getTime()) - px);
                if (diff < distance) { result = (int)k.getTime(); distance = diff; }
            }
        }
        return result;
    }

    private boolean show(SPPath track){
        return desk.lens()==null && (desk.mode==EditingDesk.Mode.SHOT || (desk.mode==EditingDesk.Mode.TIME)==(track==SPPath.TIME));
    }

    @Override public void draw(GuiRenderer g, ReadableDimension size, RenderInfo info) {
        super.draw(g,size,info);
        if (info.getLayer() != 0) return;
        int duration = desk.handler.getReplayDuration();
        int stamp = Math.clamp(desk.handler.getReplaySender().currentTimeStamp(), 0, duration);
        int now = desk.playhead(stamp);
        stamp = sourceTime(stamp);
        total = Math.max(1, Math.max(now,ClipClock.shotAt(desk.model(),duration,now)));
        for (SPPath track : SPPath.values())
            for (var k : desk.model().getPath(track).getKeyframes()) total = Math.max(total,(int)k.getTime());
        for(var channel:new LensKeys[]{LensKeys.ROLL,LensKeys.FOV})
            for(var k:channel.keys(desk.model().getTimeline()))total=Math.max(total,(int)k.getTime());
        if (span == 0) span = Math.min(30_000,total);
        span = Math.min(span,total);
        if (following && drag==Drag.NONE && (now < start || now > (long)start + span)) start = now - span / 6;
        start = Math.clamp(start,0,total - span);
        desk.path.overlay.timeline.setCursorPosition(stamp);
        if (desk.path.timeline.getLength() < total) desk.path.timeline.setLength(total);
        desk.path.timeline.setCursorPosition(now);
        g.drawRect(0, 0, size.getWidth(), RANGE_TOP, 0xff242a2f);
        ticks(g);
        if (span < total) {
            int lo = pixel(start, 0, total);
            int hi = pixel((long)start + span, 0, total);
            g.drawRect(lo, RANGE_TOP + 2, Math.max(1, hi-lo), 2, 0xff657885);
            g.drawRect(lo-1, RANGE_TOP+1, 3, 4, 0xffcbd4d8);
            g.drawRect(hi-1, RANGE_TOP+1, 3, 4, 0xffcbd4d8);
        }
        var model = desk.model();
        if(desk.lens()!=null)for(var k:desk.lens().keys(model.getTimeline())) {
            if(k.getTime()>=start && k.getTime()<=(long)start+span)
                diamond(g,x(k.getTime()),desk.selectedLens==k.getTime()?0xffffebac:0xffb798e7);
        }
        for (SPPath track : SPPath.values()) {
            if(!show(track))continue;
            for (var k : model.getPath(track).getKeyframes()) {
                if (desk.mode==EditingDesk.Mode.SUBJECT && !model.isSpectatorKeyframe(k.getTime())) continue;
                int t = (int)k.getTime();
                if (t < start || t > (long)start + span) continue;
                if (desk.mode==EditingDesk.Mode.SHOT && track == SPPath.TIME && model.isPositionKeyframe(t)) continue;
                boolean selected = desk.path.getMod().getSelectedPath()!=null && desk.path.getMod().getSelectedTime()==t;
                diamond(g,x(t),selected ? 0xffffebac : track == SPPath.TIME ? 0xff71c9da : 0xffe7a24f);
            }
        }
        if (dragTo >= 0) diamond(g,x(dragTo),0xffffffff);
        int px = x(now);
        if (px >= LEFT && px <= LEFT+pixels()) {
            g.drawRect(px,0,1,23,0xffed7665);
            g.drawRect(px-2,0,5,2,0xffed7665);
        }
    }

    static String clock(int ms, boolean fraction) {
        int minutes = ms / 60000, seconds = ms / 1000 % 60;
        return minutes + ":" + (seconds < 10 ? "0" : "") + seconds + (fraction ? "." + ms / 100 % 10 : "");
    }

    private static void diamond(GuiRenderer g,int x,int color) {
        for (int dy=-3;dy<=3;dy++) {
            int r=3-Math.abs(dy);
            g.drawRect(x-r,17+dy,2*r+1,1,color);
        }
    }

    private void ticks(GuiRenderer g) {
        int offset = start, length = span;
        int baseline = 17;
        int unit = 1;
        for (int step : new int[]{1,2,5,10,20,50,100,200,500,1000,2000,5000,10000,15000,30000,
                60000,120000,300000,600000,1200000,3600000,7200000,18000000,36000000,360000000,1000000000}) {
            unit = step;
            if ((long)unit*pixels() >= 56L*length) break;
        }
        int minor = Math.max(1,unit/10);
        g.drawRect(LEFT,baseline,pixels(),1,0xff697780);
        for (long tick=(long)offset/minor*minor; tick<=(long)offset+length; tick+=minor) {
            int px = pixel(tick,offset,length);
            if (px<LEFT) continue;
            boolean major = tick%unit==0;
            int h = major ? 5 : tick%(minor*5)==0 ? 3 : 2;
            g.drawRect(px,baseline-h,1,h,major?0xffc3cbd1:0xff75838e);
            if (major && px+45 < LEFT+pixels()) {
                String label = clock((int)tick,unit<1000);
                if (unit<100) label += (tick/10)%10;
                g.drawString(px+1,1,0xffb6bfc5,label);
            }
        }
    }

    @Override public boolean mouseClick(Click click) {
        Point pt = local(click);
        if (!inside(pt) || !desk.editable() || span<=0 || pt.getX()<LEFT-2) return false;
        int px = pt.getX();
        pressX = px;
        panStart = start;
        panSpan = span;
        if (dragging() || click.button < 0 || click.button > 2) return false;
        activeButton = click.button;
        if (click.button == 2) { drag = Drag.PAN; return true; }
        if (click.button == 1) {
            int actual = desk.handler.getReplaySender().currentTimeStamp();
            sourceAtPress = sourceTime(actual);
            if (!pinned()) pinnedTime = desk.playhead(actual);
            drag = Drag.SOURCE;
            priorClick = -1;
            desk.clearSelection();
            scrub(px);
            return true;
        }
        if (pt.getY() >= RANGE_TOP && span < total) {
            int lo = pixel(start,0,total), hi = pixel((long)start+span,0,total);
            if (Math.abs(px-lo)<=3 && px-lo<=hi-px) drag=Drag.LEFT_EDGE;
            else if (Math.abs(px-hi)<=3) drag=Drag.RIGHT_EDGE;
            else {
                drag=Drag.RANGE;
                if (px<lo || px>hi) start=panStart=Math.clamp(time(px,0,total,total)-span/2,0,total-span);
            }
            following=false;
            return true;
        }
        snap = (click.modifiers & org.lwjgl.glfw.GLFW.GLFW_MOD_SHIFT) != 0;
        int key = !snap && pt.getY() >= 12 && pt.getY() < RANGE_TOP ? hit(px) : -1;
        if (key<0) {
            drag = Drag.PROJECT;
            priorClick=-1;
            desk.clearSelection();
            scrub(px);
            return true;
        }
        drag=Drag.KEY;
        SPPath track = desk.mode!=EditingDesk.Mode.TIME && desk.model().isPositionKeyframe(key) ? SPPath.POSITION : SPPath.TIME;
        if(desk.lens()!=null){
            desk.selectedLens=key;
            int v=desk.lens().value(desk.model().getTimeline(),key);
            if(desk.mode==EditingDesk.Mode.FOV)desk.fov=v/100f;
            else if(desk.handler.getCameraEntity()!=null)desk.handler.getCameraEntity().roll=v/100f;
        } else desk.path.getMod().setSelected(track,key);
        long now = System.nanoTime();
        if (priorClick == key && now - clickNanos < 320_000_000L) {
            desk.editKey();
            priorClick = -1; pressed = -1;
        } else {
            priorClick = key;
            clickNanos = now;
            pressed = key;
        }
        return true;
    }

    @Override public boolean mouseDrag(Click click) {
        if (click.button != activeButton || !dragging() || span<=0) return false;
        int px = local(click).getX();
        int min = Math.min(total,250);
        int delta = (int)Math.round((px-pressX)*(double)total/pixels());
        switch (drag) {
            case PROJECT, SOURCE -> scrub(px);
            case KEY -> {
                if (pressed>=0 && (Math.abs(px-pressX)>=3 || dragTo>=0)) {
                    dragTo = time(px,start,span,total);
                    priorClick = -1;
                }
            }
            case PAN -> {
                following=false;
                start=Math.clamp(panStart+Math.round((pressX-px)*(double)span/pixels()),0,total-span);
            }
            case RANGE -> start=Math.clamp(panStart+delta,0,total-span);
            case LEFT_EDGE -> {
                int end=panStart+panSpan;
                start=Math.clamp(panStart+delta,0,end-min);
                span=end-start;
            }
            case RIGHT_EDGE -> span=Math.clamp(panSpan+delta,min,total-start);
            default -> {}
        }
        return true;
    }

    @Override public boolean mouseRelease(Click click) {
        if (click.button != activeButton || !dragging()) return false;
        if (drag == Drag.KEY && pressed >= 0) {
            if (dragTo >= 0) desk.move(pressed,dragTo);
            else seekProject(pressed);
        }
        if (drag==Drag.PROJECT || drag==Drag.SOURCE) {
            scrub(local(click).getX());
            nextSeek=0;
        }
        cancelDrag();
        return true;
    }

    void cancelDrag() {
        drag=Drag.NONE;
        activeButton = -1;
        pressed=dragTo=-1;
    }

    @Override public boolean scroll(ReadablePoint mouse,int delta) {
        Point pt = local(mouse);
        return inside(pt) && desk.view.changeSpeed(delta / 120.0);
    }
}
