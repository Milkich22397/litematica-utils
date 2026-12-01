package dev.asaul.litematicainventories.mixin;

import dev.asaul.litematicainventories.InterfaceTheme;
import dev.asaul.litematicainventories.DashboardMenuIcon;
import fi.dy.masa.litematica.gui.Icons;
import fi.dy.masa.malilib.gui.MaLiLibIcons;
import fi.dy.masa.malilib.gui.button.ButtonBase;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import fi.dy.masa.malilib.gui.interfaces.IGuiIcon;
import fi.dy.masa.malilib.render.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ButtonGeneric.class, remap = false)
public abstract class MainMenuCardMixin extends ButtonBase {
    @Shadow @Final protected IGuiIcon icon;
    @Shadow protected boolean renderDefaultBackground;
    protected MainMenuCardMixin(int x,int y,int width,int height,String text) {
        super(x,y,width,height,text);
    }

    @Inject(method = "drawBackground", at = @At("HEAD"), cancellable = true)
    private void storages$background(GuiContext graphics, CallbackInfo ci) {
        if ((!renderDefaultBackground && icon == null) || !InterfaceTheme.usesTileButtons()) return;
        var button = (ButtonGeneric)(Object)this;
        InterfaceTheme.drawButton(graphics.getGuiGraphics(),button.getX(),button.getY(),button.getWidth(),button.getHeight(),
                enabled,enabled && hovered);
        ci.cancel();
    }

    @Inject(method = "drawIcon", at = @At("HEAD"), cancellable = true)
    private void storages$menuLogo(GuiContext graphics, CallbackInfo ci) {
        var button = (ButtonGeneric)(Object)this;
        if (icon == DashboardMenuIcon.INSTANCE) {
            // У логотипа своя текстура, одна на все состояния кнопки
            int x = button.getX() + (InterfaceTheme.usesTileButtons() ? 2 : 4);
            int y = button.getY() + (button.getHeight() - icon.getHeight()) / 2;
            icon.renderAt(graphics,x,y,0,true,false);
            ci.cancel();
        } else if (storages$insetIcon() && InterfaceTheme.usesTileButtons()) {
            int x = button.getX() + button.getWidth()/2;
            int y = button.getY() + button.getHeight()/2;
            int color = enabled ? 0xFFE8E8E8 : 0xFF777777;
            var gui = graphics.getGuiGraphics();
            if (icon == MaLiLibIcons.BTN_SLIDER) {
                gui.fill(x-4,y,x+5,y+1,color);
                gui.fill(x-1,y-3,x+2,y+4,color);
            } else if (icon == MaLiLibIcons.BTN_TXTFIELD) {
                gui.fill(x-3,y-3,x+4,y-2,color);
                gui.fill(x,y-2,x+1,y+4,color);
            } else {
                gui.fill(x-3,y-2,x+1,y-1,color);
                gui.fill(x-2,y-3,x-1,y+1,color);
                gui.fill(x,y+2,x+4,y+3,color);
            }
            ci.cancel();
        }
    }

    @Unique private boolean storages$insetIcon() {
        return icon == Icons.BUTTON_PLUS_MINUS_8 || icon == Icons.BUTTON_PLUS_MINUS_12
                || icon == Icons.BUTTON_PLUS_MINUS_16 || icon == MaLiLibIcons.BTN_PLUSMINUS_16
                || icon == MaLiLibIcons.BTN_SLIDER || icon == MaLiLibIcons.BTN_TXTFIELD;
    }
}
