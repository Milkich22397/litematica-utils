package dev.asaul.litematicainventories;

import com.mojang.blaze3d.platform.InputConstants;

import dev.asaul.litematicainventories.PlacementPreviewScene.Bounds;
import dev.asaul.litematicainventories.PlacementPreviewScene.Capture;
import dev.asaul.litematicainventories.PlacementPreviewScene.Transform;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.gui.GuiPlacementConfiguration;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.util.position.PositionUtils.CoordinateType;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;

import java.util.concurrent.CompletableFuture;

public final class PlacementPreviewScreen extends ExpandedSchematicScreen {
    private static final int PANEL_WIDTH = 176;

    private record View(Transform transform, boolean after) {}

    private record Scene(View view, Capture terrain, Bounds focus) {}

    private final SchematicPlacement placement;
    private final GuiPlacementConfiguration settings;
    private final ClientLevel level;
    private final java.util.List<PlacementPreviewScene.Region> regions;
    private Capture capture, incoming;
    private final Button[] nudges = new Button[3];
    private final EditBox[] coordinates = new EditBox[3];
    private final boolean[] locked = new boolean[3];
    private Transform draft;
    private View requested, unavailable;
    private Scene displayed, working, cachedBefore;
    private OrbitSchematicModel before;
    private Object resourceModels;
    private final java.util.Set<Scene> failures = new java.util.HashSet<>();
    private Bounds requestedBounds;
    private CompletableFuture<OrbitSchematicModel> loading;
    private Button apply, comparison, rotation, mirror;
    private boolean after = true, syncing, valid = true;
    private int delay;

    public PlacementPreviewScreen(GuiPlacementConfiguration parent, SchematicPlacement placement) {
        super(parent, null, 0.69, 0.60, 1);
        this.placement = placement;
        regions = PlacementPreviewScene.snapshot(placement);
        this.settings = parent;
        level = Minecraft.getInstance().level;
        draft = Transform.of(placement);
        for (var axis : CoordinateType.values())
            locked[axis.ordinal()] = placement.isCoordinateLocked(axis);
        request();
    }

    @Override
    protected boolean placementView() {
        return true;
    }

    @Override
    protected int viewWidth() {
        return Math.max(width / 2, width - PANEL_WIDTH);
    }

    @Override
    protected void init() {
        super.init();
        int x = viewWidth() + 5, w = width - x - 5;
        boolean editable = !placement.isLocked();
        for (int i = 0; i < 3; i++) {
            int axis = i, row = 41 + i * 21;
            var field =
                    new EditBox(
                            font,
                            x + 13,
                            row,
                            w - 42,
                            18,
                            Component.literal("XYZ".substring(i, i + 1)));
            field.setMaxLength(9);
            field.setEditable(editable && !locked[i]);
            coordinates[i] = addRenderableWidget(field);
            field.setResponder(value -> readCoordinates());
            var nudge = addButton("±", x + w - 25, row, 25, () -> nudge(axis, 1));
            nudge.active = editable && !locked[i];
            nudge.setTooltip(
                    net.minecraft.client.gui.components.Tooltip.create(
                            Component.translatable("placement.preview.step")));
            nudges[i] = nudge;
        }
        writeCoordinates();
        comparison =
                addButton(
                        "",
                        x,
                        104,
                        w,
                        () -> {
                            after = !after;
                            request();
                        });
        rotation =
                addButton(
                        "",
                        x,
                        125,
                        w,
                        () -> {
                            if (!readCoordinates()) return;
                            draft =
                                    new Transform(
                                            draft.origin(),
                                            draft.rotation().getRotated(Rotation.CLOCKWISE_90),
                                            draft.mirror());
                            request();
                        });
        mirror =
                addButton(
                        "",
                        x,
                        146,
                        w,
                        () -> {
                            if (!readCoordinates()) return;
                            var modes = Mirror.values();
                            draft =
                                    new Transform(
                                            draft.origin(),
                                            draft.rotation(),
                                            modes[(draft.mirror().ordinal() + 1) % modes.length]);
                            request();
                        });
        rotation.active = mirror.active = editable;
        apply = addButton(tr("placement.preview.apply"), x, 167, w / 2 - 2, this::apply);
        addButton(tr("gui.cancel"), x + w / 2 + 2, 167, w - w / 2 - 2, this::onClose);
        updateButtons();
    }

    private Button addButton(String text, int x, int y, int width, Runnable action) {
        return addPreviewButton(x, y, width, 18, Component.literal(text), b -> action.run());
    }

    private static String tr(String key) {
        return Component.translatable(key).getString();
    }

    private void writeCoordinates() {
        syncing = true;
        var pos = draft.origin();
        coordinates[0].setValue(Integer.toString(pos.getX()));
        coordinates[1].setValue(Integer.toString(pos.getY()));
        coordinates[2].setValue(Integer.toString(pos.getZ()));
        syncing = false;
        valid = true;
    }

    private boolean readCoordinates() {
        if (syncing || coordinates[2] == null) return valid;
        try {
            int x = Integer.parseInt(coordinates[0].getValue());
            int y = Integer.parseInt(coordinates[1].getValue());
            int z = Integer.parseInt(coordinates[2].getValue());
            valid = validPosition(x, y, z);
            if (valid) {
                var next = new Transform(new BlockPos(x, y, z), draft.rotation(), draft.mirror());
                if (!draft.equals(next)) {
                    draft = next;
                    request();
                }
            }
        } catch (NumberFormatException invalid) {
            valid = false;
        }
        return valid;
    }

    private static boolean validPosition(int x, int y, int z) {
        return Math.abs((long) x) < 30_000_000
                && Math.abs((long) z) < 30_000_000
                && y >= -2048
                && y <= 2047;
    }

    private void nudge(int axis, int delta) {
        if (!readCoordinates()) return;
        var pos =
                draft.origin()
                        .offset(
                                axis == 0 ? delta : 0,
                                axis == 1 ? delta : 0,
                                axis == 2 ? delta : 0);
        if (!validPosition(pos.getX(), pos.getY(), pos.getZ())) return;
        draft = new Transform(pos, draft.rotation(), draft.mirror());
        writeCoordinates();
        request();
    }

    private void request() {
        requested = new View(draft, after);
        requestedBounds = PlacementPreviewScene.bounds(placement, draft);
        failures.clear();
        unavailable = null;
        delay = 1;
    }

    private void updateButtons() {
        comparison.setMessage(
                Component.translatable(
                        after ? "placement.preview.after" : "placement.preview.before"));
        rotation.setMessage(
                Component.translatable(
                        "placement.preview.rotate",
                        switch (draft.rotation()) {
                            case NONE -> 0;
                            case CLOCKWISE_90 -> 90;
                            case CLOCKWISE_180 -> 180;
                            case COUNTERCLOCKWISE_90 -> 270;
                        }));
        mirror.setMessage(
                Component.translatable(
                        "placement.preview.mirror",
                        Component.translatable(
                                "placement.preview.mirror." + draft.mirror().name())));
        apply.active = valid && !placement.isLocked() && !draft.equals(Transform.of(placement));
    }

    @Override
    public void tick() {
        super.tick();
        updateButtons();
        if (minecraft.level != level) {
            onClose();
            return;
        }
        if (level == null) return;
        var models = minecraft.getModelManager().getBlockStateModelSet();
        if (resourceModels != models) {
            resourceModels = models;
            if (loading != null) loading.cancel(false);
            loading = null;
            displayed = null;
            cachedBefore = null;
            before = null;
            failures.clear();
            setPreviewModel(null);
        }
        finishScene();
        if (delay > 0) {
            delay--;
            return;
        }
        if (requestedBounds == null) {
            unavailable = requested;
            return;
        }
        if (covers(capture, requestedBounds)) {
            incoming = null;
        } else if (!covers(incoming, requestedBounds) && !requested.equals(unavailable)) {
            incoming = new Capture(requestedBounds, level);
            if (incoming.tooLarge()) {
                unavailable = requested;
                incoming = null;
            }
        }

        if (loading == null
                && capture != null
                && (displayed == null || !displayed.view().equals(requested))) {
            var focus = incoming != null ? incoming.focus : capture.focus;
            schedule(new Scene(requested, capture, focus));
        }
        if (incoming != null) incoming.tick(level);
        if (loading == null && incoming != null && incoming.done) {
            schedule(new Scene(requested, incoming, incoming.focus));
        }
    }

    private static boolean covers(Capture terrain, Bounds target) {
        return terrain != null
                && terrain.area.contains(target.surroundings(Math.min(6, terrain.margin / 2)));
    }

    private void finishScene() {
        if (loading == null || !loading.isDone()) return;
        var result = loading.getNow(null);
        loading = null;
        if (!working.view().equals(requested)
                || (working.terrain() != capture && working.terrain() != incoming)) return;
        if (result == null) {
            failures.add(working);
            return;
        }
        publish(working, result);
    }

    private void publish(Scene scene, OrbitSchematicModel result) {
        if (scene.terrain() == incoming) {
            capture = incoming;
            incoming = null;
            failures.clear();
        }
        if (!scene.view().after()) {
            cachedBefore = scene;
            before = result;
        } else if (cachedBefore != null && cachedBefore.terrain() != capture) {
            cachedBefore = null;
            before = null;
        }
        displayed = scene;
        setPreviewModel(result);
    }

    private void schedule(Scene scene) {
        if (scene.equals(displayed) || failures.contains(scene)) return;
        if (!scene.view().after()
                && cachedBefore != null
                && cachedBefore.terrain() == scene.terrain()
                && cachedBefore.focus().equals(scene.focus())) {
            publish(scene, before);
            return;
        }
        working = scene;
        var models = resourceModels;
        var frozen = regions;
        loading =
                CompletableFuture.supplyAsync(
                                () -> {
                                    var blocks =
                                            PlacementPreviewScene.composite(
                                                    scene.terrain(),
                                                    frozen,
                                                    scene.view().transform(),
                                                    scene.view().after());
                                    return blocks == null
                                            ? null
                                            : OrbitSchematicModel.bake(
                                                    blocks, models, scene.focus());
                                })
                        .exceptionally(
                                error -> {
                                    org.slf4j.LoggerFactory.getLogger("StoragePreview")
                                            .warn("Placement preview failed", error);
                                    return null;
                                });
    }

    private boolean preparingScene() {
        return loading != null
                || delay > 0
                || (incoming != null
                        && !failures.contains(new Scene(requested, incoming, incoming.focus)));
    }

    @Override
    protected void drawPanel(GuiGraphicsExtractor graphics) {
        int x = viewWidth();
        boolean tiles = StorageSettings.INSTANCE.tileInterface;
        graphics.fill(
                x, 36, width, height - 22, tiles ? 0xF022242A : InterfaceTheme.tone(0xB0141414));
        graphics.fill(
                x, 36, x + 1, height - 22, tiles ? 0xFF656973 : InterfaceTheme.tone(0xFF666666));
        for (int axis = 0; axis < 3; axis++)
            graphics.text(font, "XYZ".substring(axis, axis + 1), x + 5, 46 + axis * 21, 0xFFF3F3F3);
        if (preparingScene()) {
            var label = Component.translatable("placement.preview.loading");
            int centerX = x / 2, y = height / 2 - 18, halfWidth = font.width(label) / 2 + 6;
            graphics.fill(centerX - halfWidth, y - 3, centerX + halfWidth, y + 12, 0x68000000);
            graphics.text(font, label, centerX - font.width(label) / 2, y, 0xCFFFFFFF, false);
        }
        if (height >= 220) {
            var status =
                    requested.equals(unavailable) || (!failures.isEmpty() && !preparingScene())
                            ? Component.translatable("placement.preview.unavailable")
                            : capture == null
                                    ? Component.empty()
                                    : capture.incomplete
                                            ? Component.translatable("placement.preview.unloaded")
                                            : Component.translatable(
                                                    "placement.preview.margin", capture.margin);
            graphics.text(
                    font,
                    font.plainSubstrByWidth(status.getString(), width - x - 10),
                    x + 5,
                    190,
                    0xFFCCCCCC);
            if (!valid)
                graphics.text(
                        font,
                        Component.translatable("placement.preview.invalid"),
                        x + 5,
                        201,
                        0xFFFF9999);
        }
    }

    private int axisAt(double x, double y) {
        if (isFlying() || placement.isLocked()) return -1;
        for (int axis = 0; axis < nudges.length; axis++) {
            var button = nudges[axis];
            if (button.active && button.isMouseOver(x, y)) return axis;
        }
        return -1;
    }

    private static int step(boolean shift, boolean alt) {
        return (shift ? 8 : 1) * (alt ? 4 : 1);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        int axis = axisAt(x, y);
        if (axis >= 0 && vertical != 0) {
            int turns = Math.clamp((int) Math.round(Math.abs(vertical)), 1, 64);
            int delta = turns * step(GuiBase.isShiftDown(), GuiBase.isAltDown());
            nudge(axis, vertical > 0 ? delta : -delta);
            return true;
        }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        int axis = axisAt(event.x(), event.y());
        if (axis >= 0
                && (event.button() == InputConstants.MOUSE_BUTTON_LEFT
                        || event.button() == InputConstants.MOUSE_BUTTON_RIGHT)) {
            int delta = step(event.hasShiftDown(), event.hasAltDown());
            nudges[axis].playDownSound(minecraft.getSoundManager());
            nudge(axis, event.button() == InputConstants.MOUSE_BUTTON_LEFT ? delta : -delta);
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (!isFlying() && getFocused() instanceof EditBox) {
            if (event.key() == InputConstants.KEY_RETURN
                    || event.key() == InputConstants.KEY_NUMPADENTER) {
                if (readCoordinates()) setFocused(null);
                return true;
            }
            if (event.key() == InputConstants.KEY_ESCAPE) {
                writeCoordinates();
                setFocused(null);
                return true;
            }
        }
        return super.keyPressed(event);
    }

    private void apply() {
        if (!readCoordinates()
                || placement.isLocked()
                || minecraft.level != level
                || !DataManager.getSchematicPlacementManager()
                        .getAllSchematicsPlacements()
                        .contains(placement)) return;
        placement.setOrigin(draft.origin(), settings);
        placement.setRotation(draft.rotation(), settings);
        placement.setMirror(draft.mirror(), settings);
        onClose();
    }

    @Override
    public void removed() {
        if (loading != null) loading.cancel(false);
        loading = null;
        super.removed();
    }
}
