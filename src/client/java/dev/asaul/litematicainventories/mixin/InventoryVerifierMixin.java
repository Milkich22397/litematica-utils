package dev.asaul.litematicainventories.mixin;
import dev.asaul.litematicainventories.*;
import fi.dy.masa.litematica.gui.GuiSchematicVerifier;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(value=GuiSchematicVerifier.class,remap=false)
public abstract class InventoryVerifierMixin {
    @Inject(method="initGui",at=@At("RETURN"))
    private void storages$contents(CallbackInfo ci){var self=(GuiSchematicVerifier)(Object)this;String text=Component.translatable("verify.title").getString();int w=Minecraft.getInstance().font.width(text)+12;self.addButton(new ButtonGeneric(self.getScreenWidth()-w-12,4,w,18,text),(b,m)->Minecraft.getInstance().setScreenAndShow(new InventoryVerifierScreen(self,self.getPlacement())));}
}
