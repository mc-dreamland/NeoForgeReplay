package studio.replaydesk.mixin;

import com.replaymod.simplepathing.gui.GuiPathing;
import com.replaymod.simplepathing.SPTimeline;
import com.replaymod.core.utils.Result;
import com.replaymod.replaystudio.pathing.path.Timeline;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import studio.replaydesk.EditingDesk;

@Mixin(value = GuiPathing.class, remap = false)
abstract class PathingMixin implements studio.replaydesk.DeskAccess {
    @org.spongepowered.asm.mixin.Shadow
    private String[] validatePathsForPlayback(SPTimeline model, boolean ignoreTime) {
        throw new AssertionError();
    }

    @Inject(method = "preparePathsForPlayback", at = @At("HEAD"), cancellable = true)
    private void replaydesk$prepare(boolean ignoreTime, CallbackInfoReturnable<Result<Timeline, String[]>> ci) {
        if (replaydesk$desk == null) return;
        try {
            SPTimeline copy = replaydesk$desk.playbackCopy();
            if (copy == null) return;
            String[] errors = validatePathsForPlayback(copy, ignoreTime);
            ci.setReturnValue(errors == null ? Result.ok(copy.getTimeline()) : Result.err(errors));
        } catch (Exception ex) {
            com.mojang.logging.LogUtils.getLogger().error("Replay Desk could not prepare the timeline", ex);
            ci.setReturnValue(Result.err(new String[]{"replaydesk.prepare_failed"}));
        }
    }
    @org.spongepowered.asm.mixin.Shadow @org.spongepowered.asm.mixin.Final private com.replaymod.pathing.player.RealtimeTimelinePlayer player;
    @org.spongepowered.asm.mixin.Unique private EditingDesk replaydesk$desk;
    public EditingDesk replaydesk$getDesk() { return replaydesk$desk; }
    public com.replaymod.pathing.player.RealtimeTimelinePlayer replaydesk$getPlayer() { return player; }
    @Inject(method = "<init>", at = @At("RETURN"), remap = false)
    private void replaydesk$attach(com.replaymod.core.ReplayMod core, com.replaymod.simplepathing.ReplayModSimplePathing mod,
                                  com.replaymod.replay.ReplayHandler handler, CallbackInfo callback) {
        replaydesk$desk = new EditingDesk((GuiPathing)(Object)this, handler);
    }
}
