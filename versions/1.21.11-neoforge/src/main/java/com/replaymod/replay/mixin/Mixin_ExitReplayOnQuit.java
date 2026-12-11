package com.replaymod.replay.mixin;

import com.replaymod.replay.production.ProductionReplaySessionController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.session.report.AbuseReportContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Lets the "disconnect" button of HeyPixel's pause menu leave a replay, see
 * {@link ProductionReplaySessionController#exitReplayOnQuit}. Every pause menu passes its quit through here first.
 */
@Mixin(AbuseReportContext.class)
public abstract class Mixin_ExitReplayOnQuit {
    @Inject(method = "tryShowDraftScreen", at = @At("HEAD"), cancellable = true)
    private void replaymod$exitReplayOnQuit(MinecraftClient client, Screen screen, Runnable callback, boolean quit,
                                            CallbackInfo ci) {
        if (quit && ProductionReplaySessionController.getInstance().exitReplayOnQuit()) {
            ci.cancel();
        }
    }
}
