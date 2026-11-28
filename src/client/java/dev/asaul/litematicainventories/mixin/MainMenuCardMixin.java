package dev.asaul.litematicainventories.mixin;

import dev.asaul.litematicainventories.InterfaceTheme;
import dev.asaul.litematicainventories.MenuCard;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import fi.dy.masa.malilib.render.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ButtonGeneric.class, remap = false)
public abstract class MainMenuCardMixin implements MenuCard {
    @Unique private boolean storages$card;
    @Override public void storages$useCard() {
        storages$card = true;
        var button = (ButtonGeneric)(Object)this;
        button.setRenderDefaultBackground(false);
    }

    @Inject(method = "render", at = @At("HEAD"))
    private void storages$background(GuiContext graphics, int mouseX, int mouseY, boolean selected, CallbackInfo ci) {
        if (!storages$card) return;
        var button = (ButtonGeneric)(Object)this;
        boolean hovered = button.isMouseOver(mouseX, mouseY);
        RenderUtils.drawOutlinedBox(graphics, button.getX(), button.getY(), button.getWidth(), button.getHeight(),
                hovered ? InterfaceTheme.tone(0xE0343434) : InterfaceTheme.tone(0xD0131313), hovered ? InterfaceTheme.tone(0xFFBBBBBB) : InterfaceTheme.tone(0xFF555555));
    }
}
