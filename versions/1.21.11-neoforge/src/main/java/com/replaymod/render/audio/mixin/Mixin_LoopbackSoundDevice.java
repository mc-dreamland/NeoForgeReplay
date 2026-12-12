package com.replaymod.render.audio.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.replaymod.render.audio.LoopbackAudioDevice;
import net.minecraft.client.sound.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.nio.IntBuffer;

/** Starts the sound engine on a {@link LoopbackAudioDevice} while the audio of a render is being exported. */
@Mixin(SoundEngine.class)
public abstract class Mixin_LoopbackSoundDevice {
    @WrapOperation(method = "init", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/sound/SoundEngine;openDeviceOrFallback(Ljava/lang/String;)J"))
    private long replaymod$openLoopbackDevice(String deviceSpecifier, Operation<Long> original) {
        long device = LoopbackAudioDevice.openIfRequested();
        return device != 0 ? device : original.call(deviceSpecifier);
    }

    @WrapOperation(method = "init", at = @At(value = "INVOKE", target = "Lorg/lwjgl/openal/ALC10;alcCreateContext(JLjava/nio/IntBuffer;)J", remap = false))
    private long replaymod$requestRenderFormat(long device, IntBuffer attributes, Operation<Long> original) {
        return original.call(device, LoopbackAudioDevice.contextAttributes(attributes));
    }
}
