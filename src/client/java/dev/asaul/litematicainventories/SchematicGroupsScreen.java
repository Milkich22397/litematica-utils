package dev.asaul.litematicainventories;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.data.SchematicHolder;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import fi.dy.masa.malilib.render.GuiContext;
import fi.dy.masa.malilib.render.RenderUtils;

import net.minecraft.client.gui.screens.Screen;

import java.util.*;

public final class SchematicGroupsScreen extends GuiBase {
    private static final int FIRST_ROW = 49, STEP = 24;
    private final Screen previous;
    private final String server = StorageGroups.server();
    private final Map<String, Set<String>> drafts = new LinkedHashMap<>();
    private final Map<String, String> schematics = new LinkedHashMap<>();
    private String selected;
    private int leftOffset, rightOffset, leftMax, rightMax, split;

    public SchematicGroupsScreen(Screen parent, LitematicaSchematic initial) {
        previous = parent;
        setParent(parent);
        useTitleHierarchy = false;
        title = tr("storages.binding.title");
        SchematicHolder.getInstance().getAllSchematics().forEach(this::addSchematic);
        DataManager.getSchematicPlacementManager()
                .getAllSchematicsPlacements()
                .forEach(p -> addSchematic(p.getSchematic()));
        addSchematic(initial);
        selected = StorageGroups.fileId(initial);
        if (selected == null && !schematics.isEmpty())
            selected = schematics.keySet().iterator().next();
        leftOffset = new ArrayList<>(schematics.keySet()).indexOf(selected);
    }

    private void addSchematic(LitematicaSchematic schematic) {
        String file = StorageGroups.fileId(schematic);
        if (file != null)
            schematics.putIfAbsent(file, schematic.getFile().getFileName().toString());
    }

    private static String tr(String key) {
        return TrackedStoragesScreen.tr(key);
    }

    private ButtonGeneric button(int x, int y, int w, String label, Runnable action) {
        var control =
                new ButtonGeneric(x, y, w, 20, font.plainSubstrByWidth(label, Math.max(8, w - 8)));
        if (font.width(label) > w - 8) control.setHoverStrings(label);
        addButton(control, (b, m) -> action.run());
        return control;
    }

    @Override
    public void initGui() {
        super.initGui();
        split = width / 2;
        int capacity = Math.max(1, (height - 108) / STEP);
        var files = schematics.entrySet().stream().toList();
        var groups = StorageGroups.choices(server);
        leftMax = Math.max(0, files.size() - capacity);
        leftOffset = Math.clamp(leftOffset, 0, leftMax);
        rightMax = selected == null ? 0 : Math.max(0, groups.size() - capacity);
        rightOffset = Math.clamp(rightOffset, 0, rightMax);
        for (int i = leftOffset; i < Math.min(files.size(), leftOffset + capacity); i++) {
            var file = files.get(i);
            button(
                            12,
                            FIRST_ROW + (i - leftOffset) * STEP,
                            split - 20,
                            file.getValue(),
                            () -> {
                                selected = file.getKey();
                                rightOffset = 0;
                                initGui();
                            })
                    .setEnabled(!file.getKey().equals(selected));
        }
        if (selected != null) {
            var current =
                    drafts.getOrDefault(selected, StorageGroups.boundGroups(server, selected));
            for (int i = rightOffset; i < Math.min(groups.size(), rightOffset + capacity); i++) {
                String id = groups.get(i);
                button(
                        split + 8,
                        FIRST_ROW + (i - rightOffset) * STEP,
                        width - split - 20,
                        (current.contains(id) ? "[x] " : "[ ] ") + StorageGroups.name(server, id),
                        () -> {
                            var next = new LinkedHashSet<>(current);
                            if (!next.remove(id)) {
                                if (id.equals(StorageGroups.ALL)) next.clear();
                                else next.remove(StorageGroups.ALL);
                                next.add(id);
                            }
                            drafts.put(selected, next);
                            initGui();
                        });
            }
        }
        int navigationY = height - 55;
        if (leftMax > 0) {
            button(12, navigationY, 25, "‹", () -> scroll(false, -capacity))
                    .setEnabled(leftOffset > 0);
            button(41, navigationY, 25, "›", () -> scroll(false, capacity))
                    .setEnabled(leftOffset < leftMax);
        }
        if (rightMax > 0) {
            button(split + 8, navigationY, 25, "‹", () -> scroll(true, -capacity))
                    .setEnabled(rightOffset > 0);
            button(split + 37, navigationY, 25, "›", () -> scroll(true, capacity))
                    .setEnabled(rightOffset < rightMax);
        }
        button(
                        12,
                        height - 27,
                        split - 20,
                        tr("storages.groups.unbind"),
                        () -> {
                            drafts.put(selected, Set.of());
                            initGui();
                        })
                .setEnabled(
                        selected != null
                                && !drafts.getOrDefault(
                                                selected,
                                                StorageGroups.boundGroups(server, selected))
                                        .isEmpty());
        int actionWidth = (width - split - 24) / 2;
        button(split + 8, height - 27, actionWidth, tr("gui.cancel"), this::onClose);
        button(
                split + 12 + actionWidth,
                height - 27,
                actionWidth,
                tr("litematicainventories.done"),
                () -> {
                    if (StorageGroups.saveBindings(server, drafts)) onClose();
                    else title = tr("storages.binding.limit");
                });
    }

    private void scroll(boolean right, int step) {
        if (right) rightOffset = Math.clamp(rightOffset + step, 0, rightMax);
        else leftOffset = Math.clamp(leftOffset + step, 0, leftMax);
        initGui();
    }

    @Override
    public boolean onMouseScrolled(double x, double y, double h, double v) {
        if (y >= FIRST_ROW && y < height - 32 && v != 0) {
            scroll(x >= split, v > 0 ? -3 : 3);
            return true;
        }
        return super.onMouseScrolled(x, y, h, v);
    }

    @Override
    protected void drawScreenBackground(GuiContext g, int mx, int my) {
        super.drawScreenBackground(g,mx,my);
        int background = InterfaceTheme.tone(0xC0171717), border = InterfaceTheme.tone(0xFF525252);
        RenderUtils.drawOutlinedBox(g, 8, 28, split - 12, height - 60, background, border);
        RenderUtils.drawOutlinedBox(
                g, split + 4, 28, width - split - 12, height - 60, background, border);
    }

    @Override
    protected void drawContents(GuiContext g, int mx, int my, float delta) {
        g.text(font, tr("storages.binding.schematics"), 12, 35, 0xFFFFFFFF);
        String heading =
                selected == null
                        ? tr("storages.groups.list")
                        : tr("storages.groups.list") + " · " + schematics.get(selected);
        g.text(
                font,
                font.plainSubstrByWidth(heading, width - split - 20),
                split + 8,
                35,
                0xFFFFFFFF);
        if (schematics.isEmpty())
            g.text(
                    font,
                    font.plainSubstrByWidth(tr("storages.binding.empty"), split - 20),
                    12,
                    FIRST_ROW,
                    0xFFAAAAAA);
    }

    @Override
    public void onClose() {
        mc.setScreenAndShow(previous);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
