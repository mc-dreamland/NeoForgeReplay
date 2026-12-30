package studio.replaydesk;

import com.replaymod.lib.de.johni0702.minecraft.gui.*;
import com.replaymod.lib.de.johni0702.minecraft.gui.container.GuiPanel;
import com.replaymod.lib.de.johni0702.minecraft.gui.function.*;
import com.replaymod.lib.de.johni0702.minecraft.gui.utils.lwjgl.*;
import net.minecraft.world.phys.*;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

final class PreviewPane extends GuiPanel implements Draggable, Scrollable {
    private final EditingDesk desk;
    final WorldView world = new WorldView();
    private int left, top, width, height;
    private int gesture = -1;
    private double lastX, lastY;
    private double guiOriginX, guiOriginY;
    private boolean nativeMotion;
    private boolean dragging;
    private double flightSpeed = 1.0;
    private long moveTime;

    PreviewPane(EditingDesk desk) { this.desk = desk; }

    private int dragThreshold() { return gesture == 0 ? 3 : 5; }

    @Override public void draw(GuiRenderer g, ReadableDimension size, RenderInfo info) {
        super.draw(g, size, info);
        if (info.getLayer() != 0) return;
        var mc = getMinecraft();
        int w = size.getWidth(), h = size.getHeight();
        int scale = mc.getWindow().getGuiScale();
        left = 2;
        top = 2;
        width = Math.max(1, w - 4);
        height = Math.max(1, h - 4);
        world.resize(width * scale, height * scale);
        g.drawRect(0, 0, w, h, 0xff14181b);
        world.present(g.getContext(), g.getOpenGlOffset().getX()+left, g.getOpenGlOffset().getY()+top, width, height);
        if (!desk.hasInput() || !mc.isWindowActive()) release();
    }

    void closeFrame() {
        release();
        world.close();
    }

    private Point local(ReadablePoint p) {
        Point pt = new Point(p);
        getContainer().convertFor(this, pt);
        return pt;
    }

    private boolean inside(Point p) {
        return p.getX() >= left && p.getX() < left+width && p.getY() >= top && p.getY() < top+height;
    }

    @Override public boolean mouseClick(Click click) {
        var p = local(click);
        if (!inside(p) || !desk.editable() || gesture >= 0) return false;
        if (click.button == 1) { pickSubject(p); return true; }
        if (click.button != 0 && click.button != 2) return false;
        gesture = click.button;
        var mc = getMinecraft();
        lastX = mc.mouseHandler.xpos();
        lastY = mc.mouseHandler.ypos();
        int scale = mc.getWindow().getGuiScale();
        guiOriginX = lastX - click.x * scale;
        guiOriginY = lastY - click.y * scale;
        return true;
    }

    void motion(double x, double y) {
        if (gesture < 0 || !desk.hasInput() || !getMinecraft().isWindowActive()) return;
        // Keep the whole drag in the window coordinate system, including the first sample.
        nativeMotion = true;
        drag(x, y);
    }

    private void drag(double x, double y) {
        if (!dragging) {
            if (Math.hypot(x-lastX, y-lastY) < dragThreshold()) return;
            dragging = true;
            if (!desk.handler.isCameraView()) desk.handler.spectateCamera();
        }
        var camera = desk.handler.getCameraEntity();
        if (camera == null) return;
        double dx = x-lastX, dy = y-lastY;
        lastX = x;
        lastY = y;
        if (gesture == 0) {
            // Map the game's sensitivity slider to 0.15–0.45 degrees per pixel.
            double gain = 0.15 + 0.30 * getMinecraft().options.sensitivity().get();
            camera.setCameraRotation((float)(camera.getYRot()+dx*gain),
                    Math.clamp((float)(camera.getXRot()+dy*gain), -90, 90), camera.roll);
        } else {
            Vec3 d = direction(-dx*0.015, dy*0.015, 0);
            camera.moveCamera(d.x, d.y, d.z);
        }
    }

    void moveKeys() {
        long time = System.nanoTime();
        double dt = Math.clamp((time - moveTime) * 1e-9, 0, 0.06);
        moveTime = time;
        var mc = getMinecraft();
        if (!desk.hasInput() || !mc.isWindowActive()) { release(); return; }
        long window = mc.getWindow().handle();
        if (gesture >= 0 && GLFW.glfwGetMouseButton(window, gesture) != GLFW.GLFW_PRESS) release();
        if (desk.ruler.dragging()) return;
        int x = key(window, GLFW.GLFW_KEY_D) - key(window, GLFW.GLFW_KEY_A);
        int y = key(window, GLFW.GLFW_KEY_SPACE) - key(window, GLFW.GLFW_KEY_LEFT_SHIFT);
        int z = key(window, GLFW.GLFW_KEY_S) - key(window, GLFW.GLFW_KEY_W);
        fly(x, y, z, dt * flightSpeed * (key(window, GLFW.GLFW_KEY_LEFT_CONTROL) == 1 ? 24 : 7));
    }

    private static int key(long window, int key) {
        return GLFW.glfwGetKey(window, key) == GLFW.GLFW_PRESS ? 1 : 0;
    }

    void fly(int x, int y, int z, double distance) {
        if (x == 0 && y == 0 && z == 0) return;
        var camera = desk.handler.getCameraEntity();
        if (camera == null) return;
        if (!desk.handler.isCameraView()) desk.handler.spectateCamera();
        Vec3 d = direction(x, 0, z).add(0, y, 0).normalize().scale(distance);
        camera.moveCamera(d.x, d.y, d.z);
    }

    private Vec3 direction(double x,double y,double z) {
        var camera=getMinecraft().gameRenderer.getMainCamera();
        return new Vec3(new Vector3f((float)x,(float)y,(float)z).rotate(camera.rotation()));
    }
    private void pickSubject(Point p) {
        var mc=getMinecraft();
        var eye=mc.gameRenderer.getMainCamera().position();
        double tan=Math.tan(Math.toRadians(desk.fov)/2);
        var ray=direction((2.0*(p.getX()-left)/width-1)*tan*width/height,
                (1-2.0*(p.getY()-top)/height)*tan,-1).normalize();
        Vec3 end=eye.add(ray.scale(150));
        var source=desk.handler.getCameraEntity();
        if(source==null)return;
        var block=mc.level.clip(new net.minecraft.world.level.ClipContext(eye,end,
                net.minecraft.world.level.ClipContext.Block.OUTLINE,net.minecraft.world.level.ClipContext.Fluid.NONE,source));
        if(block.getType()!=HitResult.Type.MISS)end=block.getLocation();
        net.minecraft.world.entity.Entity closest=null;
        double nearest=Double.MAX_VALUE;
        for(var entity: mc.level.getEntities(source,new AABB(eye,end).inflate(1),e->!e.isRemoved()&&e.isPickable())){
            var hit=entity.getBoundingBox().inflate(entity.getPickRadius()).clip(eye,end);
            if(hit.isPresent() && eye.distanceToSqr(hit.get())<nearest) {
                nearest=eye.distanceToSqr(hit.get());closest=entity;
            }
        }
        if(closest!=null && source.canSpectate(closest))desk.handler.spectateEntity(closest);
        else desk.handler.spectateCamera();
    }
    @Override public boolean mouseDrag(Click c) {
        if (gesture != c.button || gesture < 0 || !desk.editable()) return false;
        // Minecraft can also dispatch the same movement as a rounded GUI event.
        if (!nativeMotion) {
            int scale = getMinecraft().getWindow().getGuiScale();
            drag(guiOriginX + c.x * scale, guiOriginY + c.y * scale);
        }
        return true;
    }

    @Override public boolean mouseRelease(Click c) {
        if (c.button != gesture || gesture < 0) return false;
        release();
        return true;
    }

    void release() {
        gesture = -1;
        dragging = false;
        nativeMotion = false;
    }
    @Override public boolean scroll(ReadablePoint pt,int delta) {
        return inside(local(pt)) && changeSpeed(delta / 120.0);
    }

    boolean changeSpeed(double steps) {
        if (!desk.editable() || !Double.isFinite(steps) || steps == 0) return false;
        flightSpeed = Math.clamp(flightSpeed * Math.pow(1.25, steps), 0.1, 8.0);
        String value = String.format(java.util.Locale.ROOT, "%.2f", flightSpeed);
        desk.inspector.message(net.minecraft.client.resources.language.I18n.get("replaydesk.flight", value));
        return true;
    }
}
