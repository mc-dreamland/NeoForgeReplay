package studio.replaydesk.mixin;

import com.replaymod.core.KeyBindingRegistry;
import com.replaymod.simplepathing.ReplayModSimplePathing;
import com.replaymod.simplepathing.gui.GuiPathing;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import studio.replaydesk.DeskAccess;

@Mixin(value = ReplayModSimplePathing.class, remap = false)
abstract class LiveKeyMixin {
    @Shadow public abstract GuiPathing getGuiPathing();
    @Inject(method = "registerKeyBindings", at = @At("RETURN"))
    private void replaydesk$register(KeyBindingRegistry registry, CallbackInfo ci) {
        registry.registerKeyBinding("replaymod.input.replaydesk_mark", 75, () -> {
            GuiPathing path = getGuiPathing();
            if (path != null) ((DeskAccess)path).replaydesk$getDesk().markLive();
        }, true);
    }
}
