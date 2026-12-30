package studio.replaydesk.mixin;

import org.spongepowered.asm.mixin.Mixin;
import net.minecraft.client.input.KeyEvent;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import studio.replaydesk.EditingDesk;

@Mixin(targets = "com.replaymod.lib.de.johni0702.minecraft.gui.container.AbstractGuiOverlay$UserInputGuiScreen", remap = false)
abstract class ScreenMixin implements studio.replaydesk.DeskScreen {
    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true)
    private void replaydesk$escape(KeyEvent event, CallbackInfoReturnable<Boolean> ci) {
        if (event.key() != GLFW.GLFW_KEY_ESCAPE) return;
        var desk = EditingDesk.current();
        if (desk != null && desk.openMenu()) ci.setReturnValue(true);
    }
}
