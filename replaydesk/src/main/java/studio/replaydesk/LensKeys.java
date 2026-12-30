package studio.replaydesk;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import com.replaymod.replaystudio.pathing.path.*;
import com.replaymod.replaystudio.pathing.property.*;
import com.replaymod.replaystudio.pathing.change.*;
import com.replaymod.replaystudio.pathing.interpolation.LinearInterpolator;
import java.io.IOException;
import java.util.*;

public final class LensKeys extends AbstractProperty<Integer> {
    public static final LensKeys ROLL = new LensKeys("roll", 2);
    public static final LensKeys FOV = new LensKeys("fov", 3);
    private final int index;
    private final PropertyPart<Integer> part = new PropertyParts.ForInteger(this,true);

    private LensKeys(String name,int index) {
        super("replaydesk_"+name,"replaydesk."+name,null,0);
        this.index=index;
    }
    public Collection<PropertyPart<Integer>> getParts() { return List.of(part); }
    // Apply both lens channels after Replay has applied the native camera pose.
    public void applyToGame(Integer value,Object game) {}
    public Integer fromJson(JsonReader reader) throws IOException { return reader.nextInt(); }
    public void toJson(JsonWriter writer,Integer value) throws IOException { writer.value(value); }

    Path path(Timeline timeline) {
        return timeline.getPaths().size()>index ? timeline.getPaths().get(index) : null;
    }
    Collection<Keyframe> keys(Timeline timeline) {
        Path p=path(timeline);
        return p==null ? List.of() : p.getKeyframes();
    }
    Integer value(Timeline timeline,long time) {
        Integer prev=null; long last=0;
        for (Keyframe k:keys(timeline)) {
            Integer v=k.getValue(this).orElse(null);
            if (v==null) continue;
            if (time<=k.getTime()) {
                if (prev==null || time==k.getTime()) return v;
                return prev+(int)Math.round((v-prev)*(time-last)/(double)(k.getTime()-last));
            }
            prev=v; last=k.getTime();
        }
        return prev;
    }

    void put(Timeline timeline,long time,int value) {
        while(timeline.getPaths().size()<=index) timeline.createPath();
        Path p=path(timeline);
        List<Change> changes=new ArrayList<>();
        try {
            if(p.getKeyframe(time)==null) apply(timeline,changes,AddKeyframe.create(p,time));
            apply(timeline,changes,UpdateKeyframeProperties.create(p,p.getKeyframe(time)).setValue(this,value).done());
            for(PathSegment segment:p.getSegments()) {
                if(segment.getInterpolator()==null) {
                    var linear=new LinearInterpolator();
                    linear.registerProperty(this);
                    apply(timeline,changes,SetInterpolator.create(segment,linear));
                }
            }
        } catch(RuntimeException error) {
            for(Change c:changes.reversed()) c.undo(timeline);
            throw error;
        }
        timeline.pushChange(CombinedChange.createFromApplied(changes.toArray(Change[]::new)));
    }
    void move(Timeline timeline,int from,int to) {
        Path p=path(timeline);
        if(p==null || p.getKeyframe(from)==null || p.getKeyframe(to)!=null) return;
        int value=p.getKeyframe(from).getValue(this).orElseThrow();
        var remove=RemoveKeyframe.create(p,p.getKeyframe(from));
        remove.apply(timeline);
        try { put(timeline,to,value); }
        catch(RuntimeException e){remove.undo(timeline);throw e;}
        var added=timeline.peekUndoStack();
        timeline.undoLastChange();
        added.apply(timeline);
        timeline.pushChange(CombinedChange.createFromApplied(remove,added));
    }

    private static void apply(Timeline t,List<Change> changes,Change c) {
        c.apply(t); changes.add(c);
    }

    public static void applyLens(Timeline t,long time,com.replaymod.replay.ReplayHandler handler) {
        var camera=handler.getCameraEntity();
        Integer roll=ROLL.value(t,time);
        if(camera!=null && roll!=null) camera.roll=roll/100f;
        var p=com.replaymod.simplepathing.ReplayModSimplePathing.instance.getGuiPathing();
        Integer fov=FOV.value(t,time);
        if(p!=null && fov!=null) {
            var desk=((DeskAccess)p).replaydesk$getDesk();
            if(desk!=null && desk.handler==handler) desk.fov=fov/100f;
        }
    }
}
