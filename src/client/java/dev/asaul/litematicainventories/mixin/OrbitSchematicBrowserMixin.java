package dev.asaul.litematicainventories.mixin;

import dev.asaul.litematicainventories.InterfaceTheme;
import com.mojang.blaze3d.platform.NativeImage;
import dev.asaul.litematicainventories.OrbitPreviewInput;
import dev.asaul.litematicainventories.OrbitSchematicModel;
import fi.dy.masa.litematica.gui.GuiSchematicBrowserBase;
import fi.dy.masa.litematica.gui.widgets.WidgetSchematicBrowser;
import fi.dy.masa.litematica.schematic.SchematicMetadata;
import fi.dy.masa.malilib.gui.interfaces.*;
import fi.dy.masa.malilib.gui.widgets.WidgetFileBrowserBase;
import fi.dy.masa.malilib.render.*;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import fi.dy.masa.malilib.util.StringUtils;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

@Mixin(value=WidgetSchematicBrowser.class, remap=false)
public abstract class OrbitSchematicBrowserMixin extends WidgetFileBrowserBase implements OrbitPreviewInput {
    @Shadow @Final protected GuiSchematicBrowserBase parent;
    @Shadow @Final protected int infoWidth, infoHeight;
    @Shadow protected abstract SchematicMetadata getSchematicMetadata(DirectoryEntry entry);

    @Unique private static final int storages$RESOLUTION=512;
    @Unique private Path storages$file;
    @Unique private OrbitSchematicModel storages$model;
    @Unique private List<String> storages$info=List.of();
    @Unique private DynamicTexture storages$texture;
    @Unique private Identifier storages$textureId;
    @Unique private int storages$x,storages$y,storages$size,storages$mouseX,storages$mouseY;
    @Unique private boolean storages$dragging,storages$dirty,storages$smooth;
    @Unique private double storages$yaw,storages$pitch,storages$scale;
    @Unique private long storages$nextFrame,storages$lastZoom;

    protected OrbitSchematicBrowserMixin(int x,int y,int width,int height,IDirectoryCache cache,
            String context,Path directory,ISelectionListener<DirectoryEntry> selection,IFileBrowserIconProvider icons) {
        super(x,y,width,height,cache,context,directory,selection,icons);
    }

    @Inject(method="drawAdditionalContents",at=@At("HEAD"))
    private void storages$mouse(GuiContext graphics,int x,int y,CallbackInfo ci) {
        if (storages$dragging) {
            double dx=x-storages$mouseX,dy=y-storages$mouseY;
            storages$yaw=Math.IEEEremainder(storages$yaw-dx*0.018,2*Math.PI);
            storages$pitch=Math.clamp(storages$pitch+dy*0.018,-1.45,1.45);
            storages$dirty|=dx!=0||dy!=0;
        }
        storages$mouseX=x;
        storages$mouseY=y;
        storages$size=0;
    }

    @Inject(method="drawSelectedSchematicInfo",at=@At("HEAD"),cancellable=true)
    private void storages$drawOrbit(GuiContext graphics,DirectoryEntry entry,CallbackInfo ci) {
        if (!getClass().equals(WidgetSchematicBrowser.class)) return;
        if (entry==null || entry.getType()!=DirectoryEntryType.FILE ||
                !entry.getName().toLowerCase(Locale.ROOT).endsWith(".litematic")) {
            storages$file=null;
            storages$model=null;
            storages$dragging=false;
            return;
        }
        int height=Math.min(infoHeight,parent.getMaxInfoHeight());
        var meta=getSchematicMetadata(entry);
        if(meta==null) return;
        Path path=entry.getFullPath();
        if(!Objects.equals(storages$file,path)) {
            storages$file=path;
            storages$model=OrbitSchematicModel.load(path,meta.getTotalVolume());
            storages$info=storages$describe(meta);
            storages$yaw=0.69;
            storages$pitch=0.48;
            storages$scale=1;
            storages$dirty=true;
            storages$dragging=false;
            storages$nextFrame=0;
            storages$lastZoom=0;
        }
        if(storages$model==null) return;
        int lineHeight=height<155?9:12;
        int header=12+storages$info.size()*lineHeight;
        int size=Math.min(infoWidth-12,height-header-6);
        if(size<32) return;
        int x=posX+totalWidth-infoWidth;
        storages$x=x+(infoWidth-size)/2;
        storages$y=posY+header;
        storages$size=size;
        RenderUtils.drawOutlinedBox(graphics,x,posY,infoWidth,height,InterfaceTheme.tone(0xE0121212),InterfaceTheme.tone(0xFF585858));
        for(int i=0;i<storages$info.size();i++)
            storages$text(graphics,storages$info.get(i),x+6,posY+6+i*lineHeight,i==0?0xFFF4F4F4:0xFFBFBFBF);
        RenderUtils.drawOutlinedBox(graphics,storages$x,storages$y,size,size,InterfaceTheme.tone(0xEF0C0C0C),InterfaceTheme.tone(0xFF424242));
        storages$updateImage();
        if(storages$textureId!=null)
            graphics.blit(RenderPipelines.GUI_TEXTURED,storages$textureId,storages$x,storages$y,0,0,size,size,size,size);
        ci.cancel();
    }

    @Unique private static List<String> storages$describe(SchematicMetadata meta) {
        String prefix="litematica.gui.label.schematic_info.";
        var info=new ArrayList<String>();
        info.add(meta.getName());
        if(!meta.getAuthor().isBlank()) info.add(StringUtils.translate(prefix+"schematic_author",meta.getAuthor()));
        if(meta.getTimeCreated()>0) info.add(StringUtils.translate(prefix+"time_created",DATE_FORMAT.format(new Date(meta.getTimeCreated()))));
        if(meta.hasBeenModified() && meta.getTimeModified()>0)
            info.add(StringUtils.translate(prefix+"time_modified",DATE_FORMAT.format(new Date(meta.getTimeModified()))));
        info.add(StringUtils.translate(prefix+"region_count",meta.getRegionCount()));
        info.add(StringUtils.translate(prefix+"total_blocks_and_volume",meta.getTotalBlocks(),meta.getTotalVolume()));
        var dimensions=meta.getEnclosingSize();
        info.add(StringUtils.translate(prefix+"enclosing_size_value",dimensions.getX()+" × "+dimensions.getY()+" × "+dimensions.getZ()));
        if(meta.getSchematicVersion()>0) info.add(StringUtils.translate(prefix+"version",meta.getSchematicVersion()));
        if(meta.getMinecraftDataVersion()>0)
            info.add(StringUtils.translate(prefix+"schema",meta.getMinecraftVersion(),meta.getMinecraftDataVersion()));
        return List.copyOf(info);
    }

    @Unique private void storages$text(GuiContext graphics,String value,int x,int y,int color) {
        if(value.isEmpty()) return;
        graphics.text(mc.font,mc.font.plainSubstrByWidth(value,infoWidth-12),x,y,color,false);
    }

    @Unique private void storages$updateImage() {
        long now=System.nanoTime();
        boolean smooth=!storages$dragging && now-storages$lastZoom>=130_000_000L;
        if((!storages$dirty && !(smooth && !storages$smooth)) || now<storages$nextFrame) return;
        if(storages$texture==null) {
            storages$textureId=Identifier.fromNamespaceAndPath("litematicainventories","orbit/"+UUID.randomUUID());
            storages$texture=new DynamicTexture(()->"Schematic orbit",new NativeImage(storages$RESOLUTION,storages$RESOLUTION,false));
            mc.getTextureManager().register(storages$textureId,storages$texture);
        }
        var pixels=smooth
                ? storages$model.renderSmooth(storages$RESOLUTION,storages$yaw,storages$pitch,storages$scale)
                : storages$model.render(storages$RESOLUTION,storages$yaw,storages$pitch,storages$scale);
        storages$smooth=smooth;
        var image=storages$texture.getPixels();
        for(int i=0;i<pixels.length;i++) image.setPixel(i%storages$RESOLUTION,i/storages$RESOLUTION,pixels[i]);
        storages$texture.upload();
        storages$dirty=false;
        storages$nextFrame=now+32_000_000;
    }

    @Unique private boolean storages$hit(double x,double y) {
        return storages$size>0 && x>=storages$x && x<storages$x+storages$size
                && y>=storages$y && y<storages$y+storages$size;
    }
    @Override public boolean storages$startOrbit(double x,double y) {
        if(!storages$hit(x,y)) return false;
        storages$mouseX=(int)x;
        storages$mouseY=(int)y;
        storages$dragging=true;
        return true;
    }
    @Override public boolean storages$endOrbit() {
        boolean wasDragging=storages$dragging;
        storages$dragging=false;
        return wasDragging;
    }
    @Override public boolean storages$zoom(double x,double y,double amount) {
        if(!storages$hit(x,y) || amount==0) return false;
        storages$lastZoom=System.nanoTime();
        storages$scale=Math.clamp(storages$scale*Math.pow(1.14,amount),0.4,5);
        storages$dirty=true;
        return true;
    }

    @Inject(method="onClose",at=@At("HEAD"))
    private void storages$close(CallbackInfo ci) {
        storages$release();
    }

    @Override public void removed() {
        storages$release();
        super.removed();
    }

    @Unique private void storages$release() {
        if(storages$textureId!=null) mc.getTextureManager().release(storages$textureId);
        storages$texture=null;
        storages$textureId=null;
        storages$model=null;
        storages$file=null;
        storages$size=0;
        storages$dragging=false;
    }
}
