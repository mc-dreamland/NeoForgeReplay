package studio.replaydesk;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent;
import studio.replaydesk.mixin.ViewBlit;

public final class WorldView {
    // The completed world can have valid sky RGB even where its alpha is zero.
    private static final RenderPipeline WORLD_VIEW = RenderPipeline.builder(RenderPipelines.GUI_TEXTURED_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath("replaydesk", "pipeline/world_view"))
            .withFragmentShader(Identifier.fromNamespaceAndPath("replaydesk", "core/world_view"))
            .withoutBlend()
            .build();

    static void registerPipeline(RegisterRenderPipelinesEvent event) {
        event.registerPipeline(WORLD_VIEW);
    }

    // Only the world pass sees the pane dimensions. Menus and export keep their own targets.
    private static final ThreadLocal<TextureTarget> ACTIVE = new ThreadLocal<>();
    private TextureTarget target;
    private int width, height;

    public static TextureTarget active() { return ACTIVE.get(); }

    void resize(int w, int h) {
        width = w;
        height = h;
    }

    public boolean begin() {
        if (width < 2 || height < 2 || active() != null) return false;
        if (target == null) target = new TextureTarget("Replay Desk world", width, height, true);
        else if (target.width != width || target.height != height) target.resize(width, height);
        RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(
                target.getColorTexture(), 0xff161a1e, target.getDepthTexture(), 1.0);
        ACTIVE.set(target);
        return true;
    }

    public void end() { ACTIVE.remove(); }

    void present(GuiGraphics graphics, int x, int y, int w, int h) {
        if (target == null) return;
        ((ViewBlit)graphics).replaydesk$present(WORLD_VIEW, target.getColorTextureView(),
                RenderSystem.getSamplerCache().getClampToEdge(com.mojang.blaze3d.textures.FilterMode.LINEAR),
                x, y, x+w, y+h, 0, 1, 1, 0, -1);
    }

    void close() {
        if (target != null) target.destroyBuffers();
        target = null;
    }
}
