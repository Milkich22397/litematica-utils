package dev.asaul.litematicainventories;

import fi.dy.masa.litematica.gui.GuiSchematicLoad;
import fi.dy.masa.litematica.gui.GuiSchematicManager;

import net.minecraft.client.Minecraft;

public final class SchematicBrowserView {
    public static boolean canToggle() {
        var screen = ClientScreenAccess.get(Minecraft.getInstance());
        return screen instanceof GuiSchematicLoad || screen instanceof GuiSchematicManager;
    }

    private SchematicBrowserView() {}
}
