package com.replaymod.replay.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.replaymod.replay.production.ProductionReplaySessionController;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Lets the "return to lobby" button of HeyPixel's pause menu leave a replay, see
 * {@link ProductionReplaySessionController#exitReplayOnLobbyCommand}.
 * <p>
 * NoLoadingScreen wraps this method as well, to reject commands while it considers the world to be loading, which it
 * does for as long as a replay is open. Method wrappers nest in order of mixin priority with the highest outermost, so
 * this one has to rank above the default for the command to get here at all.
 */
@Mixin(value = ClientPlayNetworkHandler.class, priority = 2000)
public abstract class Mixin_ExitReplayOnLobbyCommand {
    @WrapMethod(method = "sendChatCommand")
    private void replaymod$exitReplayOnLobbyCommand(String command, Operation<Void> original) {
        if (!ProductionReplaySessionController.getInstance().exitReplayOnLobbyCommand(command)) {
            original.call(command);
        }
    }
}
