package dev.asaul.litematicainventories;

import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.GuiTextFieldGeneric;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import fi.dy.masa.malilib.render.GuiContext;
import fi.dy.masa.malilib.render.RenderUtils;

import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.HashMap;

public final class StorageGroupsScreen extends GuiBase {
    private static final int ROW_HEIGHT = 24;
    private static final int FIRST_ROW = 51;
    private final Screen previous;
    private String chosen = "", name = "";
    private int left, split, right, bottom, offset, maxOffset;
    private boolean empty;
    private ButtonGeneric create, rename;

    public StorageGroupsScreen(Screen parent) {
        previous = parent;
        setParent(parent);
        title = tr("storages.groups.manage");
        useTitleHierarchy = false;
    }

    private static String tr(String key) {
        return TrackedStoragesScreen.tr(key);
    }

    private ButtonGeneric button(int x, int y, int w, String text, Runnable action) {
        var control = new ButtonGeneric(x, y, w, 20, font.plainSubstrByWidth(text, w - 8));
        if (font.width(text) > w - 8) control.setHoverStrings(text);
        addButton(control, (b, m) -> action.run());
        return control;
    }

    @Override
    public void initGui() {
        super.initGui();
        int paneWidth = Math.min(600, width - 24);
        left = (width - paneWidth) / 2;
        right = left + paneWidth;
        split = left + paneWidth / 2;
        String server = StorageGroups.server();
        var groups = StorageGroups.groups(server);
        var entries = groups.entrySet().stream().toList();
        bottom = Math.min(height - 34, Math.max(157, FIRST_ROW + entries.size() * ROW_HEIGHT + 26));
        if (!chosen.isEmpty() && !groups.containsKey(chosen)) {
            chosen = "";
            name = "";
        }
        empty = entries.isEmpty();
        int capacity = Math.max(1, (bottom - FIRST_ROW - 26) / ROW_HEIGHT);
        maxOffset = Math.max(0, entries.size() - capacity);
        offset = Math.clamp(offset, 0, maxOffset);

        var counts = new HashMap<String, Integer>();
        for (var entry : TrackedStorageStore.snapshot()) {
            if (entry.key().server().equals(server)) counts.merge(entry.group(), 1, Integer::sum);
        }
        for (int i = offset; i < Math.min(entries.size(), offset + capacity); i++) {
            var group = entries.get(i);
            String label = group.getValue() + " (" + counts.getOrDefault(group.getKey(), 0) + ")";
            var row =
                    button(
                            left + 7,
                            FIRST_ROW + (i - offset) * ROW_HEIGHT,
                            split - left - 18,
                            label,
                            () -> {
                                chosen = group.getKey();
                                name = group.getValue();
                                initGui();
                            });
            row.setEnabled(!group.getKey().equals(chosen));
        }
        if (maxOffset > 0) {
            button(left + 7, bottom - 23, 26, "‹", () -> scroll(-capacity)).setEnabled(offset > 0);
            button(left + 37, bottom - 23, 26, "›", () -> scroll(capacity))
                    .setEnabled(offset < maxOffset);
        }

        int actionX = split + 11, actionWidth = right - actionX - 7;
        var input = new GuiTextFieldGeneric(actionX, 52, actionWidth, 18, font);
        input.setMaxLengthWrapper(64);
        input.setHint(Component.translatable("storages.groups.name"));
        input.setValueWrapper(name);
        addTextField(
                input,
                field -> {
                    name = field.getValueWrapper();
                    updateActions();
                    return true;
                });
        create =
                button(
                        actionX,
                        77,
                        actionWidth,
                        tr("storages.groups.create"),
                        () -> {
                            var id = StorageGroups.create(server, name);
                            if (id == null) return;
                            chosen = id;
                            name = StorageGroups.name(server, id);
                            int index = StorageGroups.choices(server).indexOf(id) - 2;
                            offset =
                                    Math.clamp(
                                            offset,
                                            index - capacity + 1,
                                            Math.max(index - capacity + 1, index));
                            initGui();
                        });
        rename =
                button(
                        actionX,
                        101,
                        actionWidth,
                        tr("storages.groups.rename"),
                        () -> {
                            StorageGroups.rename(server, chosen, name);
                            name = StorageGroups.name(server, chosen);
                            initGui();
                        });
        button(actionX, 125, actionWidth, tr("storages.groups.delete"), () -> confirmDelete(server))
                .setEnabled(!chosen.isEmpty());
        button(right - 99, bottom + 6, 99, tr("litematicainventories.done"), this::onClose);
        updateActions();
    }

    private void updateActions() {
        boolean valid = !name.isBlank();
        create.setEnabled(valid);
        rename.setEnabled(valid && !chosen.isEmpty());
    }

    private void confirmDelete(String server) {
        String id = chosen;
        boolean occupied =
                TrackedStorageStore.snapshot().stream()
                        .anyMatch(
                                entry ->
                                        entry.key().server().equals(server)
                                                && entry.group().equals(id));
        if (!occupied) {
            deleteGroup(server, id);
            initGui();
            return;
        }
        var message =
                Component.literal(StorageGroups.name(server, id) + "\n")
                        .append(Component.translatable("storages.groups.delete.confirm"));
        mc.setScreenAndShow(
                new ConfirmScreen(
                        yes -> {
                            if (yes) deleteGroup(server, id);
                            mc.setScreenAndShow(this);
                        },
                        Component.translatable("storages.groups.delete"),
                        message));
    }

    private void deleteGroup(String server, String id) {
        StorageGroups.delete(server, id);
        chosen = "";
        name = "";
    }

    private void scroll(int amount) {
        int next = Math.clamp(offset + amount, 0, maxOffset);
        if (next != offset) {
            offset = next;
            initGui();
        }
    }

    @Override
    public boolean onMouseScrolled(double x, double y, double horizontal, double vertical) {
        if (x >= left && x < split && y >= FIRST_ROW && y < bottom && vertical != 0) {
            scroll(vertical > 0 ? -3 : 3);
            return true;
        }
        return super.onMouseScrolled(x, y, horizontal, vertical);
    }

    @Override
    protected void drawScreenBackground(GuiContext g, int mx, int my) {
        super.drawScreenBackground(g,mx,my);
        int background =
                InterfaceTheme.tone(
                        StorageSettings.INSTANCE.tileInterface ? 0xD0151515 : 0xAA181818);
        int border = InterfaceTheme.tone(0xFF505050);
        RenderUtils.drawOutlinedBox(g, left, 30, split - left - 4, bottom - 30, background, border);
        RenderUtils.drawOutlinedBox(
                g, split + 4, 30, right - split - 4, bottom - 30, background, border);
    }

    @Override
    protected void drawContents(GuiContext g, int mx, int my, float delta) {
        g.text(font, tr("storages.groups.list"), left + 7, 37, 0xFFFFFFFF);
        String heading =
                chosen.isEmpty()
                        ? tr("storages.groups.name")
                        : StorageGroups.name(StorageGroups.server(), chosen);
        g.text(
                font,
                font.plainSubstrByWidth(heading, right - split - 18),
                split + 11,
                37,
                0xFFFFFFFF);
        if (empty)
            g.text(
                    font,
                    font.plainSubstrByWidth(tr("storages.groups.empty"), split - left - 18),
                    left + 7,
                    56,
                    0xFFAAAAAA);
    }

    @Override
    protected void drawTitle(GuiContext g, int mx, int my, float delta) {
        g.text(font, title, left, 13, 0xFFFFFFFF);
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
