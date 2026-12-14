package com.replaymod.compat.tacz.mixin;

import com.replaymod.compat.tacz.VideoClock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Has TACZ go by {@link VideoClock}. That is every class of it which asks for the time, as they pass what they read on
 * to each other. What TACZ adds to the game's own classes is seen to by {@link Mixin_VideoTime_HeldItem}.
 */
@Pseudo
@Mixin(targets = {
        "com.tacz.guns.api.client.animation.ObjectAnimationRunner",
        "com.tacz.guns.api.client.animation.statemachine.AnimationStateMachine",
        "com.tacz.guns.client.animation.screen.RefitTransform",
        "com.tacz.guns.client.animation.statemachine.GunAnimationStateContext",
        "com.tacz.guns.client.event.CameraSetupEvent",
        "com.tacz.guns.client.event.ClientHitMark",
        "com.tacz.guns.client.event.FirstPersonRenderGunEvent",
        "com.tacz.guns.client.event.RenderCrosshairEvent",
        "com.tacz.guns.client.gameplay.LocalPlayerAim",
        "com.tacz.guns.client.gameplay.LocalPlayerDataHolder",
        "com.tacz.guns.client.gameplay.LocalPlayerDraw",
        "com.tacz.guns.client.gameplay.LocalPlayerReload",
        "com.tacz.guns.client.gameplay.LocalPlayerShoot",
        "com.tacz.guns.client.gui.GunRefitScreen",
        "com.tacz.guns.client.gui.GunSmithTableScreen",
        "com.tacz.guns.client.gui.overlay.GunHudOverlay",
        "com.tacz.guns.client.gui.overlay.KillAmountOverlay",
        "com.tacz.guns.client.gui.toast.GunLevelUpToast",
        "com.tacz.guns.client.model.functional.MuzzleFlashRender",
        "com.tacz.guns.client.model.functional.ShellRender",
        "com.tacz.guns.client.network.ClientPacketHandlers",
        "com.tacz.guns.client.paper.PaperClientBallistics",
        "com.tacz.guns.client.paper.PaperClientGameplay",
        "com.tacz.guns.client.paper.PaperClientGameplay$PendingRefitOpen",
        "com.tacz.guns.client.paper.PaperInventoryMenus",
        "com.tacz.guns.client.paper.PaperInventoryMenus$PendingOpen",
        "com.tacz.guns.client.paper.PaperMenuController",
        "com.tacz.guns.client.paper.PaperShotPresentation",
        "com.tacz.guns.client.renderer.item.AnimateGeoItemRenderer",
        "com.tacz.guns.client.renderer.item.GunItemRendererWrapper",
        "com.tacz.guns.client.renderer.other.GunHurtBobTweak",
        "com.tacz.guns.entity.EntityKineticBullet",
        "com.tacz.guns.entity.shooter.LivingEntityAim",
        "com.tacz.guns.entity.shooter.LivingEntityBolt",
        "com.tacz.guns.entity.shooter.LivingEntityDrawGun",
        "com.tacz.guns.entity.shooter.LivingEntityMelee",
        "com.tacz.guns.entity.shooter.LivingEntityReload",
        "com.tacz.guns.entity.shooter.LivingEntityShoot",
        "com.tacz.guns.entity.shooter.ShooterDataHolder",
        "com.tacz.guns.item.ModernKineticGunItem",
        "com.tacz.guns.item.ModernKineticGunScriptAPI",
        "com.tacz.guns.network.message.ClientMessageSyncBaseTimestamp",
        "com.tacz.guns.util.CycleTaskHelper$CycleTaskTicker",
        "com.tacz.guns.util.RenderDistance",
}, remap = false)
public abstract class Mixin_VideoTime {
    @Redirect(method = "*", at = @At(value = "INVOKE", target = "Ljava/lang/System;nanoTime()J"), require = 0, expect = 0)
    private static long replayMod$videoNanoTime() {
        return VideoClock.nanoTime();
    }

    @Redirect(method = "*", at = @At(value = "INVOKE", target = "Ljava/lang/System;currentTimeMillis()J"), require = 0, expect = 0)
    private static long replayMod$videoTimeMillis() {
        return VideoClock.currentTimeMillis();
    }
}
