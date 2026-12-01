package dev.asaul.litematicainventories.mixin;

import dev.asaul.litematicainventories.StorageSettings;
import dev.asaul.litematicainventories.DirectoryCard;
import dev.asaul.litematicainventories.SchematicBrowserView;
import fi.dy.masa.litematica.gui.widgets.WidgetSchematicBrowser;
import fi.dy.masa.malilib.gui.GuiScrollBar;
import fi.dy.masa.malilib.gui.widgets.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.List;
import dev.asaul.litematicainventories.OrbitPreviewInput;
import net.minecraft.client.input.MouseButtonEvent;
import com.mojang.blaze3d.platform.InputConstants;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = WidgetListBase.class, remap = false)
public abstract class SchematicGridMixin<T, W extends WidgetListEntryBase<T>> {
    @Shadow @Final protected List<T> listContents;
    @Shadow @Final protected List<W> listWidgets;
    @Shadow @Final protected GuiScrollBar scrollBar;
    @Shadow @Final protected int posX, posY;
    @Shadow protected int browserHeight, browserPaddingY, browserEntriesOffsetY, browserEntryWidth;
    @Shadow protected int maxVisibleBrowserEntries;
    @Shadow protected abstract W createListEntryWidget(int x, int y, int index, boolean odd, T entry);

    @Inject(method = "reCreateListEntryWidgets", at = @At("HEAD"), cancellable = true)
    private void storages$grid(CallbackInfo ci) {
        if (!((Object)this instanceof WidgetSchematicBrowser browser)) return;
        // У SchematicPreview свой браузер с интерактивной боковой панелью
        if (browser.getClass() != WidgetSchematicBrowser.class) return;
        var settings = StorageSettings.INSTANCE;
        if (!(SchematicBrowserView.canToggle()
                ? Boolean.TRUE.equals(settings.schematicTiles) : settings.tileInterface)) return;
        int availableHeight = browserHeight - browserPaddingY - browserEntriesOffsetY;
        if (availableHeight < 36 || browserEntryWidth < 48) return;

        int gap = 5;
        int columns = Math.max(1, (browserEntryWidth + gap) / 88);
        int size = Math.min(96, Math.min(availableHeight, (browserEntryWidth + gap) / columns - gap));
        int step = size + gap;
        int rows = Math.max(1, (availableHeight + gap) / step);
        maxVisibleBrowserEntries = columns * rows;
        scrollBar.setMaxValue(Math.max(0, listContents.size() - maxVisibleBrowserEntries));
        int start = Math.min(scrollBar.getValue(), Math.max(0, listContents.size() - maxVisibleBrowserEntries));

        listWidgets.clear();
        for (int offset = 0; offset < maxVisibleBrowserEntries && start + offset < listContents.size(); offset++) {
            int index = start + offset;
            int x = posX + 2 + offset % columns * step;
            int y = posY + 4 + browserEntriesOffsetY + offset / columns * step;
            W widget = createListEntryWidget(x, y, index, (index & 1) != 0, listContents.get(index));
            widget.setWidth(size);
            widget.setHeight(size);
            ((DirectoryCard) widget).storages$browser(browser);
            listWidgets.add(widget);
        }
        ci.cancel();
    }
    @Inject(method="onMouseClicked",at=@At("HEAD"),cancellable=true)
    private void storages$orbitClick(MouseButtonEvent event,boolean doubleClick,CallbackInfoReturnable<Boolean> ci) {
        if(event.button()==InputConstants.MOUSE_BUTTON_LEFT && (Object)this instanceof OrbitPreviewInput orbit
                && orbit.storages$startOrbit(event.x(),event.y())) ci.setReturnValue(true);
    }

    @Inject(method="onMouseReleased",at=@At("HEAD"),cancellable=true)
    private void storages$orbitRelease(MouseButtonEvent event,CallbackInfoReturnable<Boolean> ci) {
        if(event.button()==InputConstants.MOUSE_BUTTON_LEFT && (Object)this instanceof OrbitPreviewInput orbit
                && orbit.storages$endOrbit()) ci.setReturnValue(true);
    }

    @Inject(method="onMouseScrolled",at=@At("HEAD"),cancellable=true)
    private void storages$orbitScroll(double x,double y,double horizontal,double vertical,CallbackInfoReturnable<Boolean> ci) {
        if((Object)this instanceof OrbitPreviewInput orbit && orbit.storages$zoom(x,y,vertical)) ci.setReturnValue(true);
    }}
