package dev.asaul.litematicainventories;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class InventoryVerifierScreen extends GuiBase {
    private final Screen previous;private final SchematicPlacement placement;private int page;
    private java.util.List<PlacementInventories.Result> rows;
    private final java.util.Set<net.minecraft.core.BlockPos> positions=new java.util.HashSet<>();
    private final java.util.Set<Long> chunks=new java.util.HashSet<>();
    private static long chunk(int x,int z){return ((long)x<<32) | (z&0xffffffffL);}
    void chunkChanged(int x,int z){if(chunks.contains(chunk(x,z)))rows=null;}
    private long revision, expires;
    void blockChanged(net.minecraft.core.BlockPos pos) {
        if(positions.contains(pos))rows=null;
    }
    @Override public void tick(){
        super.tick();
        if(mc.level!=null && (rows==null || revision!=PlacementInventories.revision() || System.currentTimeMillis()>=expires))
            initGui();
    }
    private int transform;
    public InventoryVerifierScreen(Screen previous,SchematicPlacement placement){this.previous=previous;this.placement=placement;setParent(previous);title=tr("verify.title");useTitleHierarchy=false;}
    private static String tr(String key,Object... args){return Component.translatable(key,args).getString();}
    @Override public void initGui(){super.initGui();
        int current=java.util.Objects.hash(placement.getOrigin(),placement.getRotation(),placement.getMirror(),
                placement.isEnabled(),placement.getEnabledRelativeSubRegionPlacements(),StorageSettings.INSTANCE.ttlHours);
        if(rows==null || transform!=current || revision!=PlacementInventories.revision() || System.currentTimeMillis()>=expires){
            rows=PlacementInventories.results(placement);
            positions.clear();
            chunks.clear();
            for(var row:rows){
                positions.add(row.pos());
                chunks.add(chunk(row.pos().getX()>>4,row.pos().getZ()>>4));
            }
            revision=PlacementInventories.revision();
            transform=current;
            expires=PlacementInventories.expiry(placement);
        }
        int count=Math.max(1,(height-110)/24);int pages=Math.max(1,(rows.size()+count-1)/count);page=Math.clamp(page,0,pages-1);
        addLabel(12,24,width-24,20,0xFFAAAAAA,tr("verify.hint"));
        for(int i=page*count;i<Math.min(rows.size(),(page+1)*count);i++){var r=rows.get(i);var pos=r.pos();String text=pos.getX()+", "+pos.getY()+", "+pos.getZ()+" — "+tr("verify."+r.status());
            var button=new ButtonGeneric(12,48+(i-page*count)*24,width-24,20,text);if(!r.details().isEmpty())button.setHoverStrings(r.details().toArray(String[]::new));
            addButton(button,(b,m)->{StorageLocator.showPosition(pos);mc.setScreenAndShow(null);});
        }
        addButton(new ButtonGeneric(12,height-50,65,20,"<"),(b,m)->{page=Math.max(0,page-1);initGui();});
        addButton(new ButtonGeneric(81,height-50,65,20,">"),(b,m)->{page=Math.min(pages-1,page+1);initGui();});
        addButton(new ButtonGeneric(150,height-50,Math.max(65,width-162),20,tr("verify.refresh")),(b,m)->{rows=null;initGui();});
        addButton(new ButtonGeneric(width/2-60,height-26,120,20,Component.translatable("gui.done").getString()),(b,m)->onClose());
    }
    @Override public void onClose(){mc.setScreenAndShow(previous);}
}
