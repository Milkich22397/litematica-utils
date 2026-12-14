package dev.asaul.litematicainventories.mixin;

import dev.asaul.litematicainventories.StorageOverlayRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.inventory.SlotWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;

@Mixin(SlotWidget.class)
abstract class SlotWidgetMixin {
    @Shadow public abstract Slot slot();

    @Inject(method = "extractWidgetRenderState", at = @At("HEAD"))
    private void storage$background(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        SlotWidget widget = (SlotWidget) (Object) this;
        Slot slot = slot();
        graphics.pose().pushMatrix().translate(widget.getX() - slot.x, widget.getY() - slot.y);
        try {
            StorageOverlayRenderer.background(graphics, slot);
        } finally {
            graphics.pose().popMatrix();
        }
    }

    @Inject(method = "extractWidgetRenderState", at = @At("RETURN"))
    private void storage$ghost(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        SlotWidget widget = (SlotWidget) (Object) this;
        Slot slot = slot();
        graphics.pose().pushMatrix().translate(widget.getX() - slot.x, widget.getY() - slot.y);
        try {
            StorageOverlayRenderer.slot(graphics, slot);
        } finally {
            graphics.pose().popMatrix();
        }
    }

    @Redirect(method = "updateTooltip", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/inventory/SlotWidget$TooltipProvider;forSlot(Lnet/minecraft/world/inventory/Slot;)Lnet/minecraft/client/gui/components/Tooltip;"))
    private Tooltip storage$tooltip(SlotWidget.TooltipProvider provider, Slot slot) {
        var details = StorageOverlayRenderer.tooltip(slot);
        if (details.isEmpty()) return provider.forSlot(slot);
        if (!slot.hasItem()) {
            var text = Component.empty();
            for (var line : details) {
                if (!text.getSiblings().isEmpty()) text.append("\n");
                text.append(line);
            }
            return Tooltip.create(text);
        }
        var stack = slot.getItem();
        var lines = new ArrayList<>(Screen.getTooltipFromItem(Minecraft.getInstance(), stack));
        lines.addAll(details);
        return Tooltip.createForItem(lines, stack);
    }

    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true)
    private void storage$nestedPage(double x, double y, double horizontal, double vertical,
                                    CallbackInfoReturnable<Boolean> cir) {
        if (StorageOverlayRenderer.scrollNested(slot(), vertical)) cir.setReturnValue(true);
    }
}
