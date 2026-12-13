package com.replaymod.simplepathing.desk;

import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import com.replaymod.render.hooks.MinecraftClientExt;
import com.replaymod.render.mixin.MainWindowAccessor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.texture.GlTexture;
import net.minecraft.client.util.Window;
import net.neoforged.neoforge.client.blaze3d.validation.ValidationGpuTexture;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/**
 * Confines the game to a part of the window, as though that part were a window of its own.
 * <p>
 * The world is rendered into a framebuffer the size of the area, which is then copied to where the area is in the
 * window. The hud goes straight to the window as usual but is laid out for, moved to and clipped at the area. Either
 * one is made to believe the window to be the size of the area for as long as it is at work, a notion the video
 * renderer relies on as well.
 */
public final class PreviewViewport {
    /** The ones currently in effect, of which there is at most one each. */
    private static PreviewViewport boundToWorld, boundToHud;

    private final MinecraftClient mc = MinecraftClient.getInstance();
    private final Window window = mc.getWindow();
    private final MainWindowAccessor windowSize = (MainWindowAccessor) (Object) window;

    /** In scaled pixels, as the gui has it. */
    private int x, y, width, height;
    private Framebuffer framebuffer;
    /** OpenGL names of what it takes to copy that to the window. */
    private int readFramebuffer = -1, drawFramebuffer = -1;

    private int windowWidth, windowHeight;
    /** Whether the world of the frame in the making has gone to the area, for the hud to go wherever it went. */
    private boolean worldInArea;

    /** Ends what {@link #beginWorld} of whichever viewport has begun, if any. */
    public static void endWorld() {
        if (boundToWorld != null) {
            boundToWorld.unbindWorld();
        }
    }

    /**
     * Ends what {@link #beginHud} of whichever viewport has begun, if any and not ended already. That makes it safe
     * to cut the hud short of what is drawn on top of it, and still to end it for certain after it is all done.
     */
    public static void endHud(DrawContext context) {
        if (boundToHud != null) {
            boundToHud.unbindHud(context);
        }
    }

    void setArea(int x, int y, int width, int height) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
    }

    int getWidth() {
        return width;
    }

    int getHeight() {
        return height;
    }

    /** Has the world rendered into the area from here on, until {@link #endWorld}. */
    void beginWorld() {
        if (boundToWorld != null || boundToHud != null || !fitsWindow()) {
            return;
        }
        int scale = window.getScaleFactor();
        int pixelWidth = width * scale;
        int pixelHeight = height * scale;
        if (framebuffer == null) {
            framebuffer = new SimpleFramebuffer("ReplayMod desk preview", pixelWidth, pixelHeight, true);
        } else if (framebuffer.textureWidth != pixelWidth || framebuffer.textureHeight != pixelHeight) {
            framebuffer.resize(pixelWidth, pixelHeight);
        }
        RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(
                framebuffer.getColorAttachment(), 0, framebuffer.getDepthAttachment(), 1);

        shrinkWindow(pixelWidth, pixelHeight);
        MinecraftClientExt.get(mc).setFramebufferDelegate(framebuffer);
        boundToWorld = this;
    }

    private void unbindWorld() {
        boundToWorld = null;
        worldInArea = true;
        MinecraftClientExt.get(mc).setFramebufferDelegate(null);
        restoreWindow();

        // Textures have their origin at the bottom whereas the gui has its own at the top
        int scale = window.getScaleFactor();
        GpuTexture target = mc.getFramebuffer().getColorAttachment();
        copy(framebuffer.getColorAttachment(), target, x * scale, target.getHeight(0) - (y + height) * scale);
    }

    /**
     * Copies all of one texture into another one at the given position.
     * <p>
     * As of 1.21.11 the game's own {@code CommandEncoder.copyTextureToTexture} passes the size of the area on as its
     * far corner, which only comes out right when copying to the origin, so this goes to OpenGL like it does but
     * with the corners where they belong.
     */
    private void copy(GpuTexture source, GpuTexture target, int targetX, int targetY) {
        if (readFramebuffer == -1) {
            readFramebuffer = GlStateManager.glGenFramebuffers();
            drawFramebuffer = GlStateManager.glGenFramebuffers();
        }
        int width = source.getWidth(0);
        int height = source.getHeight(0);
        int previousRead = GlStateManager.getFrameBuffer(GL30.GL_READ_FRAMEBUFFER);
        int previousDraw = GlStateManager.getFrameBuffer(GL30.GL_DRAW_FRAMEBUFFER);
        GlStateManager._disableScissorTest();
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFramebuffer);
        GlStateManager._glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D, glId(source), 0);
        GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFramebuffer);
        GlStateManager._glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D, glId(target), 0);
        GlStateManager._glBlitFrameBuffer(0, 0, width, height,
                targetX, targetY, targetX + width, targetY + height, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousRead);
        GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDraw);
    }

    private static int glId(GpuTexture texture) {
        if (texture instanceof ValidationGpuTexture) {
            // NeoForge's validation layer, which its config can put around every texture there is
            texture = ((ValidationGpuTexture) texture).getRealTexture();
        }
        return ((GlTexture) texture).getGlId();
    }

    /** Has the hud laid out for and drawn into the area from here on, until {@link #endHud}. */
    void beginHud(DrawContext context) {
        boolean worldInArea = this.worldInArea;
        this.worldInArea = false;
        if (!worldInArea || boundToWorld != null || boundToHud != null || !fitsWindow()) {
            return;
        }
        int scale = window.getScaleFactor();
        shrinkWindow(width * scale, height * scale);
        context.getMatrices().pushMatrix();
        context.getMatrices().translate(x, y);
        context.enableScissor(0, 0, width, height);
        boundToHud = this;
    }

    private void unbindHud(DrawContext context) {
        boundToHud = null;
        context.disableScissor();
        context.getMatrices().popMatrix();
        restoreWindow();
    }

    void close() {
        if (framebuffer != null) {
            framebuffer.delete();
            framebuffer = null;
        }
        if (readFramebuffer != -1) {
            GlStateManager._glDeleteFramebuffers(readFramebuffer);
            GlStateManager._glDeleteFramebuffers(drawFramebuffer);
            readFramebuffer = drawFramebuffer = -1;
        }
    }

    /** The area is from the previous frame, the window may have been resized since. */
    private boolean fitsWindow() {
        int scale = window.getScaleFactor();
        return width >= 2 && height >= 2 && x >= 0 && y >= 0
                && (x + width) * scale <= window.getFramebufferWidth()
                && (y + height) * scale <= window.getFramebufferHeight();
    }

    private void shrinkWindow(int pixelWidth, int pixelHeight) {
        windowWidth = windowSize.getFramebufferWidth();
        windowHeight = windowSize.getFramebufferHeight();
        resizeWindow(pixelWidth, pixelHeight);
    }

    private void restoreWindow() {
        resizeWindow(windowWidth, windowHeight);
    }

    private void resizeWindow(int pixelWidth, int pixelHeight) {
        windowSize.setFramebufferWidth(pixelWidth);
        windowSize.setFramebufferHeight(pixelHeight);
        // Has the scaled size follow suit, at the scale the gui is going to be drawn with regardless
        window.setScaleFactor(window.getScaleFactor());
    }
}
