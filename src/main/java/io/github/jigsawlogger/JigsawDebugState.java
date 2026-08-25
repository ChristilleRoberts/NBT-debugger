package io.github.jigsawlogger;

import java.util.ArrayList;
import java.util.List;

/**
 * Shared immutable debug data captured from command-placed NBTs and Jigsaw
 * runs. This class intentionally has no client-only imports, so it is safe on
 * a dedicated server too.
 */
public final class JigsawDebugState {
    public static final int MAX_SOURCE_TREES = 3;

    private static final Object LOCK = new Object();
    private static volatile String latestGenerationTree = "尚无生成树。\n先手动生成一次 Jigsaw，再按 Alt+J 查看。";
    private static volatile List<GenerationSnapshot> snapshots = List.of();
    private static volatile long revision;

    private JigsawDebugState() {
    }

    public static String getLatestGenerationTree() {
        return latestGenerationTree;
    }

    public static void setLatestGenerationTree(String text) {
        latestGenerationTree = (text == null || text.isBlank()) ? "尚无生成树。" : text;
    }

    /** Oldest to newest; every entry belongs to a different source NBT. */
    public static List<GenerationSnapshot> getSnapshots() {
        return snapshots;
    }

    public static long revision() {
        return revision;
    }

    /**
     * Adds or updates one source-NBT region. Updating the same source moves it
     * to the newest slot; a fourth different source evicts only the oldest
     * in-memory region. The append-only log is intentionally independent.
     */
    public static void publishSnapshot(GenerationSnapshot snapshot) {
        if (snapshot == null || snapshot.isEmpty()) {
            return;
        }
        synchronized (LOCK) {
            List<GenerationSnapshot> updated = new ArrayList<>(snapshots);
            updated.removeIf(existing -> existing.sourceKey().equals(snapshot.sourceKey()));
            updated.add(snapshot);
            while (updated.size() > MAX_SOURCE_TREES) {
                updated.removeFirst();
            }
            snapshots = List.copyOf(updated);
            revision++;
        }
    }

    /** Clears world-session-only regions without touching the append-only log. */
    public static void resetRuntimeState() {
        synchronized (LOCK) {
            snapshots = List.of();
            latestGenerationTree = "尚无生成树。\n先手动生成一次 Jigsaw，再按 Alt+J 查看。";
            revision++;
        }
    }

    /**
     * A self-contained client-readable view of one source NBT generation tree.
     * Lists are copied so the render thread never observes server-thread
     * mutations while a generation is being completed.
     */
    public record GenerationSnapshot(
            int eventId,
            String sourceKey,
            String dimension,
            List<Piece> pieces,
            List<JigsawConnection> connections
    ) {
        public GenerationSnapshot {
            sourceKey = (sourceKey == null || sourceKey.isBlank()) ? "event:" + eventId : sourceKey;
            dimension = dimension == null ? "" : dimension;
            pieces = List.copyOf(pieces);
            connections = List.copyOf(connections);
        }

        public boolean isEmpty() {
            return pieces.isEmpty();
        }

        public Piece piece(int id) {
            for (Piece piece : pieces) {
                if (piece.id() == id) {
                    return piece;
                }
            }
            return null;
        }
    }

    public record Piece(
            int id,
            String templateId,
            int depth,
            Integer parentId,
            Box box
    ) {
        public Piece {
            templateId = (templateId == null || templateId.isBlank()) ? "<unknown>" : templateId;
        }
    }

    /** One genuine parent/child attachment pair accepted by the vanilla Placer. */
    public record JigsawConnection(
            Integer sourcePieceId,
            int targetPieceId,
            Point sourceJigsaw,
            Point targetJigsaw
    ) {
    }

    public record Point(int x, int y, int z) {
    }

    /** Inclusive block-space bounds, matching StructurePiece BoundingBox. */
    public record Box(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
    }
}
