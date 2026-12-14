package dev.asaul.litematicainventories.mixin;

import dev.asaul.litematicainventories.ClientScreenAccess;
import dev.asaul.litematicainventories.ExpandedSchematicScreen;

import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
public abstract class ExpandedPreviewMouseMixin {
    @Group(name = "storages$previewLook", min = 1, max = 1)
    @Inject(method = "onMove(JDDDD)V", at = @At("HEAD"), require = 0)
    private void storages$lookRelative(
            long window, double x, double y, double dx, double dy, CallbackInfo ci) {
        if (ClientScreenAccess.get(Minecraft.getInstance())
                instanceof ExpandedSchematicScreen preview) {
            preview.lookRelative(dx, dy);
        }
    }

    @Group(name = "storages$previewLook", min = 1, max = 1)
    @Inject(method = "onMove(JDD)V", at = @At("HEAD"), require = 0)
    private void storages$lookAbsolute(long window, double x, double y, CallbackInfo ci) {
        if (ClientScreenAccess.get(Minecraft.getInstance())
                instanceof ExpandedSchematicScreen preview) {
            preview.lookAbsolute(x, y);
        }
    }
}
