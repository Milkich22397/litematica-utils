package dev.asaul.litematicainventories.mixin;

import dev.asaul.litematicainventories.PlacementInventories;

import fi.dy.masa.litematica.schematic.placement.*;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = SchematicPlacementManager.class, remap = false)
public abstract class PlacementRemovalMixin {
    @Inject(
            method =
                    "removeSchematicPlacement(Lfi/dy/masa/litematica/schematic/placement/SchematicPlacement;Z)Z",
            at = @At("RETURN"))
    private void storages$forget(
            SchematicPlacement placement, boolean update, CallbackInfoReturnable<Boolean> ci) {
        if (ci.getReturnValueZ()) PlacementInventories.removed(placement);
    }
}
