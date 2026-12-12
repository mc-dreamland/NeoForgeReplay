package studio.replaydesk.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.TracyFrameCapture;
import com.mojang.blaze3d.platform.Window;
import com.replaymod.replay.ReplayHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import studio.replaydesk.EditingDesk;

@Mixin(value = ReplayHandler.class, remap = false)
abstract class DeskSeekMixin {
    // Replay normally swaps in a progress screen for a rewind or a jump of at least 5s.
    @WrapOperation(method = "doJump", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/platform/Window;updateDisplay(Lcom/mojang/blaze3d/TracyFrameCapture;)V"))
    private void replaydesk$keepLastFrame(Window window, TracyFrameCapture capture, Operation<Void> original) {
        var desk = EditingDesk.current();
        if (desk == null || !desk.jumping((ReplayHandler)(Object)this)) original.call(window, capture);
    }
}
