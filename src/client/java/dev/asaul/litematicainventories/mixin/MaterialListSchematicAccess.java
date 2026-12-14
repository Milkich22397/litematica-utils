package dev.asaul.litematicainventories.mixin;

import com.google.common.collect.ImmutableList;

import fi.dy.masa.litematica.materials.MaterialListSchematic;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = MaterialListSchematic.class, remap = false)
public interface MaterialListSchematicAccess {
    @Accessor("schematic")
    LitematicaSchematic storage$schematic();

    @Accessor("regions")
    ImmutableList<String> storage$regions();
}
