package com.replaymod.render.audio.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.replaymod.render.audio.LoopbackAudioDevice;
import net.minecraft.client.sound.SoundInstance;
import net.minecraft.client.sound.SoundSystem;
import net.minecraft.sound.SoundCategory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** Keeps what the sound engine plays on a {@link LoopbackAudioDevice} down to what belongs into the exported audio. */
@Mixin(SoundSystem.class)
public abstract class Mixin_ExportedSounds {
    /**
     * A loopback device is neither the system default nor the one chosen in the options, which the sound engine
     * would take for the user having switched devices and restart itself over, cutting off every sound.
     */
    @Inject(method = "shouldReloadSounds", at = @At("HEAD"), cancellable = true)
    private void replaymod$stayOnLoopbackDevice(CallbackInfoReturnable<Boolean> cir) {
        if (LoopbackAudioDevice.isOpen()) {
            cir.setReturnValue(false);
        }
    }

    /** Clicks on the buttons of the rendering screen are not part of the replay. */
    @Inject(method = "play(Lnet/minecraft/client/sound/SoundInstance;)Lnet/minecraft/client/sound/SoundSystem$PlayResult;", at = @At("HEAD"), cancellable = true)
    private void replaymod$skipInterfaceSounds(SoundInstance sound, CallbackInfoReturnable<SoundSystem.PlayResult> cir) {
        if (LoopbackAudioDevice.isOpen() && sound.getCategory() == SoundCategory.UI) {
            cir.setReturnValue(SoundSystem.PlayResult.NOT_STARTED);
        }
    }

    /** Sounds only start once they are decoded, see {@link LoopbackAudioDevice#soundStarting}. */
    @WrapOperation(method = "play(Lnet/minecraft/client/sound/SoundInstance;)Lnet/minecraft/client/sound/SoundSystem$PlayResult;", at = @At(value = "INVOKE", target = "Ljava/util/concurrent/CompletableFuture;thenAccept(Ljava/util/function/Consumer;)Ljava/util/concurrent/CompletableFuture;", remap = false))
    private CompletableFuture<Void> replaymod$trackStartingSound(
            CompletableFuture<Object> loaded, Consumer<Object> start, Operation<CompletableFuture<Void>> original) {
        CompletableFuture<Void> started = original.call(loaded, start);
        LoopbackAudioDevice.soundStarting(started);
        return started;
    }
}
