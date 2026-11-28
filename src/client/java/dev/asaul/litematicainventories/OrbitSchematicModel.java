package dev.asaul.litematicainventories;

import dev.asaul.litematicainventories.mixin.PreviewSpriteAccess;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import java.nio.file.*;
import java.util.*;

/** Renders Minecraft's baked block models and atlas textures into a small CPU depth buffer. */
public final class OrbitSchematicModel {
    private static final int MAX_VOLUME = 1_200_000;
    private static final int MAX_FACES = 240_000;
    private static final Direction[] DIRECTIONS = Direction.values();
    private record Texture(int width,int height,int[] pixels,boolean translucent) {
        int sample(double u,double v) {
            int x=Math.clamp((int)(u*width),0,width-1), y=Math.clamp((int)(v*height),0,height-1);
            return pixels[y*width+x];
        }
    }
    private record Surface(float[] xyz,float[] uv,Texture texture,int tint,float light,Direction cull) {}
    private record Face(int x,int y,int z,Surface surface) {}
    private record SortedFace(Face face,double depth) {}

    private final List<Face> opaque, translucent;
    private final double cx,cy,cz,width,height,length;

    private OrbitSchematicModel(List<Face> opaque,List<Face> translucent,BlockPos min,BlockPos max) {
        this.opaque=opaque;
        this.translucent=translucent;
        cx=(min.getX()+max.getX()+1d)/2;
        cy=(min.getY()+max.getY()+1d)/2;
        cz=(min.getZ()+max.getZ()+1d)/2;
        width=max.getX()-(double)min.getX()+1;
        height=max.getY()-(double)min.getY()+1;
        length=max.getZ()-(double)min.getZ()+1;
    }

    public static boolean supportsVolume(int volume) {
        return volume>0 && volume<=MAX_VOLUME;
    }

    public static OrbitSchematicModel load(Path path,int volume) {
        if(!supportsVolume(volume)) return null;
        try {
            if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) || Files.size(path)>16_000_000) return null;
            var schematic=LitematicaSchematic.createFromFile(path.getParent(),path.getFileName().toString());
            if(schematic==null) return null;
            var occupied=new Long2ObjectOpenHashMap<BlockState>();
            int remaining=MAX_VOLUME;
            for(var region:schematic.getAreaSizes().entrySet()) {
                var size=region.getValue();
                var origin=schematic.getSubRegionPosition(region.getKey());
                var blocks=schematic.getSubRegionContainer(region.getKey());
                if(blocks==null) return null;
                int sx=Math.abs(size.getX()),sy=Math.abs(size.getY()),sz=Math.abs(size.getZ());
                long cells=(long)sx*sy;
                if(sz<1 || cells>remaining/sz) return null;
                remaining-=(int)(cells*sz);
                int ox=origin.getX()+Math.min(0,size.getX()+1);
                int oy=origin.getY()+Math.min(0,size.getY()+1);
                int oz=origin.getZ()+Math.min(0,size.getZ()+1);
                for(int y=0;y<sy;y++) for(int z=0;z<sz;z++) for(int x=0;x<sx;x++) {
                    var state=blocks.get(x,y,z);
                    if(!state.isAir()) occupied.put(BlockPos.asLong(ox+x,oy+y,oz+z),state);
                }
            }
            return occupied.isEmpty()?null:bake(occupied);
        } catch(java.io.IOException | RuntimeException ex) {
            return null;
        }
    }

    private static OrbitSchematicModel bake(Long2ObjectOpenHashMap<BlockState> blocks) {
        var client=Minecraft.getInstance();
        var models=client.getModelManager().getBlockStateModelSet();
        var textures=new IdentityHashMap<TextureAtlasSprite,Texture>();
        var surfaces=new IdentityHashMap<BlockState,Map<BakedQuad,Surface>>();
        var parts=new ArrayList<BlockStateModelPart>();
        var opaque=new ArrayList<Face>();
        var translucent=new ArrayList<Face>();
        var random=RandomSource.create(0);
        var pos=new BlockPos.MutableBlockPos();
        var min=new BlockPos.MutableBlockPos(Integer.MAX_VALUE,Integer.MAX_VALUE,Integer.MAX_VALUE);
        var max=new BlockPos.MutableBlockPos(Integer.MIN_VALUE,Integer.MIN_VALUE,Integer.MIN_VALUE);

        for(var block:blocks.long2ObjectEntrySet()) {
            long key=block.getLongKey();
            int x=BlockPos.getX(key),y=BlockPos.getY(key),z=BlockPos.getZ(key);
            min.set(Math.min(min.getX(),x),Math.min(min.getY(),y),Math.min(min.getZ(),z));
            max.set(Math.max(max.getX(),x),Math.max(max.getY(),y),Math.max(max.getZ(),z));
            var state=block.getValue();
            // There is no visible model geometry inside a fully enclosed solid block.
            if(state.isSolidRender() && enclosed(blocks,x,y,z)) continue;
            parts.clear();
            random.setSeed(state.getSeed(pos.set(x,y,z)));
            models.get(state).collectParts(random,parts);
            var cache=surfaces.computeIfAbsent(state,k->new IdentityHashMap<>());
            for(var part:parts) {
                append(part.getQuads(null),null,state,x,y,z,cache,textures,opaque,translucent);
                for(var direction:DIRECTIONS) {
                    var neighbor=blocks.get(BlockPos.asLong(x+direction.getStepX(),y+direction.getStepY(),z+direction.getStepZ()));
                    if(neighbor!=null && (neighbor.isSolidRender() || state.skipRendering(neighbor,direction))) continue;
                    append(part.getQuads(direction),direction,state,x,y,z,cache,textures,opaque,translucent);
                }
                if(opaque.size()+translucent.size()>MAX_FACES) return null;
            }
        }
        if(opaque.isEmpty() && translucent.isEmpty()) return null;
        return new OrbitSchematicModel(List.copyOf(opaque),List.copyOf(translucent),min,max);
    }

    private static boolean enclosed(Long2ObjectOpenHashMap<BlockState> blocks,int x,int y,int z) {
        for(var direction:DIRECTIONS) {
            var neighbor=blocks.get(BlockPos.asLong(x+direction.getStepX(),y+direction.getStepY(),z+direction.getStepZ()));
            if(neighbor==null || !neighbor.isSolidRender()) return false;
        }
        return true;
    }

    private static void append(List<BakedQuad> quads,Direction cull,BlockState state,int x,int y,int z,
                               Map<BakedQuad,Surface> cache,Map<TextureAtlasSprite,Texture> textures,
                               List<Face> opaque,List<Face> translucent) {
        for(var quad:quads) {
            var surface=cache.computeIfAbsent(quad,q->surface(q,state,textures));
            if(surface==null) continue;
            if(surface.cull!=cull) surface=new Surface(surface.xyz,surface.uv,surface.texture,surface.tint,surface.light,cull);
            (surface.texture.translucent?translucent:opaque).add(new Face(x,y,z,surface));
        }
    }

    private static Surface surface(BakedQuad quad,BlockState state,Map<TextureAtlasSprite,Texture> textures) {
        var material=quad.materialInfo();
        var sprite=material.sprite();
        var texture=textures.computeIfAbsent(sprite,OrbitSchematicModel::readTexture);
        if(texture==null) return null;
        float[] xyz=new float[12],uv=new float[8];
        for(int vertex=0;vertex<4;vertex++) {
            var pos=quad.position(vertex);
            xyz[vertex*3]=pos.x();
            xyz[vertex*3+1]=pos.y();
            xyz[vertex*3+2]=pos.z();
            long packed=quad.packedUV(vertex);
            uv[vertex*2]=(UVPair.unpackU(packed)-sprite.getU0())/(sprite.getU1()-sprite.getU0());
            uv[vertex*2+1]=(UVPair.unpackV(packed)-sprite.getV0())/(sprite.getV1()-sprite.getV0());
        }
        int tint=0xFFFFFF;
        if(material.isTinted()) {
            var source=Minecraft.getInstance().getBlockColors().getTintSource(state,material.tintIndex());
            if(source!=null) tint=source.color(state);
        }
        float light=switch(quad.direction()) {
            case UP -> 1f;
            case DOWN -> 0.54f;
            case NORTH,SOUTH -> 0.84f;
            case EAST,WEST -> 0.72f;
        };
        return new Surface(xyz,uv,texture,tint,Math.max(light,material.lightEmission()/15f),null);
    }

    private static Texture readTexture(TextureAtlasSprite sprite) {
        var contents=sprite.contents();
        var image=((PreviewSpriteAccess)contents).storages$originalImage();
        if(image==null) return null;
        int sourceWidth=contents.width(),sourceHeight=contents.height();
        int width=Math.min(sourceWidth,64),height=Math.min(sourceHeight,64);
        int[] pixels=new int[width*height];
        boolean translucent=false;
        for(int y=0;y<height;y++) for(int x=0;x<width;x++) {
            int argb=image.getPixel(x*sourceWidth/width,y*sourceHeight/height);
            pixels[y*width+x]=argb;
            int alpha=argb>>>24;
            translucent|=alpha>0 && alpha<255;
        }
        return new Texture(width,height,pixels,translucent);
    }

    public int[] render(int size,double yaw,double pitch,double zoom) {
        double projectedWidth=width*Math.abs(Math.cos(yaw))+length*Math.abs(Math.sin(yaw));
        double projectedHeight=height*Math.abs(Math.cos(pitch))
                +(width*Math.abs(Math.sin(yaw))+length*Math.abs(Math.cos(yaw)))*Math.abs(Math.sin(pitch));
        double scale=size*0.90*zoom/Math.max(projectedWidth,projectedHeight);
        var frame=new Frame(size,yaw,pitch,scale);
        for(var face:opaque) draw(frame,face);
        if(!translucent.isEmpty()) {
            var ordered=new ArrayList<SortedFace>(translucent.size());
            for(var face:translucent) ordered.add(new SortedFace(face,frame.depth(face.x-cx,face.y-cy,face.z-cz)));
            ordered.sort(Comparator.comparingDouble(SortedFace::depth));
            for(var entry:ordered) draw(frame,entry.face);
        }
        return frame.pixels;
    }

    /** Resolve a frame at twice the sampling rate, preserving the colour of transparent edges. */
    public int[] renderSmooth(int size,double yaw,double pitch,double zoom) {
        int stride=size*2;
        var samples=render(stride,yaw,pitch,zoom);
        var output=new int[size*size];
        for(int y=0;y<size;y++) for(int x=0;x<size;x++) {
            int index=y*2*stride+x*2;
            int a=samples[index],b=samples[index+1],c=samples[index+stride],d=samples[index+stride+1];
            int aa=a>>>24,ab=b>>>24,ac=c>>>24,ad=d>>>24;
            int alpha=aa+ab+ac+ad;
            if(alpha==0) continue;
            int red=weighted(a,b,c,d,aa,ab,ac,ad,alpha,16);
            int green=weighted(a,b,c,d,aa,ab,ac,ad,alpha,8);
            int blue=weighted(a,b,c,d,aa,ab,ac,ad,alpha,0);
            output[y*size+x]=((alpha+2)/4)<<24|red<<16|green<<8|blue;
        }
        return output;
    }

    private static int weighted(int a,int b,int c,int d,int aa,int ab,int ac,int ad,int alpha,int shift) {
        return ((a>>shift&255)*aa+(b>>shift&255)*ab+(c>>shift&255)*ac+(d>>shift&255)*ad)/alpha;
    }

    private static final class Frame {
        final int size;
        final int[] pixels;
        final float[] depth;
        final double cosY,sinY,cosP,sinP,scale;
        final double[] x=new double[4],y=new double[4],z=new double[4];

        Frame(int size,double yaw,double pitch,double scale) {
            this.size=size;
            this.scale=scale;
            pixels=new int[size*size];
            depth=new float[pixels.length];
            Arrays.fill(depth,Float.NEGATIVE_INFINITY);
            cosY=Math.cos(yaw);
            sinY=Math.sin(yaw);
            cosP=Math.cos(pitch);
            sinP=Math.sin(pitch);
        }

        double depth(double x,double y,double z) { return y*sinP+(x*sinY+z*cosY)*cosP; }
    }

    private void draw(Frame f,Face face) {
        var surface=face.surface;
        var cull=surface.cull;
        if(cull!=null && f.depth(cull.getStepX(),cull.getStepY(),cull.getStepZ())<=0) return;
        for(int i=0;i<4;i++) {
            double bx=face.x-cx+surface.xyz[i*3],by=face.y-cy+surface.xyz[i*3+1],bz=face.z-cz+surface.xyz[i*3+2];
            double forward=bx*f.sinY+bz*f.cosY;
            f.x[i]=f.size/2d+(bx*f.cosY-bz*f.sinY)*f.scale;
            f.y[i]=f.size/2d-(by*f.cosP-forward*f.sinP)*f.scale;
            f.z[i]=f.depth(bx,by,bz);
        }
        triangle(f,surface,1,2);
        triangle(f,surface,2,3);
    }

    private static void triangle(Frame f,Surface surface,int a,int b) {
        var x=f.x;
        var y=f.y;
        double dx=x[a]-x[0],dy=y[a]-y[0],ex=x[b]-x[0],ey=y[b]-y[0];
        double det=dx*ey-dy*ex;
        if(Math.abs(det)<1e-6) return;
        int left=Math.max(0,(int)Math.floor(Math.min(x[0],Math.min(x[a],x[b]))));
        int right=Math.min(f.size-1,(int)Math.ceil(Math.max(x[0],Math.max(x[a],x[b]))));
        int top=Math.max(0,(int)Math.floor(Math.min(y[0],Math.min(y[a],y[b]))));
        int bottom=Math.min(f.size-1,(int)Math.ceil(Math.max(y[0],Math.max(y[a],y[b]))));
        var uv=surface.uv;
        for(int py=top;py<=bottom;py++) for(int px=left;px<=right;px++) {
            double rx=px+0.5-x[0],ry=py+0.5-y[0];
            double u=(rx*ey-ry*ex)/det,v=(dx*ry-dy*rx)/det,w=1-u-v;
            if(u< -1e-7 || v< -1e-7 || w< -1e-7) continue;
            float distance=(float)(f.z[0]+u*(f.z[a]-f.z[0])+v*(f.z[b]-f.z[0]));
            int i=py*f.size+px;
            if(distance<=f.depth[i]) continue;
            int sample=surface.texture.sample(w*uv[0]+u*uv[a*2]+v*uv[b*2],w*uv[1]+u*uv[a*2+1]+v*uv[b*2+1]);
            int alpha=sample>>>24;
            if(alpha==0) continue;
            int r=channel(sample,surface,16),g=channel(sample,surface,8),blue=channel(sample,surface,0);
            int under=f.pixels[i];
            if(alpha<255 && under!=0) {
                int belowAlpha=under>>>24;
                int weight=belowAlpha*(255-alpha)/255;
                int combined=alpha+weight;
                r=(r*alpha+(under>>16&255)*weight)/combined;
                g=(g*alpha+(under>>8&255)*weight)/combined;
                blue=(blue*alpha+(under&255)*weight)/combined;
                alpha=combined;
            }
            f.depth[i]=distance;
            f.pixels[i]=alpha<<24|r<<16|g<<8|blue;
        }
    }

    private static int channel(int sample,Surface surface,int shift) {
        return (int)((sample>>shift&255)*(surface.tint>>shift&255)*(surface.light/255f));
    }
}
