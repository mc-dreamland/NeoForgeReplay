package studio.replaydesk.mixin;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.GpuSampler;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(GuiGraphics.class)
public interface ViewBlit {
    @Invoker("submitBlit")
    void replaydesk$present(RenderPipeline pipeline, GpuTextureView image, GpuSampler sampler,
            int left, int top, int right, int bottom, float u1, float u2, float v1, float v2, int color);
}
