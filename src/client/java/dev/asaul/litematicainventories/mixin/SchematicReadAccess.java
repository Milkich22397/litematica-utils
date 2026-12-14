package dev.asaul.litematicainventories.mixin;

import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.malilib.util.data.tag.CompoundData;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.nio.file.Path;

@Mixin(value = LitematicaSchematic.class, remap = false)
public interface SchematicReadAccess {
    @Invoker("<init>")
    static LitematicaSchematic storages$create(Path file) {
        throw new AssertionError();
    }

    @Invoker("readFromData")
    boolean storages$read(CompoundData data);
}
