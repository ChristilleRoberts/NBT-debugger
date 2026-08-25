package io.github.jigsawlogger.mixin;

import io.github.jigsawlogger.JigsawLogManager;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.pools.JigsawPlacement;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

/** Captures the exact start Jigsaw selected by vanilla's manual Generate path. */
@Mixin(JigsawPlacement.class)
public abstract class JigsawPlacementMixin {
    @Inject(method = "getRandomNamedJigsaw", at = @At("RETURN"))
    private static void jigsawlogger$captureSelectedManualRootJigsaw(
            StructurePoolElement element,
            Identifier requestedName,
            BlockPos basePosition,
            Rotation rotation,
            StructureTemplateManager structureTemplateManager,
            WorldgenRandom random,
            CallbackInfoReturnable<Optional<BlockPos>> cir
    ) {
        if (!JigsawLogManager.hasActiveSession()) {
            return;
        }
        JigsawLogManager.captureManualRootSelection(
                requestedName,
                basePosition,
                cir.getReturnValue()
        );
    }
}
