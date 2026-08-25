package io.github.jigsawlogger;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.JigsawBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.JigsawBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.pools.JigsawJunction;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Dedicated logger and in-world NBT debugger trace manager.
 *
 * Output:
 *   <gameDir>/logs/jigsaw/latest-jigsaw.log
 *
 * v1.0.2 adds:
 *  - root anchor -> root piece Jigsaw matching with a looser scoring heuristic,
 *  - a compact generation tree in the diagnostic log.
 *
 * v1.0.3 additionally exports an immutable copy of the same trace for the
 * in-world Alt+J renderer. v1.0.4 observes successful /place template
 * commands. v1.0.5 can use that placed NBT as the real root Piece while still
 * retaining the original manual Generate path as the default. v1.0.6 keeps
 * vanilla's named manual start selector separate from genuine canAttach pairs.
 * v1.0.7 captures accepted children at List.add and reconciles the complete
 * simulated-natural Piece list before publishing the render snapshot. v1.0.8
 * keeps three different source-NBT trees in memory and appends real-time
 * BEGIN/accepted-pair records without replacing completed history. v1.0.9
 * scopes both the log and debug regions to one loaded-world server session and
 * publishes simulated-natural snapshots directly from accepted Piece data.
 * v1.0.10 keeps the simulated-natural root's intentionally absent parent as a
 * nullable Integer while exporting that snapshot, avoiding accidental ternary
 * unboxing of null. v1.0.11 restores vanilla village expansion-hack behavior
 * in the simulated-natural Placer call, permits current-session child Pieces
 * as new roots, limits the root expansion to the operated Jigsaw, and keeps
 * collision reservations in world SavedData rather than the text log.
 */
public final class JigsawLogManager {
    private static final int SCAN_RADIUS_XZ = 96;
    private static final int SCAN_RADIUS_Y = 64;
    private static final int STARTING_TEMPLATE_PIECE_ID = 0;
    private static final int MAX_TRACKED_PLACEMENTS = JigsawDebugState.MAX_SOURCE_TREES;

    private static final Path LOG_DIR = FabricLoader.getInstance().getGameDir()
            .resolve("logs")
            .resolve("jigsaw");
    private static final Path LATEST_LOG = LOG_DIR.resolve("latest-jigsaw.log");

    private static final AtomicInteger EVENT_COUNTER = new AtomicInteger();
    private static final AtomicInteger DEBUG_SNAPSHOT_COUNTER = new AtomicInteger();
    private static final ThreadLocal<Deque<Session>> SESSIONS = ThreadLocal.withInitial(ArrayDeque::new);
    private static final Deque<PlacedTemplate> PLACED_TEMPLATES = new ArrayDeque<>();
    private static final Object WORLD_SESSION_LOCK = new Object();
    private static WeakReference<MinecraftServer> activeServer = new WeakReference<>(null);

    private JigsawLogManager() {
    }

    public static Path latestLogPath() {
        return LATEST_LOG;
    }

    public static void initialize() {
        try {
            Files.createDirectories(LOG_DIR);
        } catch (IOException e) {
            JigsawLoggerMod.LOGGER.error("Failed to create Jigsaw log directory {}", LOG_DIR, e);
        }
    }

    /** Starts a fresh log/debug scope for one newly loaded game world. */
    public static void startWorldSession(MinecraftServer server) {
        if (server == null) {
            return;
        }
        synchronized (WORLD_SESSION_LOCK) {
            if (activeServer.get() == server) {
                return;
            }
            activeServer = new WeakReference<>(server);
            resetWorldRuntimeState();
            writeWorldSessionHeader();
        }
    }

    /** Clears detectable regions when the current world server stops. */
    public static void endWorldSession(MinecraftServer server) {
        synchronized (WORLD_SESSION_LOCK) {
            if (activeServer.get() != server) {
                return;
            }
            activeServer = new WeakReference<>(null);
            resetWorldRuntimeState();
        }
    }

    private static void ensureWorldSession(ServerLevel level) {
        startWorldSession(level.getServer());
    }

    private static void resetWorldRuntimeState() {
        synchronized (PLACED_TEMPLATES) {
            PLACED_TEMPLATES.clear();
        }
        SESSIONS.remove();
        EVENT_COUNTER.set(0);
        DEBUG_SNAPSHOT_COUNTER.set(0);
        JigsawDebugState.resetRuntimeState();
    }

    private static void writeWorldSessionHeader() {
        try {
            Files.createDirectories(LOG_DIR);
            String header = """
                    ============================================================
                    NBT-debugger 1.0.12
                    Minecraft 26.2 / Fabric Loader 0.19.3
                    World session started: %s
                    Scan radius: XZ=%d blocks, Y=%d blocks
                    v1.0.12: persisted Piece sources keep simulated-natural collision protection after world re-entry.
                    One fresh log is created per entered world; pre-existing trees are not registered.
                    Up to 3 different source-NBT regions are retained for this world session.
                    Real-time BEGIN and accepted-pair records are followed by a complete END summary.
                    Manual named root selection is diagnostic metadata, not a connection.
                    ============================================================
                    %n""".formatted(Instant.now(), SCAN_RADIUS_XZ, SCAN_RADIUS_Y);
            Files.writeString(
                    LATEST_LOG,
                    header,
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE
            );
        } catch (IOException e) {
            JigsawLoggerMod.LOGGER.error("Failed to initialize Jigsaw log file {}", LATEST_LOG, e);
        }
    }

    /**
     * Records a successfully completed /place template operation. The newest
     * placed template is published immediately so Alt+J can inspect it before
     * any Jigsaw generation has happened.
     */
    public static void recordPlacedTemplate(
            ServerLevel level,
            String templateId,
            BoundingBox boundingBox
    ) {
        ensureWorldSession(level);
        PlacedTemplate placed = new PlacedTemplate(
                templateId,
                new WeakReference<>(level),
                level.dimension().identifier().toString(),
                debugBox(boundingBox)
        );
        PersistentCollisionData.get(level).remember(boundingBox);

        synchronized (PLACED_TEMPLATES) {
            String sourceKey = sourceKey(placed);
            PLACED_TEMPLATES.removeIf(existing -> sourceKey(existing).equals(sourceKey));
            PLACED_TEMPLATES.addLast(placed);
            while (PLACED_TEMPLATES.size() > MAX_TRACKED_PLACEMENTS) {
                PLACED_TEMPLATES.removeFirst();
            }
        }

        JigsawDebugState.publishSnapshot(new JigsawDebugState.GenerationSnapshot(
                DEBUG_SNAPSHOT_COUNTER.incrementAndGet(),
                sourceKey(placed),
                placed.dimension(),
                List.of(new JigsawDebugState.Piece(
                        STARTING_TEMPLATE_PIECE_ID,
                        placed.templateId(),
                        -1,
                        null,
                        placed.box()
                )),
                List.of()
        ));
    }

    public static boolean hasActiveSession() {
        return !SESSIONS.get().isEmpty();
    }

    public static void begin(ServerLevel level, JigsawBlockEntity anchor, int levels, boolean keepJigsaws) {
        begin(level, anchor, levels, keepJigsaws, JigsawGenerationMode.Mode.GAME_DEFAULT);
    }

    public static void begin(
            ServerLevel level,
            JigsawBlockEntity anchor,
            int levels,
            boolean keepJigsaws,
            JigsawGenerationMode.Mode generationMode
    ) {
        ensureWorldSession(level);
        BlockPos pos = anchor.getBlockPos();
        int eventId = EVENT_COUNTER.incrementAndGet();
        Map<Long, JigsawInfo> before = snapshotNearbyJigsaws(level, pos);
        PlacedTemplate startingTemplate = findStartingTemplate(level, pos);

        StructureTemplate.JigsawBlockInfo anchorTemplateInfo = new StructureTemplate.JigsawBlockInfo(
                new StructureTemplate.StructureBlockInfo(pos, anchor.getBlockState(), null),
                anchor.getJoint(),
                anchor.getName(),
                anchor.getPool(),
                anchor.getTarget(),
                anchor.getPlacementPriority(),
                anchor.getSelectionPriority()
        );

        String dimension = level.dimension().identifier().toString();
        String sourceKey = sourceKey(startingTemplate, dimension, pos);
        Session session = new Session(
                eventId,
                Instant.now(),
                pos,
                levels,
                keepJigsaws,
                describe(anchor),
                level.getBlockState(pos).toString(),
                before,
                anchorTemplateInfo,
                startingTemplate,
                dimension,
                sourceKey,
                generationMode
        );
        SESSIONS.get().push(session);
        appendBegin(session, level);
    }

    /** Records a requested-mode fallback while keeping a single event/session. */
    public static void setEffectiveGenerationMode(
            JigsawGenerationMode.Mode mode,
            String reason
    ) {
        Session session = currentSession();
        if (session == null) {
            return;
        }
        session.generationMode = mode == null ? JigsawGenerationMode.Mode.GAME_DEFAULT : mode;
        session.modeResolution = reason == null ? "" : reason;
        append("[MODE #" + session.eventId + "] requested=" + session.requestedGenerationMode
                + " effective=" + session.generationMode
                + (session.modeResolution.isBlank() ? "" : " reason=" + session.modeResolution)
                + System.lineSeparator());
    }

    private static void appendBegin(Session session, ServerLevel level) {
        StringBuilder out = new StringBuilder(2048);
        out.append(System.lineSeparator());
        out.append("======================================================================\n");
        out.append("JIGSAW GENERATE BEGIN #").append(session.eventId).append('\n');
        out.append("start_time                = ").append(session.startedAt).append('\n');
        out.append("dimension                 = ").append(level.dimension()).append('\n');
        out.append("generation_type_requested = ").append(session.requestedGenerationMode).append('\n');
        out.append("generation_type_effective = ").append(session.generationMode).append('\n');
        out.append("levels                     = ").append(session.levels).append('\n');
        out.append("keep_jigsaws               = ").append(session.keepJigsaws).append('\n');
        out.append("source_nbt_key             = ").append(session.sourceKey).append('\n');
        if (session.startingTemplate == null) {
            out.append("source_nbt                 = <unregistered; keyed by source Jigsaw>\n");
        } else {
            out.append("source_nbt                 = ").append(session.startingTemplate.templateId()).append('\n');
            out.append("source_nbt_box             = ").append(session.startingTemplate.box()).append('\n');
        }
        out.append("source_jigsaw\n").append(session.anchorBefore.pretty("  "));
        out.append("======================================================================\n");
        append(out.toString());
    }

    /** Records the exact named Jigsaw chosen by vanilla before it moves the root Piece. */
    public static void captureManualRootSelection(
            Identifier requestedName,
            BlockPos basePosition,
            Optional<BlockPos> selectedPosition
    ) {
        Session session = currentSession();
        if (session == null || selectedPosition.isEmpty()) {
            return;
        }
        session.manualRootSelection = new ManualRootSelection(
                requestedName,
                selectedPosition.get().subtract(basePosition)
        );
    }

    public static void beginPieceExpansion(
            PoolElementStructurePiece sourcePiece,
            int depth,
            int piecesSizeBefore,
            StructureTemplateManager structureTemplateManager
    ) {
        Session session = currentSession();
        if (session == null) {
            return;
        }

        PieceNode sourceNode = session.ensurePiece(sourcePiece, depth);
        sourceNode.expansionObserved = true;

        if (session.rootPieceId == null) {
            session.rootPieceId = sourceNode.id;
            sourceNode.role = session.generationMode == JigsawGenerationMode.Mode.SIMULATE_NATURAL
                    ? "NATURAL_SOURCE_ROOT"
                    : "ROOT_SELECTED_FROM_ANCHOR_POOL";
            sourceNode.parentPieceId = null;
            sourceNode.depth = depth;
            sourceNode.connectionMatches = List.of();
            if (session.generationMode == JigsawGenerationMode.Mode.GAME_DEFAULT) {
                resolveManualRootSelection(session, sourcePiece, structureTemplateManager);
            }
        }

        session.expansionStack.push(new ExpansionFrame(sourcePiece, depth, piecesSizeBefore));
    }

    /**
     * Called at vanilla's actual {@code pieces.add(child)} acceptance point.
     * The newest reciprocal junctions identify the two connector columns,
     * while canAttach verifies their orientation/name/joint contract.
     */
    public static void captureAcceptedChild(
            PoolElementStructurePiece parent,
            PoolElementStructurePiece child,
            int parentDepth,
            StructureTemplateManager structureTemplateManager
    ) {
        Session session = currentSession();
        if (session == null) {
            return;
        }

        PieceNode parentNode = session.ensurePiece(parent, parentDepth);
        PieceNode childNode = session.ensurePiece(child, parentDepth + 1);
        if (childNode.id == session.rootPieceId) {
            return;
        }

        List<ConnectionMatch> matches = findAcceptedConnectionMatches(
                parent,
                child,
                structureTemplateManager
        );
        childNode.parentPieceId = parentNode.id;
        childNode.depth = parentDepth + 1;
        childNode.role = "CHILD_ACCEPTED";
        childNode.connectionMatches = matches;
        if (session.generationMode == JigsawGenerationMode.Mode.SIMULATE_NATURAL) {
            publishDebugSnapshotSafely(session, "accepted_child_" + childNode.id);
        }

        StringBuilder realtime = new StringBuilder(2048);
        realtime.append("[ACCEPTED CHILD #").append(session.eventId).append("] ")
                .append("parent_piece=#").append(parentNode.id)
                .append(" child_piece=#").append(childNode.id)
                .append(" child_depth=").append(childNode.depth)
                .append(" child_template=").append(childNode.templateId)
                .append(" matches=").append(matches.size()).append('\n');
        realtime.append("coordinate_space=transformed_planning_world_after_piece_terrain_offset_before_final_place_processors\n");
        if (matches.isEmpty()) {
            realtime.append("  <accepted by vanilla; exact Jigsaw pair not reconstructed>\n");
        } else {
            int matchIndex = 1;
            for (ConnectionMatch match : matches) {
                realtime.append("  PAIR #").append(matchIndex++).append('\n');
                realtime.append(match.pretty("    "));
            }
        }
        append(realtime.toString());
    }

    /**
     * Reconciles the finished simulated-natural list before the session ends.
     * Normally every non-root node is already complete through
     * captureAcceptedChild. The ordered fallback only fills genuinely missing
     * nodes and never replaces an observed vanilla parent.
     */
    public static void captureCompletedNaturalGeneration(
            PoolElementStructurePiece root,
            List<PoolElementStructurePiece> pieces,
            StructureTemplateManager structureTemplateManager
    ) {
        Session session = currentSession();
        if (session == null || session.generationMode != JigsawGenerationMode.Mode.SIMULATE_NATURAL) {
            return;
        }

        PieceNode rootNode = session.ensurePiece(root, 0);
        session.rootPieceId = rootNode.id;
        rootNode.parentPieceId = null;
        rootNode.depth = 0;
        rootNode.role = "NATURAL_SOURCE_ROOT";

        for (int childIndex = 1; childIndex < pieces.size(); childIndex++) {
            PoolElementStructurePiece child = pieces.get(childIndex);
            PieceNode childNode = session.piecesByIdentity.get(child);
            if (childNode == null) {
                childNode = session.ensurePiece(child, 1);
            }
            if (childNode.parentPieceId != null) {
                continue;
            }

            ParentCandidate best = null;
            for (int parentIndex = 0; parentIndex < childIndex; parentIndex++) {
                PoolElementStructurePiece parent = pieces.get(parentIndex);
                PieceNode parentNode = session.piecesByIdentity.get(parent);
                if (parentNode == null) {
                    continue;
                }
                List<ConnectionMatch> matches = findPieceConnectionMatches(
                        parent,
                        child,
                        structureTemplateManager
                );
                if (matches.isEmpty()) {
                    continue;
                }
                ParentCandidate candidate = new ParentCandidate(parentNode, matches);
                if (best == null || candidate.parent().depth > best.parent().depth) {
                    best = candidate;
                }
            }

            if (best != null) {
                childNode.parentPieceId = best.parent().id;
                childNode.depth = best.parent().depth + 1;
                childNode.role = "CHILD_RECONCILED";
                childNode.connectionMatches = best.matches();
            }
        }
        publishDebugSnapshotSafely(session, "natural_generation_reconciled");
    }

    public static void endPieceExpansion(
            PoolElementStructurePiece sourcePiece,
            int depth,
            List<PoolElementStructurePiece> pieces,
            StructureTemplateManager structureTemplateManager
    ) {
        Session session = currentSession();
        if (session == null) {
            return;
        }

        ExpansionFrame frame = session.expansionStack.isEmpty() ? null : session.expansionStack.pop();
        int startIndex = frame == null ? pieces.size() : Math.max(0, Math.min(frame.piecesSizeBefore, pieces.size()));
        PieceNode parentNode = session.ensurePiece(sourcePiece, depth);
        List<Integer> directChildIds = new ArrayList<>();

        for (int i = startIndex; i < pieces.size(); i++) {
            PoolElementStructurePiece child = pieces.get(i);
            if (child == sourcePiece) {
                continue;
            }

            List<ConnectionMatch> matches = findPieceConnectionMatches(sourcePiece, child, structureTemplateManager);
            PieceNode childNode = session.ensurePiece(child, depth + 1);
            if (childNode.parentPieceId == null && childNode.id != session.rootPieceId) {
                childNode.parentPieceId = parentNode.id;
                childNode.depth = depth + 1;
                childNode.connectionMatches = matches;
                childNode.role = "CHILD_ACCEPTED";
            } else if (childNode.connectionMatches.isEmpty() && !matches.isEmpty()) {
                childNode.connectionMatches = matches;
            }
            directChildIds.add(childNode.id);
        }

        session.expansionCalls.add(new ExpansionCall(
                session.expansionCalls.size() + 1,
                parentNode.id,
                depth,
                startIndex,
                pieces.size(),
                directChildIds
        ));
    }

    public static void end(ServerLevel level, JigsawBlockEntity anchor, int levels, boolean keepJigsaws) {
        Deque<Session> stack = SESSIONS.get();
        if (stack.isEmpty()) {
            append("[WARN] Jigsaw generate RETURN observed without matching HEAD.\n");
            return;
        }

        Session session = stack.pop();
        rememberCompletedCollisionBoxes(level, session);
        append("[FINALIZE BEGIN #" + session.eventId + "] pieces="
                + session.piecesById.size() + System.lineSeparator());
        publishDebugSnapshotSafely(session, "finalize_begin");
        try {
        BlockPos anchorPos = session.anchorPos;
        Map<Long, JigsawInfo> after = snapshotNearbyJigsaws(level, anchorPos);

        List<JigsawInfo> added = new ArrayList<>();
        List<JigsawInfo> removed = new ArrayList<>();
        List<ChangedJigsaw> changed = new ArrayList<>();

        for (Map.Entry<Long, JigsawInfo> entry : after.entrySet()) {
            JigsawInfo oldInfo = session.before.get(entry.getKey());
            if (oldInfo == null) {
                added.add(entry.getValue());
            } else if (!oldInfo.equals(entry.getValue())) {
                changed.add(new ChangedJigsaw(oldInfo, entry.getValue()));
            }
        }
        for (Map.Entry<Long, JigsawInfo> entry : session.before.entrySet()) {
            if (!after.containsKey(entry.getKey())) {
                removed.add(entry.getValue());
            }
        }

        Comparator<JigsawInfo> byPos = Comparator
                .comparingInt((JigsawInfo info) -> info.y)
                .thenComparingInt(info -> info.z)
                .thenComparingInt(info -> info.x);
        added.sort(byPos);
        removed.sort(byPos);
        changed.sort(Comparator.comparingInt((ChangedJigsaw c) -> c.after.y)
                .thenComparingInt(c -> c.after.z)
                .thenComparingInt(c -> c.after.x));

        String generationTree = buildGenerationTree(session);
        JigsawDebugState.setLatestGenerationTree(generationTree);

        StringBuilder out = new StringBuilder(32768);
        out.append(System.lineSeparator());
        out.append("######################################################################\n");
        out.append("JIGSAW GENERATE #").append(session.eventId).append('\n');
        out.append("start_time      = ").append(session.startedAt).append('\n');
        out.append("end_time        = ").append(Instant.now()).append('\n');
        out.append("dimension       = ").append(level.dimension()).append('\n');
        out.append("anchor_pos      = ").append(posString(anchorPos)).append('\n');
        out.append("levels          = ").append(session.levels).append('\n');
        out.append("keep_jigsaws    = ").append(session.keepJigsaws).append('\n');
        out.append("generation_type_requested = ").append(session.requestedGenerationMode).append('\n');
        out.append("generation_type_effective = ").append(session.generationMode).append('\n');
        out.append("generation_mode = ").append(session.generationMode).append('\n');
        out.append("mode_resolution  = ")
                .append(session.modeResolution.isBlank() ? "<none>" : session.modeResolution)
                .append('\n');
        out.append("source_nbt_key   = ").append(session.sourceKey).append('\n');
        out.append("jigsaw_coordinate_space = transformed_planning_world_after_piece_terrain_offset_before_final_place_processors\n");
        out.append("anchor_before   = ").append(session.anchorBefore).append('\n');
        out.append("anchor_state_before = ").append(session.anchorStateBefore).append('\n');
        out.append("anchor_state_after  = ").append(level.getBlockState(anchorPos)).append('\n');
        out.append("scan_before_count   = ").append(session.before.size()).append('\n');
        out.append("scan_after_count    = ").append(after.size()).append('\n');
        out.append("added_jigsaws       = ").append(added.size()).append('\n');
        out.append("removed_jigsaws     = ").append(removed.size()).append('\n');
        out.append("changed_jigsaws     = ").append(changed.size()).append('\n');
        out.append("traced_pieces       = ").append(session.piecesById.size()).append('\n');
        out.append("expansion_calls     = ").append(session.expansionCalls.size()).append('\n');

        out.append("\n=== GENERATION TREE ===\n");
        out.append(generationTree).append('\n');

        out.append("\n=== INTERNAL PIECE TRACE ===\n");
        if (session.piecesById.isEmpty()) {
            out.append("<no JigsawPlacement.Placer trace captured>\n");
        } else {
            for (PieceNode node : session.piecesById.values()) {
                out.append("\nPIECE #").append(node.id).append('\n');
                out.append("role               = ").append(node.role).append('\n');
                out.append("depth              = ").append(node.depth).append('\n');
                out.append("parent_piece       = ")
                        .append(node.parentPieceId == null
                                ? (session.generationMode == JigsawGenerationMode.Mode.SIMULATE_NATURAL
                                        ? "<natural source / none>"
                                        : "<manual anchor / none>")
                                : "#" + node.parentPieceId)
                        .append('\n');
                out.append("template_nbt       = ").append(node.templateId).append('\n');
                out.append("element_type       = ").append(node.elementType).append('\n');
                out.append("projection         = ").append(node.projection).append('\n');
                out.append("piece_position     = ").append(posString(node.position)).append('\n');
                out.append("piece_rotation     = ").append(node.rotation).append('\n');
                out.append("piece_bounding_box = ").append(node.boundingBox).append('\n');
                out.append("ground_level_delta = ").append(node.groundLevelDelta).append('\n');
                out.append("expansion_observed = ").append(node.expansionObserved).append('\n');

                if (node.id == session.rootPieceId) {
                    out.append("root_origin        = ")
                            .append(session.generationMode == JigsawGenerationMode.Mode.SIMULATE_NATURAL
                                    ? "NATURAL_SOURCE_ROOT"
                                    : "MANUAL_NAMED_START_SELECTOR")
                            .append('\n');
                    if (session.generationMode == JigsawGenerationMode.Mode.GAME_DEFAULT) {
                        out.append("connection_from    = <none; manual selector is not an attachment>\n");
                        out.append("manual_start_selector_is_connection = false\n");
                        out.append("manual_start_selector = ");
                        if (session.manualSelectedRootJigsaw == null) {
                            out.append("<not resolved>\n");
                        } else {
                            out.append('\n').append(jigsawTemplateInfoPretty(
                                    session.manualSelectedRootJigsaw,
                                    "  "
                            ));
                        }
                    }
                } else if (node.parentPieceId != null) {
                    out.append("connection_from    = PIECE #").append(node.parentPieceId).append('\n');
                }

                out.append("connection_matches = ").append(node.connectionMatches.size()).append('\n');
                if (node.connectionMatches.isEmpty()) {
                    out.append("  <no exact attachable Jigsaw pair reconstructed>\n");
                } else {
                    int matchIndex = 1;
                    for (ConnectionMatch match : node.connectionMatches) {
                        out.append("  MATCH #").append(matchIndex++).append('\n');
                        out.append(match.pretty("    "));
                    }
                }
            }
        }

        out.append("\n=== EXPANSION CALL ORDER ===\n");
        if (session.expansionCalls.isEmpty()) {
            out.append("<none>\n");
        } else {
            for (ExpansionCall call : session.expansionCalls) {
                out.append("CALL #").append(call.callIndex)
                        .append(" parent_piece=#").append(call.parentPieceId)
                        .append(" parent_depth=").append(call.parentDepth)
                        .append(" pieces_before=").append(call.piecesBefore)
                        .append(" pieces_after=").append(call.piecesAfter)
                        .append(" direct_children=").append(call.directChildIds)
                        .append('\n');
            }
        }

        out.append("\n--- ADDED JIGSAWS (new after generation) ---\n");
        if (added.isEmpty()) {
            out.append("<none>\n");
        } else {
            for (JigsawInfo info : added) {
                out.append(info.pretty("+ "));
            }
        }

        out.append("\n--- REMOVED JIGSAWS (present before, absent after) ---\n");
        if (removed.isEmpty()) {
            out.append("<none>\n");
        } else {
            for (JigsawInfo info : removed) {
                out.append(info.pretty("- "));
            }
        }

        out.append("\n--- CHANGED JIGSAWS ---\n");
        if (changed.isEmpty()) {
            out.append("<none>\n");
        } else {
            for (ChangedJigsaw c : changed) {
                out.append("* BEFORE\n").append(c.before.pretty("    "));
                out.append("  AFTER\n").append(c.after.pretty("    "));
            }
        }

        out.append("######################################################################\n");
        append(out.toString());
        } catch (RuntimeException e) {
            append("[FINALIZE ERROR #" + session.eventId + "] type="
                    + e.getClass().getName() + " message=" + String.valueOf(e.getMessage())
                    + System.lineSeparator());
            JigsawLoggerMod.LOGGER.error(
                    "Failed to finalize Jigsaw event #{} after live snapshot publication",
                    session.eventId,
                    e
            );
        }
    }

    /**
     * World collision history is independent of the diagnostic log. Remember
     * all completed trace Pieces for both generation modes so future
     * simulated-natural runs cannot intrude into them.
     */
    private static void rememberCompletedCollisionBoxes(ServerLevel level, Session session) {
        List<BoundingBox> completed = new ArrayList<>();
        if (session.startingTemplate != null) {
            completed.add(boundingBox(session.startingTemplate.box()));
        }
        for (PieceNode node : session.piecesById.values()) {
            completed.add(node.piece.getBoundingBox());
        }
        PersistentCollisionData.get(level).remember(completed);
    }

    /**
     * Render data must not depend on the much larger end-of-event text report.
     * A logging/scan failure is diagnostic only and must never break vanilla
     * generation or discard already accepted Piece relationships.
     */
    private static void publishDebugSnapshotSafely(Session session, String stage) {
        try {
            JigsawDebugState.publishSnapshot(buildDebugSnapshot(session));
        } catch (RuntimeException e) {
            append("[SNAPSHOT ERROR #" + session.eventId + "] stage=" + stage
                    + " type=" + e.getClass().getName()
                    + " message=" + String.valueOf(e.getMessage())
                    + System.lineSeparator());
            JigsawLoggerMod.LOGGER.error(
                    "Failed to publish Jigsaw debug snapshot for event #{} at {}",
                    session.eventId,
                    stage,
                    e
            );
        }
    }

    private static Session currentSession() {
        Deque<Session> stack = SESSIONS.get();
        return stack.isEmpty() ? null : stack.peek();
    }

    /**
     * Returns the newest source Piece containing the operated Jigsaw. Command
     * placements are checked first, followed by every Piece in the three
     * current-session debug trees. This makes a generated child NBT usable as
     * a simulated-natural source without resurrecting old debug regions after
     * the world is re-entered.
     */
    private static PlacedTemplate findStartingTemplate(ServerLevel level, BlockPos anchorPos) {
        String dimension = level.dimension().identifier().toString();
        synchronized (PLACED_TEMPLATES) {
            Iterator<PlacedTemplate> iterator = PLACED_TEMPLATES.descendingIterator();
            while (iterator.hasNext()) {
                PlacedTemplate candidate = iterator.next();
                ServerLevel candidateLevel = candidate.levelReference().get();
                if (candidateLevel == null) {
                    iterator.remove();
                    continue;
                }
                if (candidateLevel == level
                        && candidate.dimension().equals(dimension)
                        && contains(candidate.box(), anchorPos)) {
                    return candidate;
                }
            }
        }

        List<JigsawDebugState.GenerationSnapshot> snapshots = JigsawDebugState.getSnapshots();
        for (int snapshotIndex = snapshots.size() - 1; snapshotIndex >= 0; snapshotIndex--) {
            JigsawDebugState.GenerationSnapshot snapshot = snapshots.get(snapshotIndex);
            if (!snapshot.dimension().equals(dimension)) {
                continue;
            }
            JigsawDebugState.Piece best = null;
            long bestVolume = Long.MAX_VALUE;
            for (JigsawDebugState.Piece piece : snapshot.pieces()) {
                if (!contains(piece.box(), anchorPos)) {
                    continue;
                }
                long volume = boxVolume(piece.box());
                if (best == null
                        || volume < bestVolume
                        || (volume == bestVolume && piece.depth() > best.depth())) {
                    best = piece;
                    bestVolume = volume;
                }
            }
            if (best != null && !best.templateId().startsWith("<")) {
                return new PlacedTemplate(
                        best.templateId(),
                        new WeakReference<>(level),
                        dimension,
                        best.box()
                );
            }
        }
        return null;
    }

    private static long boxVolume(JigsawDebugState.Box box) {
        return (long) (box.maxX() - box.minX() + 1)
                * (box.maxY() - box.minY() + 1)
                * (box.maxZ() - box.minZ() + 1);
    }

    private static String sourceKey(PlacedTemplate placed) {
        JigsawDebugState.Box box = placed.box();
        return placed.dimension() + "|nbt|" + placed.templateId()
                + "|" + box.minX() + "," + box.minY() + "," + box.minZ()
                + "|" + box.maxX() + "," + box.maxY() + "," + box.maxZ();
    }

    private static String sourceKey(PlacedTemplate placed, String dimension, BlockPos pos) {
        if (placed != null) {
            return sourceKey(placed);
        }
        return dimension + "|jigsaw|"
                + pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    /**
     * Resolves the newest command-placed NBT containing the operated Jigsaw and
     * snapshots its actual transformed Jigsaw block entities. Those world-space
     * entries let simulated-natural generation support command rotation and
     * mirror without reconstructing either transform.
     */
    public static Optional<NaturalSource> findNaturalSource(ServerLevel level, BlockPos anchorPos) {
        PlacedTemplate placed = findStartingTemplate(level, anchorPos);
        String templateId;
        BoundingBox box;
        boolean restoredFromPersistentCollision;
        if (placed != null) {
            templateId = placed.templateId();
            box = boundingBox(placed.box());
            restoredFromPersistentCollision = false;
        } else {
            Optional<BoundingBox> persistedBox = PersistentCollisionData.get(level)
                    .smallestContaining(anchorPos);
            if (persistedBox.isEmpty()) {
                return Optional.empty();
            }
            templateId = "nbt-debugger:persisted_piece";
            box = persistedBox.get();
            restoredFromPersistentCollision = true;
        }

        List<StructureTemplate.JigsawBlockInfo> jigsaws = snapshotJigsawsInside(level, box);
        if (jigsaws.stream().noneMatch(info -> info.info().pos().equals(anchorPos))) {
            return Optional.empty();
        }
        return Optional.of(new NaturalSource(
                templateId,
                box,
                jigsaws,
                restoredFromPersistentCollision
        ));
    }

    private static List<StructureTemplate.JigsawBlockInfo> snapshotJigsawsInside(
            ServerLevel level,
            BoundingBox box
    ) {
        List<StructureTemplate.JigsawBlockInfo> result = new ArrayList<>();
        int minChunkX = box.minX() >> 4;
        int maxChunkX = box.maxX() >> 4;
        int minChunkZ = box.minZ() >> 4;
        int maxChunkZ = box.maxZ() >> 4;

        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
                if (chunk == null) {
                    continue;
                }
                for (BlockEntity blockEntity : chunk.getBlockEntities().values()) {
                    if (!(blockEntity instanceof JigsawBlockEntity jigsaw)) {
                        continue;
                    }
                    BlockPos pos = jigsaw.getBlockPos();
                    if (!box.isInside(pos)) {
                        continue;
                    }
                    result.add(new StructureTemplate.JigsawBlockInfo(
                            new StructureTemplate.StructureBlockInfo(pos, jigsaw.getBlockState(), null),
                            jigsaw.getJoint(),
                            jigsaw.getName(),
                            jigsaw.getPool(),
                            jigsaw.getTarget(),
                            jigsaw.getPlacementPriority(),
                            jigsaw.getSelectionPriority()
                    ));
                }
            }
        }
        result.sort(Comparator
                .comparingInt((StructureTemplate.JigsawBlockInfo info) -> info.info().pos().getY())
                .thenComparingInt(info -> info.info().pos().getZ())
                .thenComparingInt(info -> info.info().pos().getX()));
        return result;
    }

    private static boolean contains(JigsawDebugState.Box box, BlockPos pos) {
        return pos.getX() >= box.minX() && pos.getX() <= box.maxX()
                && pos.getY() >= box.minY() && pos.getY() <= box.maxY()
                && pos.getZ() >= box.minZ() && pos.getZ() <= box.maxZ();
    }

    private static void resolveManualRootSelection(
            Session session,
            PoolElementStructurePiece root,
            StructureTemplateManager structureTemplateManager
    ) {
        List<StructureTemplate.JigsawBlockInfo> rootJigsaws = jigsawsForPiece(root, structureTemplateManager);
        ManualRootSelection captured = session.manualRootSelection;
        if (captured != null) {
            BlockPos exactPosition = root.getPosition().offset(
                    captured.transformedOffset().getX(),
                    captured.transformedOffset().getY(),
                    captured.transformedOffset().getZ()
            );
            for (StructureTemplate.JigsawBlockInfo rootJigsaw : rootJigsaws) {
                if (rootJigsaw.info().pos().equals(exactPosition)
                        && rootJigsaw.name().equals(captured.requestedName())) {
                    session.manualSelectedRootJigsaw = rootJigsaw;
                    return;
                }
            }
        }
    }

    private static List<ConnectionMatch> findPieceConnectionMatches(
            PoolElementStructurePiece parent,
            PoolElementStructurePiece child,
            StructureTemplateManager structureTemplateManager
    ) {
        List<ConnectionMatch> result = new ArrayList<>();
        List<StructureTemplate.JigsawBlockInfo> parentJigsaws = jigsawsForPiece(parent, structureTemplateManager);
        List<StructureTemplate.JigsawBlockInfo> childJigsaws = jigsawsForPiece(child, structureTemplateManager);

        for (StructureTemplate.JigsawBlockInfo parentJigsaw : parentJigsaws) {
            Direction front = JigsawBlock.getFrontFacing(parentJigsaw.info().state());
            BlockPos expectedChildPos = parentJigsaw.info().pos().relative(front);

            for (StructureTemplate.JigsawBlockInfo childJigsaw : childJigsaws) {
                if (!childJigsaw.info().pos().equals(expectedChildPos)) {
                    continue;
                }
                if (JigsawBlock.canAttach(parentJigsaw, childJigsaw)) {
                    result.add(new ConnectionMatch("PARENT_PIECE", "CHILD_PIECE", parentJigsaw, childJigsaw));
                }
            }
        }
        if (!result.isEmpty()) {
            return result;
        }

        // TERRAIN_MATCHING can vertically project the two placed blocks even
        // though vanilla accepted the pair in planning space. Preserve the
        // same connector column and canAttach contract, selecting only the
        // smallest vertical correction instead of dropping the connection.
        ConnectionMatch best = null;
        int bestVerticalDelta = Integer.MAX_VALUE;
        for (StructureTemplate.JigsawBlockInfo parentJigsaw : parentJigsaws) {
            Direction front = JigsawBlock.getFrontFacing(parentJigsaw.info().state());
            BlockPos expectedChildPos = parentJigsaw.info().pos().relative(front);
            for (StructureTemplate.JigsawBlockInfo childJigsaw : childJigsaws) {
                BlockPos childPos = childJigsaw.info().pos();
                if (expectedChildPos.getX() != childPos.getX()
                        || expectedChildPos.getZ() != childPos.getZ()
                        || !JigsawBlock.canAttach(parentJigsaw, childJigsaw)) {
                    continue;
                }
                int verticalDelta = Math.abs(expectedChildPos.getY() - childPos.getY());
                if (verticalDelta < bestVerticalDelta) {
                    bestVerticalDelta = verticalDelta;
                    best = new ConnectionMatch(
                            "PARENT_PIECE",
                            "CHILD_PIECE",
                            parentJigsaw,
                            childJigsaw,
                            "terrain_projection_vertical_delta="
                                    + (childPos.getY() - expectedChildPos.getY())
                    );
                }
            }
        }
        return best == null ? List.of() : List.of(best);
    }

    /** Uses the reciprocal junctions written immediately before List.add. */
    private static List<ConnectionMatch> findAcceptedConnectionMatches(
            PoolElementStructurePiece parent,
            PoolElementStructurePiece child,
            StructureTemplateManager structureTemplateManager
    ) {
        List<JigsawJunction> parentJunctions = parent.getJunctions();
        List<JigsawJunction> childJunctions = child.getJunctions();
        if (parentJunctions.isEmpty() || childJunctions.isEmpty()) {
            return findPieceConnectionMatches(parent, child, structureTemplateManager);
        }

        JigsawJunction parentJunction = parentJunctions.get(parentJunctions.size() - 1);
        JigsawJunction childJunction = childJunctions.get(childJunctions.size() - 1);
        List<StructureTemplate.JigsawBlockInfo> parentJigsaws = jigsawsForPiece(parent, structureTemplateManager);
        List<StructureTemplate.JigsawBlockInfo> childJigsaws = jigsawsForPiece(child, structureTemplateManager);

        ConnectionMatch best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (StructureTemplate.JigsawBlockInfo parentJigsaw : parentJigsaws) {
            BlockPos sourcePos = parentJigsaw.info().pos();
            if (sourcePos.getX() != childJunction.getSourceX()
                    || sourcePos.getZ() != childJunction.getSourceZ()) {
                continue;
            }
            BlockPos expectedTarget = sourcePos.relative(JigsawBlock.getFrontFacing(parentJigsaw.info().state()));
            for (StructureTemplate.JigsawBlockInfo childJigsaw : childJigsaws) {
                BlockPos targetPos = childJigsaw.info().pos();
                if (targetPos.getX() != parentJunction.getSourceX()
                        || targetPos.getZ() != parentJunction.getSourceZ()
                        || !JigsawBlock.canAttach(parentJigsaw, childJigsaw)) {
                    continue;
                }
                int distance = Math.abs(expectedTarget.getY() - targetPos.getY());
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = new ConnectionMatch(
                            "PARENT_PIECE",
                            "CHILD_PIECE",
                            parentJigsaw,
                            childJigsaw,
                            "captured_at_vanilla_acceptance=true"
                    );
                }
            }
        }
        if (best != null) {
            return List.of(best);
        }
        return findPieceConnectionMatches(parent, child, structureTemplateManager);
    }

    private static List<StructureTemplate.JigsawBlockInfo> jigsawsForPiece(
            PoolElementStructurePiece piece,
            StructureTemplateManager structureTemplateManager
    ) {
        List<StructureTemplate.JigsawBlockInfo> list = new ArrayList<>(
                piece.getElement().getShuffledJigsawBlocks(
                        structureTemplateManager,
                        piece.getPosition(),
                        piece.getRotation(),
                        RandomSource.create(0L)
                )
        );
        list.sort(Comparator
                .comparingInt((StructureTemplate.JigsawBlockInfo info) -> info.info().pos().getY())
                .thenComparingInt(info -> info.info().pos().getZ())
                .thenComparingInt(info -> info.info().pos().getX()));
        return list;
    }

    private static String templateId(StructurePoolElement element) {
        if (element instanceof NaturalJigsawGenerator.PlacedSourcePoolElement source) {
            return source.templateId();
        }
        if (element instanceof SinglePoolElement single) {
            try {
                return single.getTemplateLocation().toString();
            } catch (RuntimeException e) {
                return "<single-pool-element-with-inline-template> " + single;
            }
        }
        return "<" + element.getClass().getSimpleName() + "> " + element;
    }

    private static Map<Long, JigsawInfo> snapshotNearbyJigsaws(ServerLevel level, BlockPos center) {
        Map<Long, JigsawInfo> result = new LinkedHashMap<>();
        int minChunkX = (center.getX() - SCAN_RADIUS_XZ) >> 4;
        int maxChunkX = (center.getX() + SCAN_RADIUS_XZ) >> 4;
        int minChunkZ = (center.getZ() - SCAN_RADIUS_XZ) >> 4;
        int maxChunkZ = (center.getZ() + SCAN_RADIUS_XZ) >> 4;

        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
                if (chunk == null) {
                    continue;
                }
                for (BlockEntity blockEntity : chunk.getBlockEntities().values()) {
                    if (!(blockEntity instanceof JigsawBlockEntity jigsaw)) {
                        continue;
                    }
                    BlockPos pos = jigsaw.getBlockPos();
                    if (Math.abs(pos.getX() - center.getX()) > SCAN_RADIUS_XZ
                            || Math.abs(pos.getZ() - center.getZ()) > SCAN_RADIUS_XZ
                            || Math.abs(pos.getY() - center.getY()) > SCAN_RADIUS_Y) {
                        continue;
                    }
                    result.put(pos.asLong(), describe(jigsaw));
                }
            }
        }
        return result;
    }

    private static JigsawInfo describe(JigsawBlockEntity jigsaw) {
        BlockPos pos = jigsaw.getBlockPos();
        return new JigsawInfo(
                pos.getX(), pos.getY(), pos.getZ(),
                jigsaw.getBlockState().toString(),
                String.valueOf(jigsaw.getName()),
                String.valueOf(jigsaw.getTarget()),
                String.valueOf(jigsaw.getPool()),
                jigsaw.getFinalState(),
                String.valueOf(jigsaw.getJoint()),
                jigsaw.getSelectionPriority(),
                jigsaw.getPlacementPriority()
        );
    }

    private static String buildGenerationTree(Session session) {
        if (session.rootPieceId == null || session.piecesById.isEmpty()) {
            return "尚未捕获到生成树。";
        }

        Map<Integer, List<Integer>> childrenByParent = new LinkedHashMap<>();
        for (PieceNode node : session.piecesById.values()) {
            if (node.parentPieceId != null) {
                childrenByParent.computeIfAbsent(node.parentPieceId, k -> new ArrayList<>()).add(node.id);
            }
        }

        StringBuilder out = new StringBuilder();
        out.append(session.generationMode == JigsawGenerationMode.Mode.SIMULATE_NATURAL
                ? "模拟自然的起始 NBT\n"
                : "手动点击的 Jigsaw\n");
        PieceNode root = session.piecesById.get(session.rootPieceId);
        appendPieceTree(out, root, childrenByParent, "", true);
        return out.toString().stripTrailing();
    }

    /**
     * Exports the already-captured trace as immutable render data. This does
     * not change the log text or the generation process; it only makes the
     * latest Piece bounds and accepted Jigsaw pairs available to the client.
     */
    private static JigsawDebugState.GenerationSnapshot buildDebugSnapshot(Session session) {
        boolean includePlacedParent = session.startingTemplate != null
                && session.generationMode == JigsawGenerationMode.Mode.GAME_DEFAULT;
        int initialCapacity = session.piecesById.size() + (includePlacedParent ? 1 : 0);
        List<JigsawDebugState.Piece> pieces = new ArrayList<>(initialCapacity);
        List<JigsawDebugState.JigsawConnection> connections = new ArrayList<>();

        if (includePlacedParent) {
            pieces.add(new JigsawDebugState.Piece(
                    STARTING_TEMPLATE_PIECE_ID,
                    session.startingTemplate.templateId(),
                    -1,
                    null,
                    session.startingTemplate.box()
            ));
        }

        for (PieceNode node : session.piecesById.values()) {
            boolean rootPiece = session.rootPieceId != null && node.id == session.rootPieceId;
            int debugPieceId = debugPieceId(session, node.id);
            Integer debugParentId;
            if (rootPiece) {
                // In simulated-natural mode the source NBT is the real root,
                // so it deliberately has no parent. Do not express this as a
                // ternary mixing int and Integer: Java would unbox the null
                // branch before assigning it back to Integer.
                debugParentId = includePlacedParent
                        ? Integer.valueOf(STARTING_TEMPLATE_PIECE_ID)
                        : null;
            } else {
                debugParentId = debugPieceId(session, node.parentPieceId);
            }

            pieces.add(new JigsawDebugState.Piece(
                    debugPieceId,
                    node.templateId,
                    node.depth,
                    debugParentId,
                    node.debugBox
            ));

            if (!rootPiece && node.parentPieceId == null) {
                continue;
            }

            Integer sourcePieceId;
            if (rootPiece) {
                sourcePieceId = includePlacedParent
                        ? Integer.valueOf(STARTING_TEMPLATE_PIECE_ID)
                        : null;
            } else {
                sourcePieceId = debugPieceId(session, node.parentPieceId);
            }
            for (ConnectionMatch match : node.connectionMatches) {
                BlockPos sourcePos = match.source().info().pos();
                BlockPos targetPos = match.target().info().pos();
                connections.add(new JigsawDebugState.JigsawConnection(
                        sourcePieceId,
                        debugPieceId,
                        new JigsawDebugState.Point(sourcePos.getX(), sourcePos.getY(), sourcePos.getZ()),
                        new JigsawDebugState.Point(targetPos.getX(), targetPos.getY(), targetPos.getZ())
                ));
            }
        }

        return new JigsawDebugState.GenerationSnapshot(
                DEBUG_SNAPSHOT_COUNTER.incrementAndGet(),
                session.sourceKey,
                session.dimension,
                pieces,
                connections
        );
    }

    /**
     * The command-placement preview uses ID 0 for its source NBT. In simulated
     * natural mode that same source later becomes trace root #1; keep its debug
     * ID stable so an existing pin survives preview -> generated-tree update.
     */
    private static Integer debugPieceId(Session session, Integer tracePieceId) {
        if (tracePieceId == null) {
            return null;
        }
        if (session.generationMode == JigsawGenerationMode.Mode.SIMULATE_NATURAL
                && session.rootPieceId != null
                && tracePieceId.equals(session.rootPieceId)) {
            return STARTING_TEMPLATE_PIECE_ID;
        }
        return tracePieceId;
    }

    private static JigsawDebugState.Box debugBox(BoundingBox box) {
        return new JigsawDebugState.Box(
                box.minX(), box.minY(), box.minZ(),
                box.maxX(), box.maxY(), box.maxZ()
        );
    }

    private static BoundingBox boundingBox(JigsawDebugState.Box box) {
        return new BoundingBox(
                box.minX(), box.minY(), box.minZ(),
                box.maxX(), box.maxY(), box.maxZ()
        );
    }

    private static void appendPieceTree(
            StringBuilder out,
            PieceNode node,
            Map<Integer, List<Integer>> childrenByParent,
            String prefix,
            boolean isLast
    ) {
        String branch = prefix.isEmpty() ? "└─ " : (isLast ? "└─ " : "├─ " );
        out.append(prefix).append(branch)
                .append("Piece #").append(node.id)
                .append("  depth " ).append(node.depth)
                .append('\n');
        out.append(prefix).append(isLast ? "   " : "│  " )
                .append(shortTemplateName(node.templateId))
                .append('\n');

        List<Integer> children = childrenByParent.getOrDefault(node.id, List.of());
        String childPrefix = prefix + (isLast ? "   " : "│  " );
        for (int i = 0; i < children.size(); i++) {
            Integer childId = children.get(i);
            PieceNode child = node.owner.piecesById.get(childId);
            if (child != null) {
                appendPieceTree(out, child, childrenByParent, childPrefix, i == children.size() - 1);
            }
        }
    }

    private static String shortTemplateName(String templateId) {
        if (templateId == null || templateId.isBlank()) {
            return "<unknown>";
        }
        int slash = templateId.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < templateId.length()) {
            return templateId.substring(slash + 1);
        }
        int colon = templateId.lastIndexOf(':');
        if (colon >= 0 && colon + 1 < templateId.length()) {
            return templateId.substring(colon + 1);
        }
        return templateId;
    }

    private static String posString(BlockPos pos) {
        return "(" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ")";
    }

    private static synchronized void append(String text) {
        try {
            Files.createDirectories(LOG_DIR);
            Files.writeString(
                    LATEST_LOG,
                    text,
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND,
                    StandardOpenOption.WRITE
            );
        } catch (IOException e) {
            JigsawLoggerMod.LOGGER.error("Failed to append Jigsaw log {}", LATEST_LOG, e);
        }
    }

    private static final class Session {
        final int eventId;
        final Instant startedAt;
        final BlockPos anchorPos;
        final int levels;
        final boolean keepJigsaws;
        final JigsawInfo anchorBefore;
        final String anchorStateBefore;
        final Map<Long, JigsawInfo> before;
        final StructureTemplate.JigsawBlockInfo anchorTemplateInfo;
        final PlacedTemplate startingTemplate;
        final String dimension;
        final String sourceKey;
        final JigsawGenerationMode.Mode requestedGenerationMode;
        JigsawGenerationMode.Mode generationMode;
        String modeResolution = "";

        final IdentityHashMap<PoolElementStructurePiece, PieceNode> piecesByIdentity = new IdentityHashMap<>();
        final LinkedHashMap<Integer, PieceNode> piecesById = new LinkedHashMap<>();
        final Deque<ExpansionFrame> expansionStack = new ArrayDeque<>();
        final List<ExpansionCall> expansionCalls = new ArrayList<>();
        Integer rootPieceId;
        ManualRootSelection manualRootSelection;
        StructureTemplate.JigsawBlockInfo manualSelectedRootJigsaw;
        int nextPieceId = 1;

        Session(
                int eventId,
                Instant startedAt,
                BlockPos anchorPos,
                int levels,
                boolean keepJigsaws,
                JigsawInfo anchorBefore,
                String anchorStateBefore,
                Map<Long, JigsawInfo> before,
                StructureTemplate.JigsawBlockInfo anchorTemplateInfo,
                PlacedTemplate startingTemplate,
                String dimension,
                String sourceKey,
                JigsawGenerationMode.Mode generationMode
        ) {
            this.eventId = eventId;
            this.startedAt = startedAt;
            this.anchorPos = anchorPos.immutable();
            this.levels = levels;
            this.keepJigsaws = keepJigsaws;
            this.anchorBefore = anchorBefore;
            this.anchorStateBefore = anchorStateBefore;
            this.before = before;
            this.anchorTemplateInfo = anchorTemplateInfo;
            this.startingTemplate = startingTemplate;
            this.dimension = dimension;
            this.sourceKey = sourceKey;
            this.requestedGenerationMode = generationMode == null
                    ? JigsawGenerationMode.Mode.GAME_DEFAULT
                    : generationMode;
            this.generationMode = this.requestedGenerationMode;
        }

        PieceNode ensurePiece(PoolElementStructurePiece piece, int depth) {
            PieceNode existing = piecesByIdentity.get(piece);
            if (existing != null) {
                existing.depth = depth;
                return existing;
            }

            StructurePoolElement element = piece.getElement();
            PieceNode created = new PieceNode(
                    this,
                    nextPieceId++,
                    piece,
                    depth,
                    templateId(element),
                    element.getClass().getName(),
                    String.valueOf(element.getProjection()),
                    piece.getPosition().immutable(),
                    String.valueOf(piece.getRotation()),
                    String.valueOf(piece.getBoundingBox()),
                    debugBox(piece.getBoundingBox()),
                    piece.getGroundLevelDelta()
            );
            piecesByIdentity.put(piece, created);
            piecesById.put(created.id, created);
            return created;
        }
    }

    private static final class PieceNode {
        final Session owner;
        final int id;
        final PoolElementStructurePiece piece;
        int depth;
        Integer parentPieceId;
        String role = "DISCOVERED";
        final String templateId;
        final String elementType;
        final String projection;
        final BlockPos position;
        final String rotation;
        final String boundingBox;
        final JigsawDebugState.Box debugBox;
        final int groundLevelDelta;
        boolean expansionObserved;
        List<ConnectionMatch> connectionMatches = List.of();

        PieceNode(
                Session owner,
                int id,
                PoolElementStructurePiece piece,
                int depth,
                String templateId,
                String elementType,
                String projection,
                BlockPos position,
                String rotation,
                String boundingBox,
                JigsawDebugState.Box debugBox,
                int groundLevelDelta
        ) {
            this.owner = owner;
            this.id = id;
            this.piece = piece;
            this.depth = depth;
            this.templateId = templateId;
            this.elementType = elementType;
            this.projection = projection;
            this.position = position;
            this.rotation = rotation;
            this.boundingBox = boundingBox;
            this.debugBox = debugBox;
            this.groundLevelDelta = groundLevelDelta;
        }
    }

    private record ExpansionFrame(PoolElementStructurePiece sourcePiece, int depth, int piecesSizeBefore) {
    }

    private record ParentCandidate(PieceNode parent, List<ConnectionMatch> matches) {
    }

    private record ExpansionCall(
            int callIndex,
            int parentPieceId,
            int parentDepth,
            int piecesBefore,
            int piecesAfter,
            List<Integer> directChildIds
    ) {
    }

    private record ChangedJigsaw(JigsawInfo before, JigsawInfo after) {
    }

    private record PlacedTemplate(
            String templateId,
            WeakReference<ServerLevel> levelReference,
            String dimension,
            JigsawDebugState.Box box
    ) {
    }

    /** Immutable input used by the simulated-natural generator. */
    public record NaturalSource(
            String templateId,
            BoundingBox boundingBox,
            List<StructureTemplate.JigsawBlockInfo> jigsaws,
            boolean restoredFromPersistentCollision
    ) {
        public NaturalSource {
            boundingBox = new BoundingBox(
                    boundingBox.minX(), boundingBox.minY(), boundingBox.minZ(),
                    boundingBox.maxX(), boundingBox.maxY(), boundingBox.maxZ()
            );
            jigsaws = List.copyOf(jigsaws);
        }

        @Override
        public BoundingBox boundingBox() {
            return new BoundingBox(
                    boundingBox.minX(), boundingBox.minY(), boundingBox.minZ(),
                    boundingBox.maxX(), boundingBox.maxY(), boundingBox.maxZ()
            );
        }
    }

    private record ManualRootSelection(Identifier requestedName, BlockPos transformedOffset) {
    }

    private record ConnectionMatch(
            String sourceLabel,
            String targetLabel,
            StructureTemplate.JigsawBlockInfo source,
            StructureTemplate.JigsawBlockInfo target,
            String notes
    ) {
        ConnectionMatch(String sourceLabel, String targetLabel, StructureTemplate.JigsawBlockInfo source, StructureTemplate.JigsawBlockInfo target) {
            this(sourceLabel, targetLabel, source, target, "");
        }

        String pretty(String prefix) {
            StringBuilder out = new StringBuilder();
            out.append(prefix).append(sourceLabel).append("_JIGSAW\n")
                    .append(jigsawTemplateInfoPretty(source, prefix + "  "))
                    .append(prefix).append(targetLabel).append("_JIGSAW\n")
                    .append(jigsawTemplateInfoPretty(target, prefix + "  "));
            if (!notes.isBlank()) {
                out.append(prefix).append("notes=").append(notes).append('\n');
            }
            return out.toString();
        }
    }

    private static String jigsawTemplateInfoPretty(StructureTemplate.JigsawBlockInfo info, String prefix) {
        Direction front = JigsawBlock.getFrontFacing(info.info().state());
        Direction top = JigsawBlock.getTopFacing(info.info().state());
        return prefix + "pos=" + posString(info.info().pos()) + "\n"
                + prefix + "state=" + info.info().state() + "\n"
                + prefix + "front=" + front + "\n"
                + prefix + "top=" + top + "\n"
                + prefix + "name=" + info.name() + "\n"
                + prefix + "target=" + info.target() + "\n"
                + prefix + "pool=" + info.pool() + "\n"
                + prefix + "joint=" + info.jointType() + "\n"
                + prefix + "selection_priority=" + info.selectionPriority() + "\n"
                + prefix + "placement_priority=" + info.placementPriority() + "\n";
    }

    private record JigsawInfo(
            int x,
            int y,
            int z,
            String blockState,
            String name,
            String target,
            String pool,
            String finalState,
            String joint,
            int selectionPriority,
            int placementPriority
    ) {
        String pretty(String prefix) {
            return prefix + "pos=(" + x + ", " + y + ", " + z + ")\n"
                    + prefix + "block_state=" + blockState + "\n"
                    + prefix + "name=" + name + "\n"
                    + prefix + "target=" + target + "\n"
                    + prefix + "pool=" + pool + "\n"
                    + prefix + "final_state=" + finalState + "\n"
                    + prefix + "joint=" + joint + "\n"
                    + prefix + "selection_priority=" + selectionPriority + "\n"
                    + prefix + "placement_priority=" + placementPriority + "\n";
        }
    }
}
