package dev.asaul.litematicainventories.mixin;

import dev.asaul.litematicainventories.ExpandedSchematicScreen;
import dev.asaul.litematicainventories.InterfaceTheme;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import com.mojang.blaze3d.platform.NativeImage;
import dev.asaul.litematicainventories.OrbitPreviewInput;
import dev.asaul.litematicainventories.OrbitSchematicModel;
import dev.asaul.litematicainventories.SchematicCardQueue;
import dev.asaul.litematicainventories.SchematicCardPreview;
import java.util.concurrent.CompletableFuture;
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
    @Unique private final SchematicCardQueue storages$queue=new SchematicCardQueue();
    @Unique private Path storages$file;
    @Unique private Object storages$resourceModels;
    @Unique private OrbitSchematicModel storages$model;
    @Unique private CompletableFuture<SchematicCardPreview.OrbitFrame> storages$pending;
    @Unique private List<String> storages$info=List.of();
    @Unique private List<FormattedCharSequence> storages$infoLines=List.of();
    @Unique private int storages$infoOffset,storages$visibleInfoLines,storages$panelX;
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

    @Override public SchematicCardQueue storages$queue() { return storages$queue; }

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
            storages$cancelPreview();
            storages$file=null;
            storages$model=null;
            storages$dragging=false;
            return;
        }
        int height=Math.min(infoHeight,parent.getMaxInfoHeight());
        var meta=getSchematicMetadata(entry);
        if(meta==null) return;
        Path path=entry.getFullPath();
        var models=mc.getModelManager().getBlockStateModelSet();
        SchematicCardPreview.OrbitFrame firstFrame=null;
        if(!Objects.equals(storages$file,path) || storages$resourceModels!=models) {
            storages$resourceModels=models;
            storages$file=path;
            storages$cancelPreview();
            storages$model=null;
            if (OrbitSchematicModel.supportsVolume(meta.getTotalVolume())) {
                storages$pending=SchematicCardPreview.requestOrbit(path,meta.getTotalVolume(),storages$RESOLUTION);
            }
            storages$info=storages$describe(meta);
            var lines=new ArrayList<FormattedCharSequence>();
            for (String line : storages$info) {
                lines.addAll(mc.font.split(Component.literal(line),Math.max(1,infoWidth-12)));
            }
            storages$infoLines=List.copyOf(lines);
            storages$infoOffset=0;
            storages$yaw=0.69;
            storages$pitch=0.48;
            storages$scale=1;
            storages$dirty=true;
            storages$dragging=false;
            storages$nextFrame=0;
            storages$lastZoom=0;
        } else if (storages$pending!=null && storages$pending.isDone()) {
            firstFrame=storages$pending.getNow(null);
            storages$pending=null;
            if (firstFrame!=null) storages$model=firstFrame.model();
        }
        var thumbnails=(SchematicThumbnailAccess)this;
        var still=storages$model==null ? thumbnails.storages$previews().get(path) : null;
        int lineHeight=height<155?9:12;
        int x=posX+totalWidth-infoWidth;
        storages$panelX=x;
        int minPreview=height>=85 && infoWidth>=44 ? 32 : 0;
        storages$visibleInfoLines=Math.min(storages$infoLines.size(),Math.max(0,(height-18-minPreview)/lineHeight));
        storages$infoOffset=Math.min(storages$infoOffset,storages$infoLines.size()-storages$visibleInfoLines);
        int header=12+storages$visibleInfoLines*lineHeight;
        int size=Math.min(infoWidth-12,height-header-6);
        RenderUtils.drawOutlinedBox(graphics,x,posY,infoWidth,height,InterfaceTheme.tone(0xE0121212),InterfaceTheme.tone(0xFF585858));
        for (int i=0;i<storages$visibleInfoLines;i++) {
            int row=i+storages$infoOffset;
            graphics.getGuiGraphics().text(mc.font,storages$infoLines.get(row),x+6,posY+6+i*lineHeight,
                    row==0?0xFFF4F4F4:0xFFBFBFBF,false);
        }
        if (size<32) {
            ci.cancel();
            return;
        }
        storages$x=x+(infoWidth-size)/2;
        storages$y=posY+header;
        storages$size=size;
        RenderUtils.drawOutlinedBox(graphics,storages$x,storages$y,size,size,InterfaceTheme.tone(0xEF0C0C0C),InterfaceTheme.tone(0xFF424242));
        if (storages$model!=null) {
            if (firstFrame!=null) {
                storages$upload(firstFrame.pixels());
                storages$dirty=false;
                storages$smooth=false;
                storages$lastZoom=System.nanoTime();
            } else {
                storages$updateImage();
            }
        }
        var textureId=still!=null ? still.getLeft() : storages$model==null ? null : storages$textureId;
        if(textureId!=null)
            graphics.blit(RenderPipelines.GUI_TEXTURED,textureId,storages$x,storages$y,0,0,size,size,size,size);
        if (storages$model!=null) {
            int bx=storages$x+size-19,by=storages$y+3;
            boolean hovered=storages$expandHit(storages$mouseX,storages$mouseY);
            if (InterfaceTheme.usesTileButtons()) InterfaceTheme.drawButton(graphics.getGuiGraphics(),bx,by,16,16,true,hovered);
            else graphics.blitSprite(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED,
                    net.minecraft.resources.Identifier.withDefaultNamespace(hovered?"widget/button_highlighted":"widget/button"),bx,by,16,16);
            graphics.text(mc.font,"↗",bx+4,by+4,0xFFFFFFFF,false);
            if (hovered) graphics.getGuiGraphics().setTooltipForNextFrame(mc.font,
                    List.of(Component.translatable("preview.expand")),java.util.Optional.empty(),storages$mouseX,storages$mouseY);
        }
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
        info.add(StringUtils.translate(prefix+"total_volume",meta.getTotalVolume()));
        info.add(StringUtils.translate(prefix+"total_blocks",meta.getTotalBlocks()));
        var dimensions=meta.getEnclosingSize();
        info.add(StringUtils.translate(prefix+"enclosing_size_value",dimensions.getX()+" × "+dimensions.getY()+" × "+dimensions.getZ()));
        if(meta.getSchematicVersion()>0) info.add(StringUtils.translate(prefix+"version",meta.getSchematicVersion()));
        if(meta.getMinecraftDataVersion()>0)
            info.add(StringUtils.translate(prefix+"schema",meta.getMinecraftVersion(),meta.getMinecraftDataVersion()));
        return List.copyOf(info);
    }

    @Unique private OrbitSchematicModel.BrowserRenderer storages$renderer;
    @Unique private CompletableFuture<int[]> storages$frame;
    @Unique private boolean storages$frameSmooth;

    @Unique private void storages$updateImage() {
        if(storages$frame!=null){
            if(!storages$frame.isDone())return;
            var pixels=storages$frame.getNow(null);
            storages$frame=null;
            if(pixels!=null)storages$upload(pixels);
            storages$smooth=storages$frameSmooth;
        }
        long now=System.nanoTime();
        boolean smooth=!storages$dragging && now-storages$lastZoom>=130_000_000L;
        if((!storages$dirty && !(smooth && !storages$smooth)) || now<storages$nextFrame) return;
        if(storages$renderer==null)storages$renderer=new OrbitSchematicModel.BrowserRenderer();
        storages$frameSmooth=smooth;
        storages$frame=storages$renderer.submit(storages$model,storages$RESOLUTION,
                storages$yaw,storages$pitch,storages$scale,smooth);
        storages$dirty=false;
        storages$nextFrame=now+32_000_000;
    }

    @Unique private void storages$upload(int[] pixels) {
        if(storages$texture==null) {
            storages$textureId=Identifier.fromNamespaceAndPath("litematicainventories","orbit/"+UUID.randomUUID());
            storages$texture=new DynamicTexture(()->"Schematic orbit",new NativeImage(storages$RESOLUTION,storages$RESOLUTION,false));
            mc.getTextureManager().register(storages$textureId,storages$texture);
        }
        var image=storages$texture.getPixels();
        for(int i=0;i<pixels.length;i++) image.setPixel(i%storages$RESOLUTION,i/storages$RESOLUTION,pixels[i]);
        storages$texture.upload();
    }

    @Unique private boolean storages$hit(double x,double y) {
        return storages$model!=null && storages$size>0 && x>=storages$x && x<storages$x+storages$size
                && y>=storages$y && y<storages$y+storages$size;
    }
    @Unique private boolean storages$expandHit(double x,double y) {
        return storages$hit(x,y) && x>=storages$x+storages$size-19 && x<storages$x+storages$size-3
                && y>=storages$y+3 && y<storages$y+19;
    }

    @Override public boolean storages$startOrbit(double x,double y) {
        if (storages$expandHit(x,y)) {
            mc.setScreenAndShow(new ExpandedSchematicScreen(parent,storages$model,storages$yaw,storages$pitch,storages$scale));
            return true;
        }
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
        if (amount==0) return false;
        int overflow=storages$infoLines.size()-storages$visibleInfoLines;
        if (storages$file!=null && overflow>0 && x>=storages$panelX && x<storages$panelX+infoWidth
                && y>=posY+6 && y<posY+6+storages$visibleInfoLines*(Math.min(infoHeight,parent.getMaxInfoHeight())<155?9:12)) {
            storages$infoOffset=Math.clamp(storages$infoOffset+(amount>0?-1:1),0,overflow);
            return true;
        }
        if(!storages$hit(x,y)) return false;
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

    @Unique private void storages$cancelPreview() {
        if (storages$pending!=null) storages$pending.cancel(false);
        storages$pending=null;
        if(storages$frame!=null)storages$frame.cancel(false);
        storages$frame=null;
        storages$renderer=null;
    }

    @Unique private void storages$release() {
        storages$cancelPreview();
        storages$queue.clear();
        if(storages$textureId!=null) mc.getTextureManager().release(storages$textureId);
        storages$texture=null;
        storages$textureId=null;
        storages$model=null;
        storages$file=null;
        storages$size=0;
        storages$dragging=false;
    }
}
