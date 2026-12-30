package studio.replaydesk.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.replaymod.render.hooks.EntityRendererHandler;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import studio.replaydesk.EditingDesk;
import studio.replaydesk.WorldView;

@Mixin(GameRenderer.class)
abstract class PreviewCaptureMixin {
    @WrapMethod(method = "renderLevel")
    private void replaydesk$renderView(DeltaTracker delta, Operation<Void> original) {
        // Replay's frame capturer owns the render target while exporting.
        if (((EntityRendererHandler.IEntityRenderer)(Object)this).replayModRender_getHandler() != null) {
            original.call(delta);
            return;
        }
        EditingDesk desk = EditingDesk.current();
        WorldView view = desk == null ? null : desk.worldView();
        if (view == null || !view.begin()) {
            original.call(delta);
            return;
        }
        try {
            original.call(delta);
        } finally {
            view.end();
        }
    }
}
