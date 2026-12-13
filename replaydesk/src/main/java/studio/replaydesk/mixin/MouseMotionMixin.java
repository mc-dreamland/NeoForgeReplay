package studio.replaydesk.mixin;

import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import studio.replaydesk.EditingDesk;

@Mixin(MouseHandler.class)
abstract class MouseMotionMixin {
    @Inject(method = "onMove", at = @At("HEAD"))
    private void replaydesk$motion(long window, double x, double y, CallbackInfo ci) {
        var desk = EditingDesk.current();
        if (desk != null) desk.motion(window, x, y);
    }

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void replaydesk$scroll(long window, double horizontal, double vertical, CallbackInfo ci) {
        var desk = EditingDesk.current();
        if (desk != null && desk.scroll(window, vertical)) ci.cancel();
    }
}
