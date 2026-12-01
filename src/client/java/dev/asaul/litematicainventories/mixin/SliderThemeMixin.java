package dev.asaul.litematicainventories.mixin;

import dev.asaul.litematicainventories.InterfaceTheme;
import fi.dy.masa.malilib.gui.widgets.WidgetSlider;
import fi.dy.masa.malilib.render.GuiContext;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = WidgetSlider.class, remap = false)
public abstract class SliderThemeMixin {
    @Shadow @Final public static Identifier BUTTON_TEXTURE;

    @Redirect(method = "render", at = @At(value = "INVOKE",
            target = "Lfi/dy/masa/malilib/render/GuiContext;blitSprite(Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIII)V"))
    private void storages$drawSlider(GuiContext graphics, @Coerce Object pipeline, Identifier sprite,
            int x, int y, int width, int height, GuiContext context, int mouseX, int mouseY, boolean selected) {
        if (!InterfaceTheme.usesTileButtons()) {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED,sprite,x,y,width,height);
            return;
        }
        boolean thumb = sprite.equals(BUTTON_TEXTURE);
        boolean hovered = mouseX>=x && mouseX<x+width && mouseY>=y && mouseY<y+height;
        InterfaceTheme.drawButton(graphics.getGuiGraphics(),x,y,width,height,thumb,hovered);
    }
}
