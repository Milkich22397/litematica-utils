package dev.asaul.litematicainventories.mixin;

import fi.dy.masa.litematica.materials.MaterialListPlacement;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = MaterialListPlacement.class, remap = false)
public interface MaterialListPlacementAccess {
    @Accessor("placement")
    SchematicPlacement storage$placement();
}
