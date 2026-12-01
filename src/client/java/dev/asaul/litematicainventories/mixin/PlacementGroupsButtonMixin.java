package dev.asaul.litematicainventories.mixin;

import dev.asaul.litematicainventories.PlacementPreviewScreen;
import dev.asaul.litematicainventories.SchematicGroupsScreen;
import dev.asaul.litematicainventories.StorageGroups;
import fi.dy.masa.litematica.gui.GuiPlacementConfiguration;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=GuiPlacementConfiguration.class,remap=false)
public abstract class PlacementGroupsButtonMixin {
    @Inject(method="getBrowserHeight",at=@At("RETURN"),cancellable=true)
    private void storages$bindingRoom(CallbackInfoReturnable<Integer> ci){
        var screen=(GuiPlacementConfiguration)(Object)this;
        if(screen.getScreenHeight()<360)ci.setReturnValue(Math.max(22,ci.getReturnValue()-26));
    }

    @Inject(method="initGui",at=@At("RETURN"))
    private void storages$bindingButton(CallbackInfo ci){
        var screen=(GuiPlacementConfiguration)(Object)this;
        var client=Minecraft.getInstance();
        var schematic=screen.getSchematicPlacement().getSchematic();
        int height=screen.getScreenHeight();
        String label=Component.translatable("storages.binding.placement").getString();
        int w=Math.min(130,client.font.width(label)+12);
        int x=height<360?12:screen.getScreenWidth()-w-10;
        int y=height-(height<360?46:27);
        var button=new ButtonGeneric(x,y,w,20,client.font.plainSubstrByWidth(label,w-8));
        boolean saved=StorageGroups.fileId(schematic)!=null;
        button.setEnabled(saved);
        button.setHoverStrings(saved?label:Component.translatable("storages.groups.save_first").getString());
        screen.addButton(button,(b,m)->client.setScreenAndShow(new SchematicGroupsScreen(screen,schematic)));
        String previewLabel=Component.translatable("placement.preview.open").getString();
        int previewWidth=Math.min(132,client.font.width(previewLabel)+12);
        int previewX=height<360?x+w+4:x-previewWidth-4;
        var preview=new ButtonGeneric(previewX,y,previewWidth,20,client.font.plainSubstrByWidth(previewLabel,previewWidth-8));
        preview.setEnabled(client.level!=null);
        preview.setHoverStrings(previewLabel);
        screen.addButton(preview,(b,m)->client.setScreenAndShow(new PlacementPreviewScreen(screen,screen.getSchematicPlacement())));
    }
}
