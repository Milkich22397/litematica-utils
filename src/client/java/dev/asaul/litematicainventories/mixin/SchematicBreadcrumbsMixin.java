package dev.asaul.litematicainventories.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import dev.asaul.litematicainventories.InterfaceTheme;
import dev.asaul.litematicainventories.SchematicBrowserView;
import dev.asaul.litematicainventories.StorageSettings;
import fi.dy.masa.litematica.gui.widgets.WidgetSchematicBrowser;
import fi.dy.masa.malilib.gui.LeftRight;
import fi.dy.masa.malilib.gui.interfaces.IDirectoryNavigator;
import fi.dy.masa.malilib.gui.interfaces.IGuiIcon;
import fi.dy.masa.malilib.gui.widgets.WidgetDirectoryNavigation;
import fi.dy.masa.malilib.gui.widgets.WidgetSearchBar;
import fi.dy.masa.malilib.gui.widgets.WidgetIcon;
import fi.dy.masa.malilib.render.GuiContext;
import fi.dy.masa.malilib.render.RenderUtils;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

@Mixin(value = WidgetDirectoryNavigation.class, remap = false)
public abstract class SchematicBreadcrumbsMixin extends WidgetSearchBar {
    @Shadow @Final protected Path currentDir;
    @Shadow @Final protected Path rootDir;
    @Shadow @Final protected IDirectoryNavigator navigator;
    @Shadow @Final protected WidgetIcon iconOpenDir;

    @Unique private static final int TOGGLE_SIZE = 12;
    @Unique private static final String SEPARATOR = " / ";
    @Unique private List<Path> storages$folders;
    @Unique private final List<Crumb> storages$links = new ArrayList<>();
    private record Crumb(Path folder, int left, int right) {}

    protected SchematicBreadcrumbsMixin(int x, int y, int width, int height, int offset,
                                        IGuiIcon icon, LeftRight alignment) {
        super(x,y,width,height,offset,icon,alignment);
    }

    @Redirect(method = "render", at = @At(value = "INVOKE",
            target = "Lfi/dy/masa/malilib/gui/widgets/WidgetDirectoryNavigation;drawString(Lfi/dy/masa/malilib/render/GuiContext;IIILjava/lang/String;)V"))
    private void storages$drawPath(WidgetDirectoryNavigation widget, GuiContext graphics, int left, int top,
            int color, String fallback, GuiContext context, int mouseX, int mouseY, boolean selected) {
        storages$links.clear();
        if (storages$hasToggle()) {
            storages$drawToggle(graphics,mouseX,mouseY);
            left += TOGGLE_SIZE + 3;
        }
        if (!(navigator instanceof WidgetSchematicBrowser) || storages$folders().isEmpty()) {
            drawString(graphics,left,top,color,textRenderer.plainSubstrByWidth(fallback,Math.max(0,iconSearch.getX()-3-left)));
            return;
        }

        int right = iconSearch.getX()-3;
        int separatorWidth = getStringWidth(SEPARATOR);
        int minLabel = getStringWidth("…");
        var folders = storages$folders();
        int omitted = Math.max(0, folders.size() - Math.max(2,(right-left+separatorWidth)/(minLabel+separatorWidth)));
        int slots = folders.size()-omitted;
        int fullWidth = (folders.size()-1)*separatorWidth;
        for (var folder : folders) fullWidth += getStringWidth(storages$name(folder));
        for (int i=0; i<slots && left<right; i++) {
            Path folder = folders.get(i==0 ? 0 : i+omitted);
            int budget = fullWidth<=right-left ? right-left : (right-left-(slots-i-1)*separatorWidth)/(slots-i);
            String name = storages$name(folder);
            if (getStringWidth(name) > budget) {
                if (budget < minLabel) break;
                name = textRenderer.plainSubstrByWidth(name,budget-minLabel)+"…";
            }
            int end = left + getStringWidth(name);
            boolean ancestor = i < slots-1;
            boolean hovered = ancestor && mouseX>=left && mouseX<end && mouseY>=getY() && mouseY<getY()+getHeight();
            drawString(graphics,left,top,hovered?0xFFFFFFFF:color,name);
            if (ancestor) storages$links.add(new Crumb(folder,left,end));
            if (hovered) graphics.fill(left,top+textRenderer.lineHeight,end,top+textRenderer.lineHeight+1,0xFFFFFFFF);
            left = end;
            fullWidth -= getStringWidth(storages$name(folder))+separatorWidth;
            if (ancestor) {
                drawString(graphics,left,top,color,SEPARATOR);
                left += separatorWidth;
            }
        }
    }

    @Unique private boolean storages$hasToggle() {
        return navigator.getClass()==WidgetSchematicBrowser.class && SchematicBrowserView.canToggle();
    }

    @Unique private int storages$toggleX() { return iconOpenDir.getX()+iconOpenDir.getWidth()+3; }
    @Unique private int storages$toggleY() { return getY()+(getHeight()-TOGGLE_SIZE)/2; }

    @Unique private boolean storages$overToggle(double x, double y) {
        return x>=storages$toggleX() && x<storages$toggleX()+TOGGLE_SIZE
                && y>=storages$toggleY() && y<storages$toggleY()+TOGGLE_SIZE;
    }

    @Unique private void storages$drawToggle(GuiContext graphics, int mouseX, int mouseY) {
        boolean hovered = storages$overToggle(mouseX,mouseY);
        boolean tiles = Boolean.TRUE.equals(StorageSettings.INSTANCE.schematicTiles);
        int x=storages$toggleX(), y=storages$toggleY();
        InterfaceTheme.drawButton(graphics.getGuiGraphics(),x,y,TOGGLE_SIZE,TOGGLE_SIZE,true,hovered);
        int color=hovered?0xFFFFFFFF:0xFFCCCCCC;
        if (tiles) {
            for (int dy=3;dy<=7;dy+=4) {
                graphics.fill(x+3,y+dy,x+5,y+dy+2,color);
                graphics.fill(x+7,y+dy,x+9,y+dy+2,color);
            }
        } else {
            for (int dy=3;dy<=9;dy+=3) graphics.fill(x+3,y+dy,x+9,y+dy+1,color);
        }
    }

    @Inject(method = "postRenderHovered", at = @At("TAIL"))
    private void storages$toggleHint(GuiContext graphics, int mouseX, int mouseY, boolean selected, CallbackInfo ci) {
        if (isSearchOpen() || !storages$hasToggle() || !storages$overToggle(mouseX,mouseY)) return;
        String key = Boolean.TRUE.equals(StorageSettings.INSTANCE.schematicTiles)
                ? "ui.schematics.show_list" : "ui.schematics.show_tiles";
        RenderUtils.drawHoverText(graphics,mouseX,mouseY,List.of(Component.translatable(key).getString()));
    }

    @Unique private static String storages$name(Path folder) {
        return folder.getFileName()==null ? folder.toString() : folder.getFileName().toString();
    }

    @Unique private List<Path> storages$folders() {
        if (storages$folders != null) return storages$folders;
        var root = rootDir.toAbsolutePath().normalize();
        var current = currentDir.toAbsolutePath().normalize();
        var folders = new ArrayList<Path>();
        if (current.startsWith(root)) {
            for (Path folder = current; !folder.equals(root); folder = folder.getParent()) folders.add(folder);
            folders.add(root);
            folders = new ArrayList<>(folders.reversed());
        }
        return storages$folders = folders;
    }

    @Inject(method = "onMouseClickedImpl", at = @At("HEAD"), cancellable = true)
    private void storages$openFolder(MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> ci) {
        if (isSearchOpen() || event.button()!=InputConstants.MOUSE_BUTTON_LEFT
                || event.y()<getY() || event.y()>=getY()+getHeight()) return;
        if (storages$hasToggle() && storages$overToggle(event.x(),event.y())) {
            var settings = StorageSettings.INSTANCE;
            settings.schematicTiles = !Boolean.TRUE.equals(settings.schematicTiles);
            ((SchematicGridAccess)navigator).storages$rebuildEntries();
            StorageSettings.save();
            ci.setReturnValue(true);
            return;
        }
        for (var link : storages$links) {
            if (event.x()>=link.left() && event.x()<link.right()) {
                if (Files.isDirectory(link.folder())) navigator.switchToDirectory(link.folder());
                ci.setReturnValue(true);
                return;
            }
        }
    }
}
