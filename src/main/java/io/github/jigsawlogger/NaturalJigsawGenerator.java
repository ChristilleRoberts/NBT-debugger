package io.github.jigsawlogger;

import io.github.jigsawlogger.mixin.JigsawPlacementInvoker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.JigsawBlockEntity;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElementType;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.pools.alias.PoolAliasLookup;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Expands a command-placed NBT as the actual root Piece of a Jigsaw tree.
 *
 * Unlike {@link net.minecraft.world.level.levelgen.structure.pools.JigsawPlacement#generateJigsaw},
 * this path does not choose a new depth-0 Piece in front of one isolated
 * Jigsaw. It seeds the vanilla Placer with the already present NBT bounds and
 * its actual transformed Jigsaw blocks. The vanilla free-space shape therefore
 * excludes the source NBT before any child is accepted.
 */
public final class NaturalJigsawGenerator {
    private static final int MAX_DISTANCE = 128;
    private static final String VANILLA_VILLAGE_TEMPLATE_PREFIX = "minecraft:village/";

    private NaturalJigsawGenerator() {
    }

    /**
     * @return true when a tracked source NBT was used and vanilla generation
     *         must be cancelled; false falls back to the normal Generate path.
     */
    public static boolean generate(
            ServerLevel level,
            JigsawBlockEntity anchor,
            int levels,
            boolean keepJigsaws
    ) {
        Optional<JigsawLogManager.NaturalSource> sourceResult =
                JigsawLogManager.findNaturalSource(level, anchor.getBlockPos());
        if (sourceResult.isEmpty()) {
            return false;
        }
        generate(level, anchor, levels, keepJigsaws, sourceResult.get());
        return true;
    }

    public static void generate(
            ServerLevel level,
            JigsawBlockEntity anchor,
            int levels,
            boolean keepJigsaws,
            JigsawLogManager.NaturalSource source
    ) {
        StructureTemplate.JigsawBlockInfo selectedAnchor = source.jigsaws().stream()
                .filter(info -> info.info().pos().equals(anchor.getBlockPos()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "Simulated-natural source does not contain the operated Jigsaw"
                ));

        StructureTemplateManager templateManager = level.getStructureManager();
        ChunkGenerator chunkGenerator = level.getChunkSource().getGenerator();
        RandomSource random = level.getRandom();
        LiquidSettings liquidSettings = JigsawStructure.DEFAULT_LIQUID_SETTINGS;
        BoundingBox sourceBox = source.boundingBox();

        PlacedSourcePoolElement sourceElement = new PlacedSourcePoolElement(
                source.templateId(),
                sourceBox,
                List.of(selectedAnchor)
        );
        PoolElementStructurePiece rootPiece = new PoolElementStructurePiece(
                templateManager,
                sourceElement,
                new BlockPos(sourceBox.minX(), sourceBox.minY(), sourceBox.minZ()),
                sourceElement.getGroundLevelDelta(),
                Rotation.NONE,
                copyBox(sourceBox),
                liquidSettings
        );

        List<PoolElementStructurePiece> pieces = new ArrayList<>();
        pieces.add(rootPiece);

        VoxelShape freeSpace = createNaturalFreeSpace(level, sourceBox, anchor.getBlockPos());
        Registry<StructureTemplatePool> pools = level.registryAccess()
                .lookupOrThrow(Registries.TEMPLATE_POOL);
        boolean useExpansionHack = isVanillaVillageSource(source);

        JigsawPlacementInvoker.jigsawlogger$invokeAddPieces(
                level.getChunkSource().randomState(),
                levels,
                useExpansionHack,
                chunkGenerator,
                templateManager,
                level,
                random,
                pools,
                rootPiece,
                pieces,
                freeSpace,
                PoolAliasLookup.EMPTY,
                liquidSettings
        );

        // The Placer mixin captures each acceptance in real time. Reconcile
        // the completed list as a second, deterministic source of Piece data
        // so simulated-natural snapshots cannot collapse to the source root
        // when another mixin changes the Placer call order.
        JigsawLogManager.captureCompletedNaturalGeneration(
                rootPiece,
                pieces,
                templateManager
        );

        StructureManager structureManager = level.structureManager();
        BlockPos placementPivot = anchor.getBlockPos();
        for (int i = 1; i < pieces.size(); i++) {
            pieces.get(i).place(
                    level,
                    structureManager,
                    chunkGenerator,
                    random,
                    BoundingBox.infinite(),
                    placementPivot,
                    keepJigsaws
            );
        }
    }

    /**
     * Vanilla village JigsawStructure definitions use the expansion hack so
     * the shallow TERRAIN_MATCHING street boxes reserve enough local vertical
     * space for rigid houses attached at building_entrance Jigsaws. Simulated
     * natural generation starts from a placed template rather than a
     * JigsawStructure config, so restore that flag from the village template
     * namespace without changing non-village sources.
     */
    private static boolean isVanillaVillageSource(JigsawLogManager.NaturalSource source) {
        if (source.templateId().startsWith(VANILLA_VILLAGE_TEMPLATE_PREFIX)) {
            return true;
        }
        return source.jigsaws().stream().anyMatch(info ->
                info.pool().identifier().toString().startsWith(VANILLA_VILLAGE_TEMPLATE_PREFIX)
        );
    }

    private static VoxelShape createNaturalFreeSpace(
            ServerLevel level,
            BoundingBox sourceBox,
            BlockPos anchorPos
    ) {
        int centerX = (sourceBox.minX() + sourceBox.maxX()) / 2;
        int centerZ = (sourceBox.minZ() + sourceBox.maxZ()) / 2;
        int minY = Math.max(level.getMinY(), anchorPos.getY() - MAX_DISTANCE);
        int maxY = Math.min(level.getMaxY() + 1, anchorPos.getY() + MAX_DISTANCE + 1);

        AABB allowed = new AABB(
                centerX - MAX_DISTANCE,
                minY,
                centerZ - MAX_DISTANCE,
                centerX + MAX_DISTANCE + 1,
                maxY,
                centerZ + MAX_DISTANCE + 1
        );
        VoxelShape freeSpace = Shapes.join(
                Shapes.create(allowed),
                Shapes.create(AABB.of(sourceBox)),
                BooleanOp.ONLY_FIRST
        );
        for (BoundingBox reservedBox : PersistentCollisionData.get(level).boxes()) {
            AABB reserved = AABB.of(reservedBox);
            if (allowed.intersects(reserved)) {
                freeSpace = Shapes.join(
                        freeSpace,
                        Shapes.create(reserved),
                        BooleanOp.ONLY_FIRST
                );
            }
        }
        return freeSpace;
    }

    private static BoundingBox copyBox(BoundingBox box) {
        return new BoundingBox(
                box.minX(), box.minY(), box.minZ(),
                box.maxX(), box.maxY(), box.maxZ()
        );
    }

    /**
     * Non-serialised root element backed by the Jigsaw block entities that are
     * actually present in the placed NBT. Returning those world-space entries
     * directly preserves command rotation and mirror transforms.
     */
    static final class PlacedSourcePoolElement extends StructurePoolElement {
        private final String templateId;
        private final BoundingBox box;
        private final List<StructureTemplate.JigsawBlockInfo> jigsaws;

        PlacedSourcePoolElement(
                String templateId,
                BoundingBox box,
                List<StructureTemplate.JigsawBlockInfo> jigsaws
        ) {
            super(StructureTemplatePool.Projection.RIGID);
            this.templateId = templateId;
            this.box = copyBox(box);
            this.jigsaws = List.copyOf(jigsaws);
        }

        String templateId() {
            return templateId;
        }

        @Override
        public Vec3i getSize(StructureTemplateManager manager, Rotation rotation) {
            return new Vec3i(box.getXSpan(), box.getYSpan(), box.getZSpan());
        }

        @Override
        public List<StructureTemplate.JigsawBlockInfo> getShuffledJigsawBlocks(
                StructureTemplateManager manager,
                BlockPos position,
                Rotation rotation,
                RandomSource random
        ) {
            List<StructureTemplate.JigsawBlockInfo> result = new ArrayList<>(jigsaws);
            for (int i = result.size() - 1; i > 0; i--) {
                int other = random.nextInt(i + 1);
                StructureTemplate.JigsawBlockInfo swap = result.get(i);
                result.set(i, result.get(other));
                result.set(other, swap);
            }
            result.sort(Comparator.comparingInt(StructureTemplate.JigsawBlockInfo::selectionPriority).reversed());
            return result;
        }

        @Override
        public BoundingBox getBoundingBox(
                StructureTemplateManager manager,
                BlockPos position,
                Rotation rotation
        ) {
            return copyBox(box);
        }

        @Override
        public boolean place(
                StructureTemplateManager templateManager,
                WorldGenLevel level,
                StructureManager structureManager,
                ChunkGenerator chunkGenerator,
                BlockPos position,
                BlockPos pivot,
                Rotation rotation,
                BoundingBox placementBox,
                RandomSource random,
                LiquidSettings liquidSettings,
                boolean keepJigsaws
        ) {
            return true;
        }

        @Override
        public StructurePoolElementType<?> getType() {
            return StructurePoolElementType.SINGLE;
        }

        @Override
        public String toString() {
            return "PlacedSourcePoolElement[" + templateId + "]";
        }
    }
}
