package studio.replaydesk.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.replaymod.replay.camera.CameraController;
import com.replaymod.replay.camera.CameraEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import studio.replaydesk.EditingDesk;

@Mixin(value = CameraEntity.class, remap = false)
abstract class CameraInputMixin {
    @WrapOperation(method = "update", at = @At(value = "INVOKE",
            target = "Lcom/replaymod/replay/camera/CameraController;update(F)V"))
    private void replaydesk$movement(CameraController controller, float dt, Operation<Void> original) {
        var desk = EditingDesk.current();
        if (desk == null || !desk.controlsCamera()) original.call(controller, dt);
    }
}
