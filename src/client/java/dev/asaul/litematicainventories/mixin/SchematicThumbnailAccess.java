package dev.asaul.litematicainventories.mixin;

import fi.dy.masa.litematica.gui.widgets.WidgetSchematicBrowser;
import fi.dy.masa.litematica.schematic.SchematicMetadata;
import fi.dy.masa.malilib.gui.widgets.WidgetFileBrowserBase.DirectoryEntry;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.apache.commons.lang3.tuple.Pair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.*;
import java.nio.file.Path;
import java.util.Map;

@Mixin(value = WidgetSchematicBrowser.class, remap = false)
public interface SchematicThumbnailAccess {
    @Invoker("getSchematicMetadata") SchematicMetadata storages$metadata(DirectoryEntry entry);
    @Invoker("createPreviewImage") void storages$createPreview(Path file, SchematicMetadata metadata);
    @Accessor("cachedPreviewImages") Map<Path, Pair<Identifier, DynamicTexture>> storages$previews();
}
