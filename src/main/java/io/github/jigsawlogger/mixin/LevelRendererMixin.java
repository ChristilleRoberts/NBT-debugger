package io.github.jigsawlogger.mixin;

import io.github.jigsawlogger.client.JigsawDebugController;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Adds the debugger's vanilla outline/name-tag submits to the level frame. */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {
    @Inject(method = "submitFeatures", at = @At("RETURN"))
    private void jigsawlogger$submitNbtHighlights(
            LevelRenderState levelRenderState,
            SubmitNodeCollector submitNodeCollector,
            boolean renderBlockOutline,
            CallbackInfo ci
    ) {
        JigsawDebugController.render(levelRenderState, submitNodeCollector);
    }
}
