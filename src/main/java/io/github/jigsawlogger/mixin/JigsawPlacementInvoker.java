package io.github.jigsawlogger.mixin;

import net.minecraft.core.Registry;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.pools.JigsawPlacement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.pools.alias.PoolAliasLookup;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.List;

/** Invokes the vanilla Placer using an already constructed natural root Piece. */
@Mixin(JigsawPlacement.class)
public interface JigsawPlacementInvoker {
    @Invoker("addPieces")
    static void jigsawlogger$invokeAddPieces(
            RandomState randomState,
            int maxDepth,
            boolean useExpansionHack,
            ChunkGenerator chunkGenerator,
            StructureTemplateManager structureTemplateManager,
            LevelHeightAccessor heightAccessor,
            RandomSource random,
            Registry<StructureTemplatePool> pools,
            PoolElementStructurePiece rootPiece,
            List<PoolElementStructurePiece> pieces,
            VoxelShape freeSpace,
            PoolAliasLookup poolAliasLookup,
            LiquidSettings liquidSettings
    ) {
        throw new AssertionError("Mixin invoker was not transformed");
    }
}
