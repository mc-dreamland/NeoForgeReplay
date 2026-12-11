package com.replaymod.core;

import de.johni0702.minecraft.gui.container.AbstractGuiOverlay;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * HeyPixel's OBS overlay stops drawing the HUD components it captures (chat, scoreboard, titles, ...) while any screen
 * is open, except for screens registered with it as ignored. Overlays like the replay overlay open an empty screen to
 * free the mouse while the game stays in view, so that screen is registered for the HUD to stay visible below it.
 * <p>
 * HeyPixel is not a compile-time dependency and may be absent.
 */
final class ObsOverlayCompat {
    private static final Logger LOGGER = LogManager.getLogger("ReplayMod/ObsOverlayCompat");

    private ObsOverlayCompat() {
    }

    static void register() {
        Class<?> registry;
        try {
            registry = Class.forName("com.heypixel.obsoverlay.component.OverlayComponentRegistry");
        } catch (ClassNotFoundException e) {
            return; // not installed
        }
        try {
            // Derived from the class so it survives jGui being relocated into the mod jar
            Class<?> overlayScreen = Class.forName(AbstractGuiOverlay.class.getName() + "$UserInputGuiScreen");
            registry.getMethod("addIgnoredScreen", Class.class).invoke(null, overlayScreen);
        } catch (ReflectiveOperationException e) {
            LOGGER.warn("Failed to keep the HUD visible below overlays with HeyPixel's OBS overlay", e);
        }
    }
}
