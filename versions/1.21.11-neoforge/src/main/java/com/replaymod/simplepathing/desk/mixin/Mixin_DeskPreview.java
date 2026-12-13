package com.replaymod.simplepathing.desk.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.replaymod.simplepathing.desk.EditingDesk;
import com.replaymod.simplepathing.desk.PreviewViewport;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Has the game appear in the preview of the {@link EditingDesk} rather than all over the window, see
 * {@link PreviewViewport}.
 * <p>
 * This is about the frames the game presents only. Videos are rendered by calling for the world directly.
 */
@Mixin(GameRenderer.class)
public abstract class Mixin_DeskPreview {
    @Inject(method = "render", at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/render/GameRenderer;renderWorld(Lnet/minecraft/client/render/RenderTickCounter;)V"
    ))
    private void replayMod_beginWorldPreview(CallbackInfo ci) {
        EditingDesk.beginWorldPreview();
    }

    // Not until entity outlines and post effects have been added to the world, which is right before the fog moves on
    @Inject(method = "render", at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/render/fog/FogRenderer;rotate()V"
    ))
    private void replayMod_endWorldPreview(CallbackInfo ci) {
        PreviewViewport.endWorld();
    }

    @WrapOperation(method = "render", at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/hud/InGameHud;render(Lnet/minecraft/client/gui/DrawContext;Lnet/minecraft/client/render/RenderTickCounter;)V"
    ))
    private void replayMod_previewHud(
            InGameHud hud, DrawContext context, RenderTickCounter tickCounter, Operation<Void> original
    ) {
        EditingDesk.beginHudPreview(context);
        try {
            original.call(hud, context, tickCounter);
        } finally {
            // By now ended already if the replay overlay, which is drawn as part of the hud but is not to be
            // confined to the preview it surrounds, has been drawn
            PreviewViewport.endHud(context);
        }
    }
}
