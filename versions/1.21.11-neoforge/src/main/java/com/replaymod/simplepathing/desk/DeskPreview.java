package com.replaymod.simplepathing.desk;

import com.replaymod.replay.camera.CameraEntity;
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
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

import java.util.Optional;

/**
 * The part of the desk through which the game is seen, and the camera handled with the mouse:
 * <ul>
 *     <li>Dragging with the left button looks around, with the middle one moves sideways and up and down.</li>
 *     <li>The right button follows the entity under the pointer, or stops following if there is none.</li>
 *     <li>The wheel changes how fast the movement keys fly the camera, see {@link DeskCameraController}.</li>
 * </ul>
 * It draws nothing itself, the game is put where it is by a {@link PreviewViewport}.
 */
final class DeskPreview extends AbstractGuiElement<DeskPreview> implements Draggable, Scrollable {
    private static final int LOOK_BUTTON = 0;
    private static final int FOLLOW_BUTTON = 1;
    private static final int MOVE_BUTTON = 2;
    /** How far the pointer has to get, in window pixels, for a press to no longer be just a click. */
    private static final int LOOK_THRESHOLD = 3;
    private static final int MOVE_THRESHOLD = 5;
    /** In blocks per window pixel. */
    private static final double MOVE_GAIN = 0.015;
    /** How far out, in blocks, an entity can be picked to follow. */
    private static final double FOLLOW_RANGE = 150;

    private final MinecraftClient mc = MinecraftClient.getInstance();
    private final EditingDesk desk;
    final PreviewViewport viewport = new PreviewViewport();

    private int button = -1;
    private boolean dragging;
    /** In window pixels, of which the gui only gets told whole scaled ones. */
    private double lastX, lastY;

    DeskPreview(EditingDesk desk) {
        this.desk = desk;
    }

    @Override
    protected DeskPreview getThis() {
        return this;
    }

    @Override
    protected ReadableDimension calcMinSize() {
        return new Dimension(0, 0);
    }

    @Override
    public void draw(GuiRenderer renderer, ReadableDimension size, RenderInfo renderInfo) {
        super.draw(renderer, size, renderInfo);
        if (renderInfo.getLayer() != 0) {
            return;
        }
        // Takes effect with the next frame, this one has been rendered already
        ReadablePoint position = renderer.getOpenGlOffset();
        viewport.setArea(position.getX(), position.getY(), size.getWidth(), size.getHeight());

        // The release of a button may go to another screen or window
        if (button >= 0 && (!desk.hasInput() || !mc.isWindowFocused()
                || GLFW.glfwGetMouseButton(mc.getWindow().getHandle(), button) != GLFW.GLFW_PRESS)) {
            cancelDrag();
        }
    }

    void cancelDrag() {
        button = -1;
        dragging = false;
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

    @Override
    public boolean mouseClick(Click click) {
        Point point = toLocal(click);
        if (!contains(point) || !desk.isEditable() || button >= 0) {
            return false;
        }
        if (click.button == FOLLOW_BUTTON) {
            follow(point);
            return true;
        }
        if (click.button != LOOK_BUTTON && click.button != MOVE_BUTTON) {
            return false;
        }
        button = click.button;
        lastX = mc.mouse.getX();
        lastY = mc.mouse.getY();
        return true;
    }

    @Override
    public boolean mouseDrag(Click click) {
        if (click.button != button || button < 0 || !desk.isEditable()) {
            return false;
        }
        double x = mc.mouse.getX();
        double y = mc.mouse.getY();
        if (!dragging) {
            if (Math.hypot(x - lastX, y - lastY) < (button == LOOK_BUTTON ? LOOK_THRESHOLD : MOVE_THRESHOLD)) {
                return true;
            }
            dragging = true;
            if (!desk.handler.isCameraView()) {
                desk.handler.spectateCamera();
            }
        }
        double dx = x - lastX;
        double dy = y - lastY;
        lastX = x;
        lastY = y;

        CameraEntity camera = desk.handler.getCameraEntity();
        if (camera == null) {
            return true;
        }
        if (button == LOOK_BUTTON) {
            // Between 0.15 and 0.45 degrees per pixel, going by the game's sensitivity slider
            double gain = 0.15 + 0.30 * mc.options.getMouseSensitivity().getValue();
            float pitch = (float) Math.max(-90, Math.min(90, camera.getPitch() + dy * gain));
            camera.setCameraRotation((float) (camera.getYaw() + dx * gain), pitch, camera.roll);
        } else {
            // As though the scene itself were being dragged
            Vec3d movement = toWorld(-dx * MOVE_GAIN, dy * MOVE_GAIN, 0);
            camera.moveCamera(movement.x, movement.y, movement.z);
        }
        return true;
    }

    @Override
    public boolean mouseRelease(Click click) {
        if (click.button != button || button < 0) {
            return false;
        }
        cancelDrag();
        return true;
    }

    @Override
    public boolean scroll(ReadablePoint mousePosition, int dWheel) {
        if (!contains(toLocal(mousePosition)) || !desk.isEditable() || dWheel == 0) {
            return false;
        }
        desk.changeFlightSpeed(dWheel / 120.0);
        return true;
    }

    /** Has the camera follow whichever entity is seen at the given point, or none if there is none. */
    private void follow(ReadablePoint point) {
        CameraEntity cameraEntity = desk.handler.getCameraEntity();
        ReadableDimension size = getLastSize();
        if (cameraEntity == null || mc.world == null) {
            return;
        }

        double tan = Math.tan(Math.toRadians(desk.getFov()) / 2);
        double viewX = (2.0 * point.getX() / size.getWidth() - 1) * tan * size.getWidth() / size.getHeight();
        double viewY = (1 - 2.0 * point.getY() / size.getHeight()) * tan;
        // The roll is applied to the view on top of where the camera looks, so undone ahead of it
        double roll = Math.toRadians(cameraEntity.roll);
        Vec3d direction = toWorld(
                viewX * Math.cos(roll) + viewY * Math.sin(roll),
                viewY * Math.cos(roll) - viewX * Math.sin(roll),
                -1
        ).normalize();

        Vec3d eye = mc.gameRenderer.getCamera().getCameraPos();
        Vec3d end = eye.add(direction.multiply(FOLLOW_RANGE));
        HitResult block = mc.world.raycast(new RaycastContext(
                eye, end, RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, cameraEntity));
        if (block.getType() != HitResult.Type.MISS) {
            end = block.getPos();
        }

        Entity closest = null;
        double closestDistance = Double.MAX_VALUE;
        Box reach = new Box(eye, end).expand(1);
        for (Entity entity : mc.world.getOtherEntities(cameraEntity, reach, it -> !it.isRemoved() && it.canHit())) {
            Optional<Vec3d> hit = entity.getBoundingBox().expand(entity.getTargetingMargin()).raycast(eye, end);
            if (hit.isPresent() && eye.squaredDistanceTo(hit.get()) < closestDistance) {
                closestDistance = eye.squaredDistanceTo(hit.get());
                closest = entity;
            }
        }
        if (closest != null && cameraEntity.canSpectate(closest)) {
            desk.handler.spectateEntity(closest);
        } else {
            desk.handler.spectateCamera();
        }
    }

    /** @return the given offset from the camera, with x to its right, y up and z behind it, in world coordinates */
    private Vec3d toWorld(double x, double y, double z) {
        Camera camera = mc.gameRenderer.getCamera();
        return new Vec3d(new Vector3f((float) x, (float) y, (float) z).rotate(camera.getRotation()));
    }
}
