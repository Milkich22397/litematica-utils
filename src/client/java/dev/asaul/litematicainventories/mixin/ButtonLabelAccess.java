package dev.asaul.litematicainventories.mixin;

import fi.dy.masa.malilib.gui.button.ButtonBase;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = ButtonBase.class, remap = false)
public interface ButtonLabelAccess {
    @Accessor("displayString")
    String storages$label();
}
