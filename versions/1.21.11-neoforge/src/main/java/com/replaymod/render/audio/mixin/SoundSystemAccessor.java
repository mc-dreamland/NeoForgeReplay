package com.replaymod.render.audio.mixin;

import net.minecraft.client.sound.Channel;
import net.minecraft.client.sound.SoundEngine;
import net.minecraft.client.sound.SoundExecutor;
import net.minecraft.client.sound.SoundListener;
import net.minecraft.client.sound.SoundSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(SoundSystem.class)
public interface SoundSystemAccessor {
    @Accessor
    boolean isStarted();

    @Accessor
    SoundEngine getSoundEngine();

    @Accessor
    SoundListener getListener();

    @Accessor
    SoundExecutor getTaskQueue();

    @Accessor
    Channel getChannel();
}
