package dev.asaul.litematicainventories;

import fi.dy.masa.malilib.render.GuiContext;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.wrappers.TextFieldWrapper;
import dev.asaul.litematicainventories.mixin.GuiBaseButtonsAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.state.gui.GuiRenderState;

import java.util.ArrayList;
import java.util.List;

final class Port264Smoke {
    static GuiContext graphics(Minecraft client, GuiRenderState state, int x, int y) {
        return new GuiContext(new GuiGraphicsExtractor(client, state, x, y));
    }

    static GuiContext at(int x, int y) {
        return graphics(Minecraft.getInstance(), new GuiRenderState(), x, y);
    }

    static List<TextFieldWrapper<?>> textFields(GuiBase gui) {
        List<TextFieldWrapper<?>> fields = new ArrayList<>();
        for (var widget : ((GuiBaseButtonsAccess) gui).storage$widgets()) {
            if (widget instanceof TextFieldWrapper<?> field) fields.add(field);
        }
        return fields;
    }
}
