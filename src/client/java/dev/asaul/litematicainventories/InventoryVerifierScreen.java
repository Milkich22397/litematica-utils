package dev.asaul.litematicainventories;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Container contents tab reached from the native Schematic Verifier. */
public final class InventoryVerifierScreen extends GuiBase {
    private final Screen previous;private final SchematicPlacement placement;private int page;
    public InventoryVerifierScreen(Screen previous,SchematicPlacement placement){this.previous=previous;this.placement=placement;setParent(previous);title=tr("verify.title");useTitleHierarchy=false;}
    private static String tr(String key,Object... args){return Component.translatable(key,args).getString();}
    @Override public void initGui(){super.initGui();var rows=PlacementInventories.results(placement);int count=Math.max(1,(height-110)/24);int pages=Math.max(1,(rows.size()+count-1)/count);page=Math.clamp(page,0,pages-1);
        addLabel(12,24,width-24,20,0xFFAAAAAA,tr("verify.hint"));
        for(int i=page*count;i<Math.min(rows.size(),(page+1)*count);i++){var r=rows.get(i);var pos=r.pos();String text=pos.getX()+", "+pos.getY()+", "+pos.getZ()+" — "+tr("verify."+r.status());
            var button=new ButtonGeneric(12,48+(i-page*count)*24,width-24,20,text);if(!r.details().isEmpty())button.setHoverStrings(r.details().toArray(String[]::new));
            addButton(button,(b,m)->{StorageLocator.showPosition(pos);mc.setScreenAndShow(null);});
        }
        addButton(new ButtonGeneric(12,height-50,65,20,"<"),(b,m)->{page=Math.max(0,page-1);initGui();});
        addButton(new ButtonGeneric(81,height-50,65,20,">"),(b,m)->{page=Math.min(pages-1,page+1);initGui();});
        addButton(new ButtonGeneric(150,height-50,Math.max(65,width-162),20,tr("verify.refresh")),(b,m)->initGui());
        addButton(new ButtonGeneric(width/2-60,height-26,120,20,Component.translatable("gui.done").getString()),(b,m)->onClose());
    }
    @Override public void onClose(){mc.setScreenAndShow(previous);}
}
