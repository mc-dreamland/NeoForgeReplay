package studio.replaydesk.mixin;

import com.mojang.blaze3d.platform.Window;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import studio.replaydesk.WorldView;

@Mixin(Window.class)
abstract class WorldWindowMixin {
    @Inject(method = "getWidth", at = @At("HEAD"), cancellable = true)
    private void replaydesk$width(CallbackInfoReturnable<Integer> ci) {
        var view = WorldView.active();
        if (view != null) ci.setReturnValue(view.width);
    }
    @Inject(method = "getHeight", at = @At("HEAD"), cancellable = true)
    private void replaydesk$height(CallbackInfoReturnable<Integer> ci) {
        var view = WorldView.active();
        if (view != null) ci.setReturnValue(view.height);
    }
}
