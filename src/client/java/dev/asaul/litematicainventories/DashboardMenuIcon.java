package dev.asaul.litematicainventories;

import fi.dy.masa.malilib.gui.interfaces.IGuiIcon;
import fi.dy.masa.malilib.render.GuiContext;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

// Видимая часть прозрачного логотипа в стандартном размере значка меню
public enum DashboardMenuIcon implements IGuiIcon {
    INSTANCE;

    private static final Identifier TEXTURE =
            Identifier.fromNamespaceAndPath("litematicainventories", "textures/gui/menu-logo.png");

    @Override public int getWidth() { return 16; }
    @Override public int getHeight() { return 12; }
    @Override public int getU() { return 30; }
    @Override public int getV() { return 60; }
    @Override public Identifier getTexture() { return TEXTURE; }

    @Override
    public void renderAt(GuiContext graphics, int x, int y, float z, boolean enabled, boolean hovered) {
        graphics.blit(RenderPipelines.GUI_TEXTURED, TEXTURE, x, y, getU(), getV(),
                getWidth(), getHeight(), 240, 180, 300, 300);
    }
}
