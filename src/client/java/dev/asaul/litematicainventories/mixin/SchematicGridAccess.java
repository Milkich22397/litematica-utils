package dev.asaul.litematicainventories.mixin;

import fi.dy.masa.malilib.gui.widgets.WidgetListBase;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value = WidgetListBase.class, remap = false)
public interface SchematicGridAccess {
    @Invoker("reCreateListEntryWidgets")
    void storages$rebuildEntries();
}
