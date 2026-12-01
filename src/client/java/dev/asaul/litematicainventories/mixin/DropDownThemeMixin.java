package dev.asaul.litematicainventories.mixin;

import dev.asaul.litematicainventories.InterfaceTheme;
import fi.dy.masa.malilib.gui.widgets.WidgetDropDownList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Mixin(value = WidgetDropDownList.class, remap = false)
public abstract class DropDownThemeMixin {
    @Shadow private boolean isOpen;

    @ModifyArgs(method = "render", at = @At(value = "INVOKE",
            target = "Lfi/dy/masa/malilib/render/RenderUtils;drawOutlinedBox(Lfi/dy/masa/malilib/render/GuiContext;IIIIII)V"))
    private void storages$buttonColors(Args args) {
        if (!InterfaceTheme.usesTileButtons()) return;
        args.set(5,InterfaceTheme.buttonBackground(isOpen));
        args.set(6,InterfaceTheme.buttonBorder(isOpen));
    }
}
