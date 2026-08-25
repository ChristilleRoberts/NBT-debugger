package io.github.jigsawlogger;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Per-dimension, world-persistent collision reservations for NBT-debugger.
 *
 * <p>This data is deliberately independent from latest-jigsaw.log and from
 * the three in-memory render snapshots. Leaving a world clears the debugger's
 * visible trees, but not these collision reservations.</p>
 */
public final class PersistentCollisionData extends SavedData {
    private static final Identifier ID = Identifier.fromNamespaceAndPath(
            "nbt_debugger",
            "jigsaw_collision_boxes"
    );

    private static final Codec<StoredBox> BOX_CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.INT.fieldOf("min_x").forGetter(StoredBox::minX),
            Codec.INT.fieldOf("min_y").forGetter(StoredBox::minY),
            Codec.INT.fieldOf("min_z").forGetter(StoredBox::minZ),
            Codec.INT.fieldOf("max_x").forGetter(StoredBox::maxX),
            Codec.INT.fieldOf("max_y").forGetter(StoredBox::maxY),
            Codec.INT.fieldOf("max_z").forGetter(StoredBox::maxZ)
    ).apply(instance, StoredBox::new));

    private static final Codec<PersistentCollisionData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            BOX_CODEC.listOf().optionalFieldOf("boxes", List.of())
                    .forGetter(PersistentCollisionData::serializedBoxes)
    ).apply(instance, PersistentCollisionData::new));

    private static final SavedDataType<PersistentCollisionData> TYPE = new SavedDataType<>(
            ID,
            PersistentCollisionData::new,
            CODEC,
            DataFixTypes.SAVED_DATA_STRUCTURE_FEATURE_INDICES
    );

    private final List<StoredBox> boxes;

    public PersistentCollisionData() {
        this(List.of());
    }

    private PersistentCollisionData(List<StoredBox> boxes) {
        this.boxes = new ArrayList<>(boxes);
    }

    public static PersistentCollisionData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(TYPE);
    }

    /** Returns defensive copies so callers cannot mutate persisted state. */
    public List<BoundingBox> boxes() {
        return boxes.stream().map(StoredBox::toBoundingBox).toList();
    }

    /**
     * Finds the most specific persisted Piece that owns a Jigsaw position.
     *
     * <p>Runtime debug trees are intentionally cleared when a world closes,
     * but their collision reservations remain in SavedData. Re-entering the
     * world must therefore be able to recover the old Piece boundary from the
     * clicked Jigsaw position; otherwise simulated-natural mode would fall
     * back to the vanilla manual Generate path and bypass every persisted
     * reservation.</p>
     */
    public Optional<BoundingBox> smallestContaining(BlockPos pos) {
        StoredBox best = null;
        long bestVolume = Long.MAX_VALUE;
        for (StoredBox candidate : boxes) {
            if (!candidate.contains(pos)) {
                continue;
            }
            long volume = candidate.volume();
            if (best == null || volume < bestVolume) {
                best = candidate;
                bestVolume = volume;
            }
        }
        return best == null
                ? Optional.empty()
                : Optional.of(best.toBoundingBox());
    }

    /** Adds new reservations without duplicating boxes already in world data. */
    public void remember(Collection<BoundingBox> additions) {
        boolean changed = false;
        for (BoundingBox addition : additions) {
            StoredBox stored = StoredBox.from(addition);
            if (!boxes.contains(stored)) {
                boxes.add(stored);
                changed = true;
            }
        }
        if (changed) {
            setDirty();
        }
    }

    public void remember(BoundingBox addition) {
        remember(List.of(addition));
    }

    private List<StoredBox> serializedBoxes() {
        return List.copyOf(boxes);
    }

    private record StoredBox(
            int minX,
            int minY,
            int minZ,
            int maxX,
            int maxY,
            int maxZ
    ) {
        private boolean contains(BlockPos pos) {
            return pos.getX() >= minX && pos.getX() <= maxX
                    && pos.getY() >= minY && pos.getY() <= maxY
                    && pos.getZ() >= minZ && pos.getZ() <= maxZ;
        }

        private long volume() {
            return (long) (maxX - minX + 1)
                    * (maxY - minY + 1)
                    * (maxZ - minZ + 1);
        }

        private static StoredBox from(BoundingBox box) {
            return new StoredBox(
                    box.minX(), box.minY(), box.minZ(),
                    box.maxX(), box.maxY(), box.maxZ()
            );
        }

        private BoundingBox toBoundingBox() {
            return new BoundingBox(minX, minY, minZ, maxX, maxY, maxZ);
        }
    }
}
