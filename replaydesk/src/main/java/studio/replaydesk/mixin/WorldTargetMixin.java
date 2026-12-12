package studio.replaydesk.mixin;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import studio.replaydesk.WorldView;

@Mixin(Minecraft.class)
abstract class WorldTargetMixin {
    @Inject(method = "getMainRenderTarget", at = @At("HEAD"), cancellable = true)
    private void replaydesk$world(CallbackInfoReturnable<RenderTarget> ci) {
        var view = WorldView.active();
        if (view != null) ci.setReturnValue(view);
    }
}
