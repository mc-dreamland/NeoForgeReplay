package studio.replaydesk;

import net.neoforged.fml.common.Mod;

@Mod("replaydesk")
public final class ReplayDesk {
    public ReplayDesk(net.neoforged.bus.api.IEventBus modBus) {
        modBus.addListener(WorldView::registerPipeline);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(this::cameraFov);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(this::frame);
    }

    private void frame(net.neoforged.neoforge.client.event.RenderFrameEvent.Pre event) {
        var desk = EditingDesk.current();
        if (desk != null) desk.beforeFrame();
    }

    private void cameraFov(net.neoforged.neoforge.client.event.ViewportEvent.ComputeFov event) {
        if (!event.usedConfiguredFov()) return;
        var replay = com.replaymod.replay.ReplayModReplay.instance;
        var pathing = com.replaymod.simplepathing.ReplayModSimplePathing.instance;
        if (replay == null || replay.getReplayHandler() == null || pathing == null || pathing.getGuiPathing() == null) return;
        var desk = ((DeskAccess) pathing.getGuiPathing()).replaydesk$getDesk();
        if (desk != null && desk.handler == replay.getReplayHandler())
            event.setFOV(event.getFOV() * desk.fov / net.minecraft.client.Minecraft.getInstance().options.fov().get());
    }
}
