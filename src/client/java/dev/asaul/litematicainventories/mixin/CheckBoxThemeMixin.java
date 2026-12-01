package dev.asaul.litematicainventories.mixin;

import dev.asaul.litematicainventories.InterfaceTheme;
import fi.dy.masa.malilib.gui.interfaces.IGuiIcon;
import fi.dy.masa.malilib.gui.widgets.WidgetCheckBox;
import fi.dy.masa.malilib.render.GuiContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = WidgetCheckBox.class, remap = false)
public abstract class CheckBoxThemeMixin {
    @Shadow private boolean checked;

    @Redirect(method = "render", at = @At(value = "INVOKE",
            target = "Lfi/dy/masa/malilib/gui/interfaces/IGuiIcon;renderAt(Lfi/dy/masa/malilib/render/GuiContext;IIFZZ)V"))
    private void storages$drawToggle(IGuiIcon icon, GuiContext graphics, int x, int y, float z, boolean enabled,
            boolean selected, GuiContext context, int mouseX, int mouseY, boolean rowSelected) {
        if (!InterfaceTheme.usesTileButtons()) {
            icon.renderAt(graphics,x,y,z,enabled,selected);
            return;
        }
        var checkbox = (WidgetCheckBox)(Object)this;
        int width = icon.getWidth(), height = icon.getHeight();
        var gui = graphics.getGuiGraphics();
        InterfaceTheme.drawButton(gui,x,y,width,height,true,checkbox.isMouseOver(mouseX,mouseY));
        if (checked) {
            int cx=x+width/2, cy=y+height/2;
            for (int dx=-2;dx<=2;dx++) {
                int py=cy+1-Math.abs(dx+1);
                gui.fill(cx+dx,py,cx+dx+1,py+2,0xFFE8E8E8);
            }
        }
    }
}
