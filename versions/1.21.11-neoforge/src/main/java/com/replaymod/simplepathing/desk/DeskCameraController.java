package com.replaymod.simplepathing.desk;

import com.replaymod.replay.camera.CameraController;
import com.replaymod.replay.camera.CameraEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.math.Vec3d;
import org.joml.Vector3f;

/**
 * Flies the camera with the movement keys while the desk has the mouse.
 * <p>
 * The regular controllers go by the state of the key bindings, all of which the game releases for as long as a screen
 * is open, as is the case whenever the mouse is visible. The keys themselves are looked at instead, and whenever the
 * desk is not in charge it is left to the controller this one has taken the place of.
 */
final class DeskCameraController implements CameraController {
    /** In blocks per second. */
    private static final double SPEED = 7;
    private static final double SPRINT_SPEED = 24;
    /** In seconds, so the camera does not leap after a frame which took long. */
    private static final double MAX_STEP = 0.06;

    private final MinecraftClient mc = MinecraftClient.getInstance();
    private final EditingDesk desk;
    private final CameraEntity camera;
    private final CameraController fallback;

    DeskCameraController(EditingDesk desk, CameraEntity camera, CameraController fallback) {
        this.desk = desk;
        this.camera = camera;
        this.fallback = fallback;
    }

    @Override
    public void update(float partialTicksPassed) {
        if (!desk.hasInput() || !mc.isWindowFocused() || desk.ruler.isDragging()) {
            fallback.update(partialTicksPassed);
            return;
        }

        GameOptions options = mc.options;
        int right = held(options.rightKey) - held(options.leftKey);
        int up = held(options.jumpKey) - held(options.sneakKey);
        int back = held(options.backKey) - held(options.forwardKey);
        if (right == 0 && up == 0 && back == 0) {
            if (!desk.handler.isCameraView()) {
                fallback.update(partialTicksPassed); // keeps following the spectated entity
            }
            return;
        }
        if (!desk.handler.isCameraView()) {
            // Puts another controller in place of this one, the desk is going to notice
            desk.handler.spectateCamera();
        }

        double seconds = Math.min(partialTicksPassed / 20.0, MAX_STEP);
        double speed = desk.getFlightSpeed() * (held(options.sprintKey) == 1 ? SPRINT_SPEED : SPEED);
        // Forwards is wherever the camera looks whereas up is up
        Vector3f horizontal = new Vector3f(right, 0, back).rotate(mc.gameRenderer.getCamera().getRotation());
        Vec3d movement = new Vec3d(horizontal).add(0, up, 0).normalize().multiply(speed * seconds);
        camera.moveCamera(movement.x, movement.y, movement.z);
    }

    @Override
    public void increaseSpeed() {
        fallback.increaseSpeed();
    }

    @Override
    public void decreaseSpeed() {
        fallback.decreaseSpeed();
    }

    private int held(KeyBinding binding) {
        InputUtil.Key key = InputUtil.fromTranslationKey(binding.getBoundKeyTranslationKey());
        boolean held = key.getCategory() == InputUtil.Type.KEYSYM
                && InputUtil.isKeyPressed(mc.getWindow(), key.getCode());
        return held ? 1 : 0;
    }
}
