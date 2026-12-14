package com.replaymod.compat.tacz.mixin;

import com.replaymod.compat.tacz.VideoClock;
import net.minecraft.client.render.item.HeldItemRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Has what TACZ adds to the renderer of the item in hand go by {@link VideoClock}, which is for how long it keeps
 * showing the item that is being put away. The game itself does not ask for the time in there.
 */
// Applied after TACZ has added its part
@Mixin(value = HeldItemRenderer.class, priority = 1500)
public abstract class Mixin_VideoTime_HeldItem {
    // Named one by one, as what another mod has added is left out of a match of all methods
    @Redirect(
            method = {"keep", "beginSwitch", "getCurrentItem"},
            at = @At(value = "INVOKE", target = "Ljava/lang/System;currentTimeMillis()J"),
            require = 0, expect = 0, remap = false
    )
    private static long replayMod$videoTimeMillis() {
        return VideoClock.currentTimeMillis();
    }
}
