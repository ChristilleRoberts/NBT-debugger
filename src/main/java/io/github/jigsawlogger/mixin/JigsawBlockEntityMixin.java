package io.github.jigsawlogger.mixin;

import io.github.jigsawlogger.JigsawGenerationMode;
import io.github.jigsawlogger.JigsawLogManager;
import io.github.jigsawlogger.NaturalJigsawGenerator;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.JigsawBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;

@Mixin(JigsawBlockEntity.class)
public abstract class JigsawBlockEntityMixin {
    @Inject(method = "generate", at = @At("HEAD"), cancellable = true)
    private void jigsawlogger$beforeGenerate(ServerLevel level, int levels, boolean keepJigsaws, CallbackInfo ci) {
        JigsawBlockEntity anchor = (JigsawBlockEntity) (Object) this;
        JigsawGenerationMode.Mode requestedMode = JigsawGenerationMode.current();
        JigsawLogManager.begin(level, anchor, levels, keepJigsaws, requestedMode);

        if (requestedMode == JigsawGenerationMode.Mode.SIMULATE_NATURAL) {
            Optional<JigsawLogManager.NaturalSource> source =
                    JigsawLogManager.findNaturalSource(level, anchor.getBlockPos());
            if (source.isPresent()) {
                JigsawLogManager.setEffectiveGenerationMode(
                        JigsawGenerationMode.Mode.SIMULATE_NATURAL,
                        source.get().restoredFromPersistentCollision()
                                ? "persisted_piece_source_rehydrated_after_world_reentry"
                                : "registered_source_nbt_found"
                );
                try {
                    NaturalJigsawGenerator.generate(level, anchor, levels, keepJigsaws, source.get());
                } finally {
                    JigsawLogManager.end(level, anchor, levels, keepJigsaws);
                }
                ci.cancel();
                return;
            }
            JigsawLogManager.setEffectiveGenerationMode(
                    JigsawGenerationMode.Mode.GAME_DEFAULT,
                    "simulate_natural_fallback: source Jigsaw is not inside a registered /place template NBT"
            );
        }
    }

    @Inject(method = "generate", at = @At("RETURN"))
    private void jigsawlogger$afterGenerate(ServerLevel level, int levels, boolean keepJigsaws, CallbackInfo ci) {
        if (JigsawLogManager.hasActiveSession()) {
            JigsawLogManager.end(level, (JigsawBlockEntity) (Object) this, levels, keepJigsaws);
        }
    }
}
