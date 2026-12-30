package studio.replaydesk.mixin;

import com.replaymod.simplepathing.preview.PathPreviewRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import studio.replaydesk.EditingDesk;

@Mixin(value = PathPreviewRenderer.class, remap = false)
abstract class PathVisibilityMixin {
    @Inject(method = "renderCameraPath", at = @At("HEAD"), cancellable = true)
    private void replaydesk$pathVisibility(CallbackInfo ci) {
        var desk = EditingDesk.current();
        if (desk != null && !desk.showCameraPath) ci.cancel();
    }
}
