package dev.asaul.litematicainventories.mixin;

import dev.asaul.litematicainventories.ChestTrackerSearch;
import fi.dy.masa.litematica.gui.widgets.WidgetMaterialListEntry;
import fi.dy.masa.litematica.materials.MaterialListEntry;
import dev.asaul.litematicainventories.ResourceSearchButton;
import fi.dy.masa.malilib.gui.button.*;
import fi.dy.masa.malilib.gui.widgets.WidgetListEntrySortable;
import fi.dy.masa.malilib.render.GuiContext;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=WidgetMaterialListEntry.class,remap=false)
public abstract class MaterialSearchRowMixin extends WidgetListEntrySortable<MaterialListEntry> {
    @Shadow @Final private MaterialListEntry entry;
    @Unique private ButtonBase storages$search;
    protected MaterialSearchRowMixin(int x,int y,int width,int height,MaterialListEntry entry,int index){super(x,y,width,height,entry,index);}
    @Inject(method="render",at=@At("HEAD"))
    private void storages$searchButton(GuiContext context,int mx,int my,boolean selected,CallbackInfo ci){
        if(entry==null||storages$search!=null||!ChestTrackerSearch.canSearch())return;
        // Ждём, пока Chest Tracker добавит свои кнопки в строку
        storages$search=subWidgets.stream().filter(w->w instanceof ButtonBase b&&((ButtonLabelAccess)b).storages$label().equals("Search")).map(w->(ButtonBase)w).findFirst().orElse(null);
        int left=x+width;
        for(var widget:subWidgets)if(widget instanceof ButtonBase&&widget!=storages$search)left=Math.min(left,widget.getX());
        String hint=Component.translatable("storage.chesttracker.search").getString();
        if(storages$search==null){
            var button=new ResourceSearchButton(Math.max(x,left-22),y+1,Math.min(20,height-2));
            storages$search=addButton(button,(b,mouse)->ChestTrackerSearch.search(entry.getStack()));
        }else{
            // Кнопка поиска уже есть? Используем её
            String label=Component.translatable("storage.chesttracker.search_button").getString();
            storages$search.setDisplayString(label);
            int labelWidth=net.minecraft.client.Minecraft.getInstance().font.width(label);
            storages$search.setWidth(Math.max(storages$search.getWidth(), labelWidth+10));
            storages$search.setX(Math.max(x,left-storages$search.getWidth()-2));
            storages$search.setHoverStrings(hint);
            storages$search.setActionListener((b,mouse)->ChestTrackerSearch.search(entry.getStack()));
        }
    }
}
