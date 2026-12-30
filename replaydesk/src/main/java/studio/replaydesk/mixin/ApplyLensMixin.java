package studio.replaydesk.mixin;
import com.replaymod.replay.ReplayHandler;
import com.replaymod.replaystudio.pathing.impl.TimelineImpl;
import com.replaymod.replaystudio.pathing.path.Timeline;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import studio.replaydesk.LensKeys;

@Mixin(value=TimelineImpl.class,remap=false)
abstract class ApplyLensMixin {
    @Inject(method="applyToGame(JLjava/lang/Object;)V",at=@At("RETURN"))
    private void replaydesk$lens(long time,Object game,CallbackInfo callback) {
        if(game instanceof ReplayHandler handler) LensKeys.applyLens((Timeline)(Object)this,time,handler);
    }
}
