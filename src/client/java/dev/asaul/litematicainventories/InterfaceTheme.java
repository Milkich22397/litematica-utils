package dev.asaul.litematicainventories;

import fi.dy.masa.malilib.gui.GuiBase;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class InterfaceTheme {
    public static final int DEFAULT_RGB = 0x181818;
    private static final ClassValue<Boolean> THEMED_SCREEN =
            new ClassValue<>() {
                @Override
                protected Boolean computeValue(Class<?> type) {
                    for (Class<?> screen = type;
                            screen != Screen.class && screen != null;
                            screen = screen.getSuperclass()) {
                        String name = screen.getPackageName();
                        if (name.equals("fi.dy.masa.litematica.gui")
                                || name.equals("dev.asaul.litematicainventories")) return true;
                    }
                    return false;
                }
            };

    public static int tone(int neutral) {
        int base = StorageSettings.INSTANCE.interfaceColor;
        int gray = neutral & 255;
        return (neutral & 0xFF000000)
                | channel(gray, base >> 16) << 16
                | channel(gray, base >> 8) << 8
                | channel(gray, base);
    }

    public static boolean usesTileButtons() {
        if (!StorageSettings.INSTANCE.tileInterface) return false;
        for (Screen screen = ClientScreenAccess.get(Minecraft.getInstance()); screen != null; ) {
            if (THEMED_SCREEN.get(screen.getClass())) return true;
            if (!(screen instanceof GuiBase dialog) || dialog.getParent() == screen) return false;
            screen = dialog.getParent();
        }
        return false;
    }

    static Button button(
            int x, int y, int width, int height, Component label, Button.OnPress action) {
        if (StorageSettings.INSTANCE.tileInterface)
            return new PreviewButton(x, y, width, height, label, action);
        return Button.builder(label, action).bounds(x, y, width, height).build();
    }

    public static void drawButton(
            GuiGraphicsExtractor graphics,
            int x,
            int y,
            int width,
            int height,
            boolean enabled,
            boolean highlighted) {
        if (width <= 0 || height <= 0) return;
        graphics.fill(
                x,
                y,
                x + width,
                y + height,
                enabled ? buttonBackground(highlighted) : tone(0xA0131313));
        graphics.outline(
                x, y, width, height, enabled ? buttonBorder(highlighted) : tone(0xFF3C3C3C));
    }

    public static int buttonBackground(boolean highlighted) {
        return tone(highlighted ? 0xE0343434 : 0xD0131313);
    }

    public static int buttonBorder(boolean highlighted) {
        return tone(highlighted ? 0xFFBBBBBB : 0xFF555555);
    }

    private static int channel(int gray, int color) {
        return Math.clamp(gray + ((color & 255) - 24) * 56 / 231, 0, 255);
    }

    private InterfaceTheme() {}
}
