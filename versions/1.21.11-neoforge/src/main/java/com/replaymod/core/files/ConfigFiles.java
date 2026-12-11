package com.replaymod.core.files;

import net.neoforged.fml.loading.FMLPaths;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Location of the mod's config files: HeyPixel's folder in the game directory, next to HeyPixel's own configs. The
 * launcher resets the vanilla {@code config} folder, which is where they used to be.
 */
public final class ConfigFiles {
    private static final Logger LOGGER = LogManager.getLogger("ReplayMod/ConfigFiles");
    /** Same as HeyPixel's {@code ConfigConstants.FILE_FOLDER}. */
    private static final String FOLDER = "heypixel";

    private ConfigFiles() {
    }

    /**
     * Returns the path of the given config file, first moving it over from the {@code config} folder if it only
     * exists there. Usable during mod construction, before the Minecraft instance exists.
     */
    public static Path resolve(String fileName) {
        Path gameDir = FMLPaths.GAMEDIR.get();
        Path file = gameDir.resolve(FOLDER).resolve(fileName);
        Path legacyFile = gameDir.resolve("config").resolve(fileName);
        if (!Files.exists(file) && Files.exists(legacyFile)) {
            try {
                Files.createDirectories(file.getParent());
                Files.move(legacyFile, file);
                LOGGER.info("Moved {} to {}", legacyFile, file);
            } catch (IOException e) {
                LOGGER.warn("Failed to move {} to {}, starting from defaults", legacyFile, file, e);
            }
        }
        return file;
    }
}
