package io.github.jigsawlogger;

import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class JigsawLoggerMod implements ModInitializer {
    public static final String MOD_ID = "nbt_debugger";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        JigsawLogManager.initialize();
        LOGGER.info("NBT-debugger 1.0.12 initialized. Output: {}", JigsawLogManager.latestLogPath());
    }
}
