package studio.replaydesk.mixin;
import com.replaymod.simplepathing.SPTimeline;
import com.replaymod.replaystudio.pathing.path.Timeline;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import studio.replaydesk.LensKeys;

@Mixin(value=SPTimeline.class,remap=false)
abstract class LensRegistryMixin {
    @Inject(method="createTimelineStatic",at=@At("RETURN"))
    private static void replaydesk$properties(CallbackInfoReturnable<Timeline> callback) {
        callback.getReturnValue().registerProperty(LensKeys.ROLL);
        callback.getReturnValue().registerProperty(LensKeys.FOV);
    }
}
