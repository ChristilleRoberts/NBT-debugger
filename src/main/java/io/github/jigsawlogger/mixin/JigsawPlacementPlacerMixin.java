package io.github.jigsawlogger.mixin;

import io.github.jigsawlogger.JigsawLogManager;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.pools.alias.PoolAliasLookup;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.apache.commons.lang3.mutable.MutableObject;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Observes the internal JigsawPlacement.Placer queue while a manual Jigsaw
 * Block "Generate" operation is active.
 *
 * The target is a private nested vanilla class, therefore it is addressed by
 * binary name instead of a class literal.
 */
@Mixin(targets = "net.minecraft.world.level.levelgen.structure.pools.JigsawPlacement$Placer")
public abstract class JigsawPlacementPlacerMixin {
    @Shadow @Final
    private List<PoolElementStructurePiece> pieces;

    @Shadow @Final
    private StructureTemplateManager structureTemplateManager;

    @Unique
    private PoolElementStructurePiece jigsawlogger$currentSourcePiece;

    @Unique
    private int jigsawlogger$currentDepth;

    @Inject(method = "tryPlacingChildren", at = @At("HEAD"))
    private void jigsawlogger$beforeTryPlacingChildren(
            PoolElementStructurePiece sourcePiece,
            MutableObject<VoxelShape> contextFree,
            int depth,
            boolean doExpansionHack,
            LevelHeightAccessor heightAccessor,
            RandomState randomState,
            PoolAliasLookup poolAliasLookup,
            LiquidSettings liquidSettings,
            CallbackInfo ci
    ) {
        jigsawlogger$currentSourcePiece = sourcePiece;
        jigsawlogger$currentDepth = depth;
        if (!JigsawLogManager.hasActiveSession()) {
            return;
        }
        JigsawLogManager.beginPieceExpansion(
                sourcePiece,
                depth,
                pieces.size(),
                structureTemplateManager
        );
    }

    /**
     * Observes the exact moment vanilla accepts a child Piece. At this point
     * both reciprocal JigsawJunction entries already exist, so the logger can
     * preserve the real parent and both connector endpoints without inferring
     * ownership from the final batch size.
     */
    @ModifyArg(
            method = "tryPlacingChildren",
            at = @At(
                    value = "INVOKE",
                    target = "Ljava/util/List;add(Ljava/lang/Object;)Z"
            ),
            index = 0
    )
    private Object jigsawlogger$captureAcceptedChild(Object value) {
        if (value instanceof PoolElementStructurePiece child
                && jigsawlogger$currentSourcePiece != null
                && JigsawLogManager.hasActiveSession()) {
            JigsawLogManager.captureAcceptedChild(
                    jigsawlogger$currentSourcePiece,
                    child,
                    jigsawlogger$currentDepth,
                    structureTemplateManager
            );
        }
        return value;
    }

    @Inject(method = "tryPlacingChildren", at = @At("RETURN"))
    private void jigsawlogger$afterTryPlacingChildren(
            PoolElementStructurePiece sourcePiece,
            MutableObject<VoxelShape> contextFree,
            int depth,
            boolean doExpansionHack,
            LevelHeightAccessor heightAccessor,
            RandomState randomState,
            PoolAliasLookup poolAliasLookup,
            LiquidSettings liquidSettings,
            CallbackInfo ci
    ) {
        if (!JigsawLogManager.hasActiveSession()) {
            return;
        }
        JigsawLogManager.endPieceExpansion(
                sourcePiece,
                depth,
                pieces,
                structureTemplateManager
        );
        jigsawlogger$currentSourcePiece = null;
    }
}
