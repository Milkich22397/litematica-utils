package dev.asaul.litematicainventories.mixin;

import dev.asaul.litematicainventories.InterfaceTheme;
import dev.asaul.litematicainventories.DirectoryCard;
import dev.asaul.litematicainventories.OrbitSchematicModel;
import fi.dy.masa.litematica.gui.widgets.WidgetSchematicBrowser;
import fi.dy.masa.malilib.gui.widgets.*;
import fi.dy.masa.malilib.gui.widgets.WidgetFileBrowserBase.*;
import fi.dy.masa.malilib.render.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.nio.file.Files;
import java.util.List;

@Mixin(value = WidgetDirectoryEntry.class, remap = false)
public abstract class DirectoryCardMixin implements DirectoryCard {
    @Shadow @Final protected DirectoryEntry entry;
    @Unique private static long storages$nextPreview;
    @Unique private SchematicThumbnailAccess storages$thumbnails;
    @Unique private List<DirectoryEntry> storages$folderContents;
    @Unique private static long storages;

    @Override public void storages$browser(WidgetSchematicBrowser browser) {
        storages$thumbnails = (SchematicThumbnailAccess) browser;
    }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void storages$renderCard(GuiContext graphics, int mouseX, int mouseY, boolean selected, CallbackInfo ci) {
        if (storages$thumbnails == null) return;
        var widget = (WidgetDirectoryEntry)(Object)this;
        int x = widget.getX(), y = widget.getY(), size = widget.getWidth();
        boolean folder = entry.getType() == DirectoryEntryType.DIRECTORY;
        boolean hovered = widget.isMouseOver(mouseX, mouseY);
        RenderUtils.drawOutlinedBox(graphics, x, y, size, size,
                selected ? InterfaceTheme.tone(0xD0464646) : hovered ? InterfaceTheme.tone(0xD0303030) : InterfaceTheme.tone(0xC0171717),
                selected ? InterfaceTheme.tone(0xFFCDCDCD) : hovered ? InterfaceTheme.tone(0xFF777777) : InterfaceTheme.tone(0xFF444444));
        var font = Minecraft.getInstance().font;
        String name = folder ? entry.getName() : entry.getName().replaceFirst("(?i)\\.(litematic|schematic|schem|nbt)$", "");
        if (font.width(name) > size - 12) name = font.plainSubstrByWidth(name, size - 18) + "…";
        graphics.text(font, name, x + 6, y + size - 14, 0xFFF4F4F4, false);

        if (folder) {
            storages$drawFolder(graphics, x, y, size);
        } else {
            int preview = size - 20;
            String lower = entry.getName().toLowerCase(java.util.Locale.ROOT);
            if (lower.endsWith(".schematic") || lower.endsWith(".schem")) {
                String badge = lower.endsWith(".schematic") ? ".schematic" : ".schem";
                int bw = font.width(badge);
                int bx = x + (size - bw) / 2;
                int by = y + (size - 18) / 2;
                graphics.fill(bx - 4, by - 3, bx + bw + 4, by + 11, InterfaceTheme.tone(0xFF464646));
                graphics.text(font, badge, bx, by, 0xFFE7E7E7, false);
            } else if (!storages$drawPreview(graphics, entry, x + (size - preview) / 2, y + 4, preview)) {
                graphics.item(Items.MAP.getDefaultInstance(), x + size / 2 - 8, y + (size - 26) / 2 - 5);
            }
        }
        ci.cancel();
    }

    @Unique private void storages$drawFolder(GuiContext graphics, int x, int y, int size) {
        if (storages$folderContents == null) {
            var path = entry.getFullPath();
            try (var files = Files.list(path)) {
                storages$folderContents = files.filter(p -> p.getFileName().toString().endsWith(".litematic"))
                        .filter(p -> Files.isRegularFile(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)).limit(2)
                        .map(p -> new DirectoryEntry(DirectoryEntryType.FILE, path, p.getFileName().toString(), "", false)).toList();
            } catch (java.io.IOException | SecurityException ex) {
                storages$folderContents = List.of();
            }
        }
        int icon = Math.min(34, size - 18);
        int left = x + (size - icon) / 2;
        int top = y + (size - 16 - icon) / 2;
        int tabWidth = icon * 5 / 12;
        int seam = top + icon * 2 / 5;
        int bottom = top + icon;
        int right = left + icon;

        // The tab steps down into the folder's taller back panel.
        graphics.fill(left + 1, top, left + tabWidth, top + 2, InterfaceTheme.tone(0xFF939393));
        graphics.fill(left, top + 2, left + tabWidth + 2, top + 6, InterfaceTheme.tone(0xFF666666));
        graphics.fill(left, top + 6, right - 2, bottom - 2, InterfaceTheme.tone(0xFF444444));
        graphics.fill(left + 1, top + 6, right - 2, top + 7, InterfaceTheme.tone(0xFF939393));

        int cardSize = icon * 2 / 5;
        for (int i = 0; i < storages$folderContents.size(); i++) {
            int cardX = left + icon / 6 + i * (cardSize - 2);
            int cardY = top + 2 + i * 3;
            RenderUtils.drawOutlinedBox(graphics, cardX, cardY, cardSize, cardSize,
                    InterfaceTheme.tone(0xFF404040), InterfaceTheme.tone(0xFFBBBBBB));
            storages$drawPreview(graphics, storages$folderContents.get(i),
                    cardX + 1, cardY + 1, cardSize - 2);
        }

        // Keep the pixel corners and a raised lip instead of a flat label across the front.
        graphics.fill(left + 2, seam, right - 1, seam + 1, InterfaceTheme.tone(0xFFAAAAAA));
        graphics.fill(left + 1, seam + 1, right, bottom - 2, InterfaceTheme.tone(0xFF717171));
        graphics.fill(left + 1, seam + 1, left + 2, bottom - 2, InterfaceTheme.tone(0xFF999999));
        graphics.fill(right - 2, seam + 2, right, bottom - 2, InterfaceTheme.tone(0xFF555555));
        graphics.fill(left + 2, bottom - 2, right - 2, bottom, InterfaceTheme.tone(0xFF414141));
    }

    @Unique private boolean storages$drawPreview(GuiContext graphics, DirectoryEntry file, int x, int y, int size) {
        var metadata = storages$thumbnails.storages$metadata(file);
        if (metadata != null && !storages$thumbnails.storages$previews().containsKey(file.getFullPath())
                && (metadata.getPreviewImagePixelData() == null || metadata.getPreviewImagePixelData().length == 0)
                && OrbitSchematicModel.supportsVolume(metadata.getTotalVolume())
                && System.nanoTime() >= storages$nextPreview) {
            storages$nextPreview = System.nanoTime() + 45_000_000L;
            var pixels = dev.asaul.litematicainventories.SchematicCardPreview.generate(file.getFullPath(), metadata.getTotalVolume());
            metadata.setPreviewImagePixelData(pixels == null ? new int[2] : pixels);
            if (pixels != null) storages$thumbnails.storages$createPreview(file.getFullPath(), metadata);
        }
        var texture = storages$thumbnails.storages$previews().get(file.getFullPath());
        if (texture == null) return false;
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture.getLeft(), x, y, 0, 0, size, size, size, size);
        return true;
    }
}
