package io.github.jigsawlogger.client;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.jigsawlogger.JigsawDebugState;
import io.github.jigsawlogger.JigsawDebugState.Box;
import io.github.jigsawlogger.JigsawDebugState.GenerationSnapshot;
import io.github.jigsawlogger.JigsawDebugState.JigsawConnection;
import io.github.jigsawlogger.JigsawDebugState.Piece;
import io.github.jigsawlogger.JigsawDebugState.Point;
import io.github.jigsawlogger.JigsawGenerationMode;
import io.github.jigsawlogger.JigsawGenerationMode.Mode;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import org.joml.Vector3fc;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Client-only state and rendering for the Alt+J in-world debugger. */
public final class JigsawDebugController {
    private static final double PICK_RANGE = 512.0;
    private static final double EPSILON = 1.0E-7;

    private static final int HOVER_COLOR = 0xFFFFFFFF;
    private static final int SELECTED_COLOR = 0xFFFFD54F;
    private static final int PARENT_COLOR = 0xFF4FC3F7;
    private static final int CHILD_COLOR = 0xFF69F0AE;
    private static final int JIGSAW_COLOR = 0xFFFF3030;

    private static final int HUD_X = 8;
    private static final int HUD_Y = 8;
    private static final int MODE_BUTTON_Y = 54;
    private static final int MODE_BUTTON_WIDTH = 132;
    private static final int MODE_BUTTON_HEIGHT = 14;
    private static final int MODE_BUTTON_X = HUD_X;

    private static boolean active;
    private static PieceRef hoveredPiece;
    private static PieceRef pinnedPiece;
    private static long observedRevision;
    private static boolean modePickerOpen;

    private JigsawDebugController() {
    }

    public static boolean isActive() {
        return active;
    }

    public static void toggle(Minecraft minecraft) {
        active = !active;
        if (!active) {
            setModePickerOpen(minecraft, false);
            clearSelection();
        } else {
            observedRevision = JigsawDebugState.revision();
            updateHoveredPiece(minecraft, JigsawDebugState.getSnapshots());
        }

        minecraft.gui.hud.setOverlayMessage(
                Component.literal(active ? "NBT调试已开启" : "NBT调试已关闭")
                        .withStyle(active ? ChatFormatting.GREEN : ChatFormatting.GRAY),
                false
        );
    }

    /** Consumes debug-mode attack clicks and pins or clears a Piece. */
    public static boolean handleLeftClick(Minecraft minecraft) {
        if (!active) {
            return false;
        }

        if (modePickerOpen) {
            boolean toggledMode = handleModeButtonClick(minecraft);
            setModePickerOpen(minecraft, false);
            if (toggledMode) {
                return true;
            }
        }

        List<GenerationSnapshot> snapshots = JigsawDebugState.getSnapshots();
        synchronizeSnapshots(snapshots);
        if (!isRefValid(snapshots, hoveredPiece)) {
            updateHoveredPiece(minecraft, snapshots);
        }
        if (isRefValid(snapshots, hoveredPiece)) {
            pinnedPiece = hoveredPiece;
        } else if (pinnedPiece != null) {
            pinnedPiece = null;
        }
        return true;
    }

    /** Releases the cursor while Alt is held so the one HUD button is clickable. */
    public static void setModePickerOpen(Minecraft minecraft, boolean open) {
        boolean requested = active && open
                && minecraft.level != null
                && minecraft.player != null
                && minecraft.gui.screen() == null;
        if (modePickerOpen == requested) {
            return;
        }
        modePickerOpen = requested;
        if (modePickerOpen) {
            minecraft.mouseHandler.releaseMouse();
        } else if (minecraft.gui.screen() == null && minecraft.level != null) {
            minecraft.mouseHandler.grabMouse();
        }
    }

    /** Draws the color key and the single non-pausing generation-mode toggle. */
    public static void renderHud(GuiGraphicsExtractor graphics) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!active || minecraft.level == null || minecraft.player == null) {
            return;
        }

        String[] labels = {"母 NBT", "当前选中 NBT", "子 NBT"};
        int[] colors = {PARENT_COLOR, SELECTED_COLOR, CHILD_COLOR};
        int maxLabelWidth = 0;
        for (String label : labels) {
            maxLabelWidth = Math.max(maxLabelWidth, minecraft.font.width(label));
        }

        int squareSize = 7;
        int rowHeight = 11;
        int textX = HUD_X + squareSize + 4;
        int panelRight = Math.max(textX + maxLabelWidth + 4, MODE_BUTTON_X + MODE_BUTTON_WIDTH + 4);
        graphics.fill(HUD_X - 4, HUD_Y - 4, panelRight,
                MODE_BUTTON_Y + MODE_BUTTON_HEIGHT + 4, 0x66000000);

        for (int i = 0; i < labels.length; i++) {
            int rowY = HUD_Y + i * rowHeight;
            graphics.fill(HUD_X, rowY, HUD_X + squareSize, rowY + squareSize, colors[i]);
            graphics.text(minecraft.font, labels[i], textX, rowY - 1, 0xFFFFFFFF, true);
        }

        graphics.text(minecraft.font, "生成方式（按住 Alt 点击切换）", HUD_X, 41, 0xFFFFFFFF, true);
        renderModeButton(graphics, minecraft);
    }

    private static void renderModeButton(GuiGraphicsExtractor graphics, Minecraft minecraft) {
        boolean hovered = modePickerOpen && isMouseInside(
                minecraft, MODE_BUTTON_X, MODE_BUTTON_Y, MODE_BUTTON_WIDTH, MODE_BUTTON_HEIGHT
        );
        Mode mode = JigsawGenerationMode.current();
        int background = mode == Mode.SIMULATE_NATURAL ? 0xCC2E7D32 : 0xAA303030;
        if (hovered) {
            background = mode == Mode.SIMULATE_NATURAL ? 0xEE43A047 : 0xCC555555;
        }
        graphics.fill(MODE_BUTTON_X, MODE_BUTTON_Y,
                MODE_BUTTON_X + MODE_BUTTON_WIDTH, MODE_BUTTON_Y + MODE_BUTTON_HEIGHT, background);
        graphics.outline(MODE_BUTTON_X, MODE_BUTTON_Y,
                MODE_BUTTON_WIDTH, MODE_BUTTON_HEIGHT, 0xFFFFFFFF);
        String label = "当前：" + mode.displayName();
        int textX = MODE_BUTTON_X + (MODE_BUTTON_WIDTH - minecraft.font.width(label)) / 2;
        graphics.text(minecraft.font, label, textX, MODE_BUTTON_Y + 3, 0xFFFFFFFF, true);
    }

    private static boolean handleModeButtonClick(Minecraft minecraft) {
        if (!isMouseInside(minecraft, MODE_BUTTON_X, MODE_BUTTON_Y,
                MODE_BUTTON_WIDTH, MODE_BUTTON_HEIGHT)) {
            return false;
        }
        Mode selected = JigsawGenerationMode.toggle();
        minecraft.gui.hud.setOverlayMessage(
                Component.literal("NBT-debugger 生成方式：" + selected.displayName())
                        .withStyle(selected == Mode.SIMULATE_NATURAL
                                ? ChatFormatting.GREEN : ChatFormatting.GRAY),
                false
        );
        return true;
    }

    private static boolean isMouseInside(Minecraft minecraft, int x, int y, int width, int height) {
        double mouseX = minecraft.mouseHandler.getScaledXPos(minecraft.getWindow());
        double mouseY = minecraft.mouseHandler.getScaledYPos(minecraft.getWindow());
        return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
    }

    public static void render(LevelRenderState levelState, SubmitNodeCollector submitNodeCollector) {
        if (!active) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            clearSelection();
            return;
        }

        List<GenerationSnapshot> snapshots = JigsawDebugState.getSnapshots();
        synchronizeSnapshots(snapshots);
        updateHoveredPiece(minecraft, snapshots);

        Map<PieceRef, Highlight> highlightedPieces = collectHighlightedPieces(snapshots);
        Set<Point> highlightedJigsaws = collectHighlightedJigsaws(snapshots);
        if (highlightedPieces.isEmpty() && highlightedJigsaws.isEmpty()) {
            return;
        }

        Vec3 cameraPos = levelState.cameraRenderState.pos;
        PoseStack poseStack = new PoseStack();
        poseStack.translate(-cameraPos.x, -cameraPos.y, -cameraPos.z);
        OrderedSubmitNodeCollector collector = submitNodeCollector.order(100);
        for (Highlight highlight : highlightedPieces.values()) {
            renderPiece(collector, poseStack, levelState, highlight);
        }
        for (Point point : highlightedJigsaws) {
            renderJigsaw(collector, poseStack, point);
        }
    }

    private static Map<PieceRef, Highlight> collectHighlightedPieces(List<GenerationSnapshot> snapshots) {
        Map<PieceRef, Highlight> result = new LinkedHashMap<>();
        GenerationSnapshot pinnedSnapshot = snapshotFor(snapshots, pinnedPiece);
        if (pinnedSnapshot != null) {
            Piece selected = pinnedSnapshot.piece(pinnedPiece.pieceId());
            if (selected != null) {
                result.put(pinnedPiece, new Highlight(selected, SELECTED_COLOR));
                if (selected.parentId() != null) {
                    Piece parent = pinnedSnapshot.piece(selected.parentId());
                    if (parent != null) {
                        result.put(ref(pinnedSnapshot, parent), new Highlight(parent, PARENT_COLOR));
                    }
                }
                for (Piece candidate : pinnedSnapshot.pieces()) {
                    if (candidate.parentId() != null && candidate.parentId().equals(selected.id())) {
                        result.put(ref(pinnedSnapshot, candidate), new Highlight(candidate, CHILD_COLOR));
                    }
                }
            }
        }

        GenerationSnapshot hoveredSnapshot = snapshotFor(snapshots, hoveredPiece);
        if (hoveredSnapshot != null && !result.containsKey(hoveredPiece)) {
            Piece hovered = hoveredSnapshot.piece(hoveredPiece.pieceId());
            if (hovered != null) {
                result.put(hoveredPiece, new Highlight(hovered, HOVER_COLOR));
            }
        }
        return result;
    }

    private static Set<Point> collectHighlightedJigsaws(List<GenerationSnapshot> snapshots) {
        Set<Point> result = new LinkedHashSet<>();
        GenerationSnapshot snapshot = snapshotFor(snapshots, pinnedPiece);
        if (snapshot == null) {
            return result;
        }
        int selectedId = pinnedPiece.pieceId();
        for (JigsawConnection connection : snapshot.connections()) {
            boolean selectedRelation = connection.targetPieceId() == selectedId
                    || (connection.sourcePieceId() != null
                    && connection.sourcePieceId().equals(selectedId));
            if (selectedRelation) {
                result.add(connection.sourceJigsaw());
                result.add(connection.targetJigsaw());
            }
        }
        return result;
    }

    private static void renderPiece(
            OrderedSubmitNodeCollector collector,
            PoseStack poseStack,
            LevelRenderState levelState,
            Highlight highlight
    ) {
        AABB box = toAabb(highlight.piece().box());
        submitGlowBox(collector, poseStack, box, highlight.color(), 6.0F, 2.25F);
        double labelX = (box.minX + box.maxX) * 0.5;
        double labelY = box.maxY + 0.6;
        double labelZ = (box.minZ + box.maxZ) * 0.5;
        poseStack.pushPose();
        poseStack.translate(labelX, labelY, labelZ);
        collector.submitNameTag(poseStack, Vec3.ZERO, 0,
                Component.literal(highlight.piece().templateId()), true,
                LightCoordsUtil.FULL_BRIGHT, levelState.cameraRenderState);
        poseStack.popPose();
    }

    private static void renderJigsaw(OrderedSubmitNodeCollector collector, PoseStack poseStack, Point point) {
        AABB box = new AABB(point.x(), point.y(), point.z(),
                point.x() + 1.0, point.y() + 1.0, point.z() + 1.0);
        submitGlowBox(collector, poseStack, box, JIGSAW_COLOR, 8.0F, 3.0F);
    }

    private static void submitGlowBox(
            OrderedSubmitNodeCollector collector,
            PoseStack poseStack,
            AABB box,
            int color,
            float haloWidth,
            float coreWidth
    ) {
        int haloColor = (color & 0x00FFFFFF) | 0x55000000;
        collector.submitShapeOutline(poseStack, Shapes.create(box.inflate(0.018)),
                RenderTypes.linesTranslucent(), haloColor, haloWidth, true);
        collector.submitShapeOutline(poseStack, Shapes.create(box.inflate(0.006)),
                RenderTypes.linesTranslucent(), color, coreWidth, true);
    }

    private static void synchronizeSnapshots(List<GenerationSnapshot> snapshots) {
        long revision = JigsawDebugState.revision();
        if (revision == observedRevision) {
            return;
        }
        observedRevision = revision;
        hoveredPiece = null;
        if (!isRefValid(snapshots, pinnedPiece)) {
            pinnedPiece = null;
        }
    }

    private static boolean isRefValid(List<GenerationSnapshot> snapshots, PieceRef pieceRef) {
        GenerationSnapshot snapshot = snapshotFor(snapshots, pieceRef);
        return snapshot != null && snapshot.piece(pieceRef.pieceId()) != null;
    }

    private static GenerationSnapshot snapshotFor(List<GenerationSnapshot> snapshots, PieceRef pieceRef) {
        if (pieceRef == null) {
            return null;
        }
        for (GenerationSnapshot snapshot : snapshots) {
            if (snapshot.sourceKey().equals(pieceRef.sourceKey())) {
                return snapshot;
            }
        }
        return null;
    }

    private static PieceRef ref(GenerationSnapshot snapshot, Piece piece) {
        return new PieceRef(snapshot.sourceKey(), piece.id());
    }

    /**
     * Picks across all three source trees. Among intersected NBT boxes the
     * smallest volume wins, then nearest distance. This prevents a large source
     * box from masking its smaller generated children on the same view ray.
     */
    private static void updateHoveredPiece(Minecraft minecraft, List<GenerationSnapshot> snapshots) {
        if (minecraft.level == null) {
            hoveredPiece = null;
            return;
        }
        Camera camera = minecraft.gameRenderer.mainCamera();
        if (!camera.isInitialized()) {
            hoveredPiece = null;
            return;
        }

        String dimension = minecraft.level.dimension().identifier().toString();
        Vec3 origin = camera.position();
        Vector3fc forward = camera.forwardVector();
        Vec3 direction = new Vec3(forward.x(), forward.y(), forward.z());
        PieceRef bestRef = null;
        PieceRef containingRef = null;
        double bestVolume = Double.POSITIVE_INFINITY;
        double bestDistance = Double.POSITIVE_INFINITY;
        double containingVolume = Double.POSITIVE_INFINITY;

        for (GenerationSnapshot snapshot : snapshots) {
            if (snapshot.isEmpty() || !snapshot.dimension().equals(dimension)) {
                continue;
            }
            for (Piece piece : snapshot.pieces()) {
                AABB box = toAabb(piece.box());
                double volume = box.getXsize() * box.getYsize() * box.getZsize();
                PieceRef candidateRef = ref(snapshot, piece);
                if (contains(box, origin)) {
                    if (volume < containingVolume) {
                        containingRef = candidateRef;
                        containingVolume = volume;
                    }
                    continue;
                }
                double distance = rayBoxDistance(origin, direction, box, PICK_RANGE);
                if (!Double.isFinite(distance)) {
                    continue;
                }
                if (volume + EPSILON < bestVolume
                        || (Math.abs(volume - bestVolume) <= EPSILON
                        && distance < bestDistance)) {
                    bestRef = candidateRef;
                    bestVolume = volume;
                    bestDistance = distance;
                }
            }
        }
        hoveredPiece = bestRef != null ? bestRef : containingRef;
    }

    private static boolean contains(AABB box, Vec3 point) {
        return point.x >= box.minX && point.x <= box.maxX
                && point.y >= box.minY && point.y <= box.maxY
                && point.z >= box.minZ && point.z <= box.maxZ;
    }

    private static double rayBoxDistance(Vec3 origin, Vec3 direction, AABB box, double maxDistance) {
        double tMin = 0.0;
        double tMax = maxDistance;
        double[] origins = {origin.x, origin.y, origin.z};
        double[] directions = {direction.x, direction.y, direction.z};
        double[] minimums = {box.minX, box.minY, box.minZ};
        double[] maximums = {box.maxX, box.maxY, box.maxZ};

        for (int axis = 0; axis < 3; axis++) {
            double axisDirection = directions[axis];
            if (Math.abs(axisDirection) < EPSILON) {
                if (origins[axis] < minimums[axis] || origins[axis] > maximums[axis]) {
                    return Double.POSITIVE_INFINITY;
                }
                continue;
            }
            double first = (minimums[axis] - origins[axis]) / axisDirection;
            double second = (maximums[axis] - origins[axis]) / axisDirection;
            if (first > second) {
                double swap = first;
                first = second;
                second = swap;
            }
            tMin = Math.max(tMin, first);
            tMax = Math.min(tMax, second);
            if (tMax < tMin) {
                return Double.POSITIVE_INFINITY;
            }
        }
        double distance = box.contains(origin) ? tMax : tMin;
        return distance >= 0.0 && distance <= maxDistance
                ? distance : Double.POSITIVE_INFINITY;
    }

    private static AABB toAabb(Box box) {
        return new AABB(box.minX(), box.minY(), box.minZ(),
                box.maxX() + 1.0, box.maxY() + 1.0, box.maxZ() + 1.0);
    }

    private static void clearSelection() {
        hoveredPiece = null;
        pinnedPiece = null;
    }

    private record PieceRef(String sourceKey, int pieceId) {
    }

    private record Highlight(Piece piece, int color) {
    }
}
