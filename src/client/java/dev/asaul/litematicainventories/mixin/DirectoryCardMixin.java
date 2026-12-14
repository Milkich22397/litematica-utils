package dev.asaul.litematicainventories.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import dev.asaul.litematicainventories.InterfaceTheme;
import dev.asaul.litematicainventories.DirectoryCard;
import dev.asaul.litematicainventories.OrbitPreviewInput;
import dev.asaul.litematicainventories.SchematicCardQueue;
import fi.dy.masa.litematica.gui.widgets.WidgetSchematicBrowser;
import fi.dy.masa.malilib.gui.interfaces.IFileBrowserIconProvider;
import fi.dy.masa.malilib.gui.widgets.*;
import fi.dy.masa.malilib.gui.widgets.WidgetFileBrowserBase.*;
import fi.dy.masa.malilib.render.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;

@Mixin(value = WidgetDirectoryEntry.class, remap = false)
public abstract class DirectoryCardMixin implements DirectoryCard {
    @Shadow @Final protected DirectoryEntry entry;
    @Shadow @Final protected IFileBrowserIconProvider iconProvider;
    @Unique private SchematicThumbnailAccess storages$thumbnails;
    @Unique private SchematicCardQueue storages$queue;
    @Unique private List<DirectoryEntry> storages$folderContents;
    @Unique private String storages$displayName;
    @Unique private String storages$extensionBadge;

    @Override public void storages$browser(WidgetSchematicBrowser browser) {
        storages$thumbnails = (SchematicThumbnailAccess) browser;
        storages$queue = ((OrbitPreviewInput) browser).storages$queue();
        String name = entry.getName();
        storages$displayName = name;
        if (entry.getType() != DirectoryEntryType.DIRECTORY) {
            int dot = name.lastIndexOf('.');
            if (dot >= 0) {
                String extension = name.substring(dot).toLowerCase(Locale.ROOT);
                switch (extension) {
                    case ".schematic", ".schem" -> {
                        storages$extensionBadge = extension;
                        storages$displayName = name.substring(0, dot);
                    }
                    case ".litematic", ".nbt" -> storages$displayName = name.substring(0, dot);
                    default -> {}
                }
            }
        }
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
        int nameX = x + 6, nameY = y + size - 14;
        if (folder) {
            var icon = iconProvider.getIconDirectory();
            if (icon != null) {
                icon.renderAt(graphics, nameX, nameY + (font.lineHeight - icon.getHeight()) / 2, 0, false, false);
                nameX += icon.getWidth() + 3;
            }
        }
        int nameWidth = x + size - 6 - nameX;
        String name = storages$displayName;
        if (font.width(name) > nameWidth) name = font.plainSubstrByWidth(name, Math.max(0, nameWidth - font.width("…"))) + "…";
        graphics.text(font, name, nameX, nameY, 0xFFF4F4F4, false);

        if (folder) {
            storages$drawFolder(graphics, x, y, size);
        } else {
            int preview = size - 20;
            if (storages$extensionBadge != null) {
                String badge = storages$extensionBadge;
                int bw = font.width(badge);
                int bx = x + (size - bw) / 2;
                int by = y + (size - 18) / 2;
                graphics.fill(bx - 4, by - 3, bx + bw + 4, by + 11, InterfaceTheme.tone(0xFF464646));
                graphics.text(font, badge, bx, by, 0xFFE7E7E7, false);
            } else if (!storages$drawPreview(graphics, entry, x + (size - preview) / 2, y + 4, preview)) {
                var path = entry.getFullPath();
                boolean oversized = storages$queue.tooLarge(path);
                if (oversized || (storages$isLitematic(entry.getName()) && storages$queue.loading(path))) {
                    var message = net.minecraft.network.chat.Component.translatable(
                            oversized ? "preview.card.too_large" : "preview.card.loading");
                    var lines = font.split(message, preview);
                    int top = y + 4 + (preview - lines.size()*font.lineHeight)/2;
                    for (var line : lines) {
                        graphics.getGuiGraphics().text(font,line,x+(size-font.width(line))/2,top,0xFFBBBBBB,false);
                        top += font.lineHeight;
                    }
                } else {
                    graphics.item(Items.MAP.getDefaultInstance(), x + size / 2 - 8, y + (size - 26) / 2 - 5);
                }
            }
        }
        ci.cancel();
    }

    @Unique private void storages$drawFolder(GuiContext graphics, int x, int y, int size) {
        if (storages$folderContents == null) {
            var path = entry.getFullPath();
            try (var files = Files.list(path)) {
                storages$folderContents = files.filter(p -> storages$isLitematic(p.getFileName().toString()))
                        .filter(p -> Files.isRegularFile(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)).limit(2)
                        .map(p -> new DirectoryEntry(DirectoryEntryType.FILE, path, p.getFileName().toString(), "", false)).toList();
            } catch (java.io.IOException | UncheckedIOException | SecurityException ex) {
                storages$folderContents = List.of();
            }
        }
        int count = storages$folderContents.size();
        if (count == 0) return;
        int preview = (size - 20) / 2;
        int left = x + (size - count * preview) / 2;
        int top = y + (size - 16 - preview) / 2;
        for (int i = 0; i < count; i++) {
            storages$drawPreview(graphics, storages$folderContents.get(i), left + i * preview, top, preview);
        }
    }

    @Unique private boolean storages$drawPreview(GuiContext graphics, DirectoryEntry file, int x, int y, int size) {
        var path = file.getFullPath();
        if (storages$isLitematic(file.getName())) {
            storages$queue.update(path, storages$thumbnails);
            if (storages$queue.loading(path) || storages$queue.tooLarge(path)) return false;
        }
        var texture = storages$thumbnails.storages$previews().get(path);
        if (texture == null) return false;
        var image = Minecraft.getInstance().getTextureManager().getTexture(texture.getLeft());
        var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
        graphics.getGuiGraphics().blit(image.getTextureView(), sampler, x, y, x + size, y + size, 0, 1, 0, 1);
        return true;
    }

    @Unique private static boolean storages$isLitematic(String name) {
        String extension = ".litematic";
        return name.regionMatches(true, name.length() - extension.length(), extension, 0, extension.length());
    }
}
