package io.github.jigsawlogger.mixin;

import io.github.jigsawlogger.JigsawLogManager;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Scopes logs and detectable NBT trees to exactly one loaded world server. */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerMixin {
    @Inject(method = "loadLevel", at = @At("HEAD"))
    private void nbtdebugger$startWorldSession(CallbackInfo ci) {
        JigsawLogManager.startWorldSession((MinecraftServer) (Object) this);
    }

    @Inject(method = "stopServer", at = @At("HEAD"))
    private void nbtdebugger$endWorldSession(CallbackInfo ci) {
        JigsawLogManager.endWorldSession((MinecraftServer) (Object) this);
    }
}
