package studio.replaydesk.mixin;

import com.replaymod.replay.ReplayHandler;
import com.replaymod.simplepathing.ReplayModSimplePathing;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import studio.replaydesk.DeskAccess;

@Mixin(value = ReplayHandler.class, remap = false)
abstract class CloseDeskMixin {
    @Inject(method = "endReplay", at = @At("HEAD"))
    private void replaydesk$close(CallbackInfo info) {
        var path = ReplayModSimplePathing.instance.getGuiPathing();
        if (path != null) {
            var desk = ((DeskAccess)path).replaydesk$getDesk();
            if (desk != null) desk.closePreview((ReplayHandler)(Object)this);
        }
    }
}
