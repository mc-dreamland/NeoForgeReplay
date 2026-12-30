package studio.replaydesk;

import com.replaymod.lib.de.johni0702.minecraft.gui.*;
import com.replaymod.lib.de.johni0702.minecraft.gui.container.GuiPanel;
import com.replaymod.lib.de.johni0702.minecraft.gui.element.GuiButton;
import com.replaymod.lib.de.johni0702.minecraft.gui.layout.CustomLayout;
import com.replaymod.lib.de.johni0702.minecraft.gui.utils.lwjgl.ReadableDimension;
import com.replaymod.lib.de.johni0702.minecraft.gui.utils.lwjgl.Color;
import com.replaymod.replaystudio.pathing.serialize.TimelineSerialization;
import com.replaymod.simplepathing.SPTimeline;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.resources.language.I18n;

final class ProjectPanel extends GuiPanel {
    private final EditingDesk desk;
    private final GuiButton[] btn;
    private String status="";
    private long statusUntil;

    ProjectPanel(EditingDesk desk) {
        this.desk=desk;
        setBackgroundColor(new Color(32,38,43));
        btn=new GuiButton[]{
            action("shot",()->desk.mode(EditingDesk.Mode.SHOT)),action("time",()->desk.mode(EditingDesk.Mode.TIME)),
            action("camera",()->desk.mode(EditingDesk.Mode.CAMERA)),action("roll",()->desk.mode(EditingDesk.Mode.ROLL)),
            action("fov",()->desk.mode(EditingDesk.Mode.FOV)),action("spectate",()->desk.mode(EditingDesk.Mode.SUBJECT)),
            action("minus",()->desk.adjust(-1)),action("plus",()->desk.adjust(1)),
            action("edit",desk::editKey),action("delete",desk::deleteKey),
            action("undo",()->history(false)),action("redo",()->history(true)),
            action("save",()->project(false)),action("load",()->project(true)),
            action("paths",desk.path::keyframeRepoButtonPressed),action("export",()->desk.path.renderButton.getOnClick().consume(null)),
            action("fit",()->desk.ruler.fit()),action("speed",this::cycleSpeed)
        };
        addElements(null,btn);
        setLayout(new CustomLayout<GuiPanel>() {
            @Override protected void layout(GuiPanel c,int w,int h) {
                int step=Math.max(10,Math.min(18,(h-34)/9));
                int gap=Math.clamp((h-9*step-28)/3,0,9);
                int col=(w-9)/2;
                for(int i=0;i<btn.length;i++) {
                    int row=i/2;
                    int top=15+row*step+(row>=3?gap:0)+(row>=6?gap:0);
                    set(btn[i],3+(i%2)*(col+3),top,col,step-1);
                    boolean enabled=desk.editable();
                    if(i==6 || i==7)enabled &= desk.lens()!=null;
                    if(i==8 || i==9)enabled &= desk.selectedLens>=0 || desk.path.getMod().getSelectedPath()!=null;
                    if(i==10)enabled &= desk.model().getTimeline().peekUndoStack()!=null;
                    if(i==11)enabled &= desk.model().getTimeline().peekRedoStack()!=null;
                    btn[i].setEnabled(enabled);
                }
                for(int i=0;i<6;i++)btn[i].setLabelColor(i==desk.mode.ordinal()?0xffe7b266:0xffd6dcdf);
                double speed=desk.handler.getReplaySender().getReplaySpeed();
                btn[17].setLabel(speed>0 ? speed+"×" : I18n.get("replaydesk.speed"));
            }
        });
    }
    private GuiButton action(String key,Runnable r){return new GuiButton().setI18nLabel("replaydesk."+key).onClick(r);}
    private void cycleSpeed() {
        var sender=desk.handler.getReplaySender();
        double speed=sender.getReplaySpeed();
        sender.setReplaySpeed(speed<0.5f?0.5f:speed<1?1:speed<2?2:0.25f);
    }
    private void history(boolean redo) {
        var t=desk.model().getTimeline();
        if(redo && t.peekRedoStack()!=null)t.redoLastChange();
        if(!redo && t.peekUndoStack()!=null)t.undoLastChange();
        desk.clearSelection();
    }
    void message(String msg){status=msg;statusUntil=System.currentTimeMillis()+4500;}
    private void project(boolean load) {
        try {
            var meta=desk.handler.getReplayFile().getMetaData();
            Path dir=getMinecraft().gameDirectory.toPath().resolve("replaydesk_projects");
            Path file=dir.resolve(meta.getDate()+"-"+meta.getDuration()+".json");
            var codec=new TimelineSerialization(desk.model(),null);
            if(load) {
                if(!Files.isRegularFile(file)){message(I18n.get("replaydesk.nofile"));return;}
                var data=codec.deserialize(Files.readString(file));
                var t=new SPTimeline(Objects.requireNonNull(data.get("project")));
                if(desk.path.getEntityTracker()!=null)t.setEntityTracker(desk.path.getEntityTracker());
                desk.path.getMod().setCurrentTimeline(t);
                desk.ruler.resume();
                desk.clearSelection();
            } else {
                Files.createDirectories(dir);
                var temp=Files.createTempFile(dir,"project-", ".tmp");
                try {
                    Files.writeString(temp,codec.serialize(Map.of("project",desk.model().getTimeline())));
                    try { Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING); }
                    catch(AtomicMoveNotSupportedException e){Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING);}
                } finally {Files.deleteIfExists(temp);}
            }
            message(I18n.get(load?"replaydesk.loaded":"replaydesk.saved"));
        } catch(Exception e){
            com.mojang.logging.LogUtils.getLogger().warn("Replay Desk project operation failed",e);
            message(I18n.get("replaydesk.ioerror"));
        }
    }
    @Override public void draw(GuiRenderer g,ReadableDimension size,RenderInfo info) {
        super.draw(g,size,info);
        if(info.getLayer()!=0)return;
        g.drawString(5,3,0xffefdfc0,I18n.get("replaydesk.inspector"));
        var cam=desk.handler.getCameraEntity();
        String text=System.currentTimeMillis()<statusUntil?status:
                desk.mode==EditingDesk.Mode.FOV ? I18n.get("replaydesk.fov")+" "+Math.round(desk.fov)+"°" :
                desk.mode==EditingDesk.Mode.ROLL && cam!=null ? I18n.get("replaydesk.roll")+" "+Math.round(cam.roll)+"°" :
                I18n.get("replaydesk."+desk.mode.key);
        if (desk.ruler.adjustingSource() || desk.mode == EditingDesk.Mode.TIME) {
            int actual = desk.handler.getReplaySender().currentTimeStamp();
            int source = desk.ruler.sourceTime(actual);
            if (desk.ruler.adjustingSource() || System.currentTimeMillis() >= statusUntil) {
                text = I18n.get("replaydesk.source") + " " + ShotRuler.clock(source, true) + (source/10)%10 + source%10;
            }
        }
        g.drawString(5,size.getHeight()-12,0xffecd193,text);
    }
}
