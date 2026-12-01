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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

// Рисует готовые модели блоков с текстурами из атласа в небольшом буфере глубины на CPU. Привет Блю, благодарочка тебе за все
public final class OrbitSchematicModel {
    private static final double NEAR_PLANE = 0.08;
    static final int MAX_VOLUME = 1_200_000;
    private static final int MAX_FACES = 240_000;
    private static final Direction[] DIRECTIONS = Direction.values();
    private static final long MAX_SHARED_TEXTURE_BYTES = 16L * 1024 * 1024;
    private static volatile TextureCache atlasTextures = new TextureCache(null);
    private static final class TextureCache {
        final Object models;
        final Map<TextureAtlasSprite, Optional<Texture>> textures = new ConcurrentHashMap<>();
        final Map<TintKey, Integer> tints = new ConcurrentHashMap<>();
        long bytes;

        TextureCache(Object models) { this.models = models; }
    }
    private record TintKey(BlockState state, int index) {}
    private record Texture(int width,int height,int[] pixels,boolean translucent) {
        int sample(double u,double v) {
            int x=Math.clamp((int)(u*width),0,width-1), y=Math.clamp((int)(v*height),0,height-1);
            return pixels[y*width+x];
        }
    }
    private record Surface(float[] xyz,float[] uv,Texture texture,int tint,float light,
                           float atlasU,float atlasV,float atlasWidth,float atlasHeight) {}
    private record Face(int x,int y,int z,Surface surface,Direction cull) {}
    private record SortedFace(Face face,double depth) {}

    private final List<Face> opaque, translucent;
    private final double cx,cy,cz,width,height,length;
    private final Object modelSet;

    private OrbitSchematicModel(List<Face> opaque,List<Face> translucent,BlockPos min,BlockPos max,Object modelSet) {
        this.modelSet=modelSet;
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
        return load(path, volume, null);
    }

    static OrbitSchematicModel load(Path path, int volume, Object expectedModels) {
        return load(path, volume, expectedModels, MAX_VOLUME);
    }

    static OrbitSchematicModel load(Path path, int volume, Object expectedModels, int volumeLimit) {
        if(!supportsVolume(volume) || volume > volumeLimit) return null;
        try {
            if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) || Files.size(path)>16_000_000) return null;
            var schematic=LitematicaSchematic.createFromFile(path.getParent(),path.getFileName().toString());
            return load(schematic, expectedModels, volumeLimit);
        } catch(java.io.IOException | RuntimeException ex) {
            return null;
        }
    }

    static OrbitSchematicModel load(LitematicaSchematic schematic, Object expectedModels, int volumeLimit) {
        if(schematic==null) return null;
        var occupied=new Long2ObjectOpenHashMap<BlockState>();
        int remaining=volumeLimit;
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
        return occupied.isEmpty() ? null : bake(occupied, expectedModels);
    }

    private static OrbitSchematicModel bake(Long2ObjectOpenHashMap<BlockState> blocks, Object expectedModels) {
        return bake(blocks, expectedModels, null);
    }

    static OrbitSchematicModel bake(Long2ObjectOpenHashMap<BlockState> blocks, Object expectedModels,
                                     PlacementPreviewScene.Bounds focus) {
        var client=Minecraft.getInstance();
        var models=client.submit(() -> client.getModelManager().getBlockStateModelSet()).join();
        if (expectedModels != null && expectedModels != models) return null;
        var textures=new IdentityHashMap<TextureAtlasSprite,Optional<Texture>>();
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
            // У сплошного блока котрый полностью закрытого соседями, Я ЗАПРЕЩАЮ ИМЕТЬ ВИДИМЫЕ ГРАНИ!!!
            if(state.isSolidRender() && enclosed(blocks,x,y,z)) continue;
            parts.clear();
            random.setSeed(state.getSeed(pos.set(x,y,z)));
            var model = models.get(state);
            model.collectParts(random,parts);
            // У шалкера спрайт частиц доступен отдельно, а форму рисует рендерер сущностей блоков
            TextureAtlasSprite shulkerSprite = null;
            if (state.getBlock() instanceof ShulkerBoxBlock && parts.stream().noneMatch(OrbitSchematicModel::hasQuads)) {
                shulkerSprite = model.particleMaterial().sprite();
                parts.clear();
                models.get(Blocks.STONE.defaultBlockState()).collectParts(random,parts);
            }
            var cache=surfaces.computeIfAbsent(state,k->new IdentityHashMap<>());
            for(var part:parts) {
                append(part.getQuads(null),null,state,x,y,z,cache,textures,models,opaque,translucent,shulkerSprite);
                for(var direction:DIRECTIONS) {
                    var neighbor=blocks.get(BlockPos.asLong(x+direction.getStepX(),y+direction.getStepY(),z+direction.getStepZ()));
                    if(neighbor!=null && (neighbor.isSolidRender() || state.skipRendering(neighbor,direction))) continue;
                    append(part.getQuads(direction),direction,state,x,y,z,cache,textures,models,opaque,translucent,shulkerSprite);
                }
                if(opaque.size()+translucent.size()>MAX_FACES) return null;
            }
        }
        if(focus==null && opaque.isEmpty() && translucent.isEmpty()) return null;
        if (!client.submit(() -> models == client.getModelManager().getBlockStateModelSet()).join()) return null;
        return new OrbitSchematicModel(List.copyOf(opaque),List.copyOf(translucent),
                focus == null ? min : focus.min(), focus == null ? max : focus.max(), models);
    }

    private static boolean hasQuads(BlockStateModelPart part) {
        if (!part.getQuads(null).isEmpty()) return true;
        for (var direction : DIRECTIONS) if (!part.getQuads(direction).isEmpty()) return true;
        return false;
    }

    private static boolean enclosed(Long2ObjectOpenHashMap<BlockState> blocks,int x,int y,int z) {
        for(var direction:DIRECTIONS) {
            var neighbor=blocks.get(BlockPos.asLong(x+direction.getStepX(),y+direction.getStepY(),z+direction.getStepZ()));
            if(neighbor==null || !neighbor.isSolidRender()) return false;
        }
        return true;
    }

    private static void append(List<BakedQuad> quads,Direction cull,BlockState state,int x,int y,int z,
                               Map<BakedQuad,Surface> cache,Map<TextureAtlasSprite,Optional<Texture>> textures,
                               Object models,
                               List<Face> opaque,List<Face> translucent,TextureAtlasSprite overrideSprite) {
        for(var quad:quads) {
            var surface=cache.computeIfAbsent(quad,q->surface(q,state,textures,models,overrideSprite));
            if(surface==null) continue;
            (surface.texture.translucent?translucent:opaque).add(new Face(x,y,z,surface,cull));
        }
    }

    private static Surface surface(BakedQuad quad,BlockState state,
                                   Map<TextureAtlasSprite,Optional<Texture>> textures,Object models,
                                   TextureAtlasSprite overrideSprite) {
        var material=quad.materialInfo();
        var sourceSprite=material.sprite();
        var sprite=overrideSprite==null?sourceSprite:overrideSprite;
        var texture=textures.computeIfAbsent(sprite,key -> atlasTexture(key,models)).orElse(null);
        if(texture==null) return null;
        float[] xyz=new float[12],uv=new float[8];
        for(int vertex=0;vertex<4;vertex++) {
            var pos=quad.position(vertex);
            xyz[vertex*3]=pos.x();
            xyz[vertex*3+1]=pos.y();
            xyz[vertex*3+2]=pos.z();
            long packed=quad.packedUV(vertex);
            uv[vertex*2]=(UVPair.unpackU(packed)-sourceSprite.getU0())/(sourceSprite.getU1()-sourceSprite.getU0());
            uv[vertex*2+1]=(UVPair.unpackV(packed)-sourceSprite.getV0())/(sourceSprite.getV1()-sourceSprite.getV0());
        }
        int tint=material.isTinted()?blockTint(new TintKey(state,material.tintIndex()),models):0xFFFFFF;
        float light=switch(quad.direction()) {
            case UP -> 1f;
            case DOWN -> 0.54f;
            case NORTH,SOUTH -> 0.84f;
            case EAST,WEST -> 0.72f;
        };
        return new Surface(xyz,uv,texture,tint,Math.max(light,material.lightEmission()/15f),
                sprite.getU0(),sprite.getV0(),sprite.getU1()-sprite.getU0(),sprite.getV1()-sprite.getV0());
    }

    private static int blockTint(TintKey key, Object models) {
        var cache = atlasTextures;
        var cached = cache.models == models ? cache.tints.get(key) : null;
        if (cached != null) return cached;
        var client = Minecraft.getInstance();
        return client.submit(() -> {
            if (models != client.getModelManager().getBlockStateModelSet()) return 0xFFFFFF;
            var current = atlasTextures;
            var existing = current.tints.get(key);
            if (existing != null && current.models == models) return existing;
            var source = client.getBlockColors().getTintSource(key.state(),key.index());
            int color = source == null ? 0xFFFFFF : source.color(key.state());
            if (current.models == models && current.tints.size() < 4096) current.tints.put(key,color);
            return color;
        }).join();
    }

    private static Optional<Texture> atlasTexture(TextureAtlasSprite sprite, Object models) {
        var cache = atlasTextures;
        var cached = cache.models == models ? cache.textures.get(sprite) : null;
        if (cached != null) return cached;
        var client = Minecraft.getInstance();
        // Изображения атласа читать только в клиентском потоке, даже при перезагрузке ресурсов
        return client.submit(() -> {
            if (models != client.getModelManager().getBlockStateModelSet()) return Optional.<Texture>empty();
            if (atlasTextures.models != models) atlasTextures = new TextureCache(models);
            var current = atlasTextures;
            var existing = current.textures.get(sprite);
            if (existing != null) return existing;
            var texture = readTexture(sprite);
            long bytes = texture == null ? 0 : (long) Integer.BYTES * texture.pixels().length;
            var result = Optional.ofNullable(texture);
            if (current.bytes + bytes <= MAX_SHARED_TEXTURE_BYTES && current.textures.size() < 2048) {
                current.textures.put(sprite,result);
                current.bytes += bytes;
            }
            return result;
        }).join();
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

    Object modelSet() { return modelSet; }

    int faceCount(boolean transparent) { return (transparent ? translucent : opaque).size(); }

    java.nio.ByteBuffer previewVertices(boolean transparent) {
        var faces=transparent ? translucent : opaque;
        var output=java.nio.ByteBuffer.allocateDirect(faces.size()*4*24).order(java.nio.ByteOrder.nativeOrder());
        for (var face : faces) {
            var surface=face.surface;
            byte red=(byte)((surface.tint>>16&255)*surface.light);
            byte green=(byte)((surface.tint>>8&255)*surface.light);
            byte blue=(byte)((surface.tint&255)*surface.light);
            for (int i=0;i<4;i++) {
                output.putFloat((float)(face.x-cx)+surface.xyz[i*3]);
                output.putFloat((float)(face.y-cy)+surface.xyz[i*3+1]);
                output.putFloat((float)(face.z-cz)+surface.xyz[i*3+2]);
                output.putFloat(surface.atlasU+surface.atlasWidth*surface.uv[i*2]);
                output.putFloat(surface.atlasV+surface.atlasHeight*surface.uv[i*2+1]);
                output.put(red).put(green).put(blue).put((byte)255);
            }
        }
        return output.flip();
    }

    void transparentOrder(double x,double y,double z,long[] order) {
        for (int i=0;i<order.length;i++) {
            var face=translucent.get(i);
            float depth=(float)((face.x-cx)*x+(face.y-cy)*y+(face.z-cz)*z);
            int bits=Float.floatToIntBits(depth);
            order[i]=((long)(bits^((bits>>31)&0x7fffffff))<<32)|i;
        }
        Arrays.sort(order);
    }

    double orbitScale(int w,int h,double yaw,double pitch,double zoom) {
        double projectedWidth=width*Math.abs(Math.cos(yaw))+length*Math.abs(Math.sin(yaw));
        double projectedHeight=height*Math.abs(Math.cos(pitch))
                +(width*Math.abs(Math.sin(yaw))+length*Math.abs(Math.cos(yaw)))*Math.abs(Math.sin(pitch));
        return 0.90*zoom*Math.min(w/projectedWidth,h/projectedHeight);
    }

    public int[] render(int size,double yaw,double pitch,double zoom) {
        return renderOrbit(size, size, yaw, pitch, zoom);
    }

    int[] renderOrbit(int w, int h, double yaw, double pitch, double zoom) {
        double scale=orbitScale(w,h,yaw,pitch,zoom);
        return render(new Frame(w,h,yaw,pitch,scale,null));
    }

    double flightDistance(double zoom) {
        return Math.hypot(width,Math.hypot(height,length))/Math.clamp(zoom,0.4,2);
    }

    int[] renderFlight(int w, int h, double yaw, double pitch, net.minecraft.world.phys.Vec3 eye) {
        return render(new Frame(w,h,yaw,pitch,Math.min(w,h)*0.85,eye));
    }

    private int[] render(Frame frame) {
        for(var face:opaque) draw(frame,face);
        if(!translucent.isEmpty()) {
            var ordered=new ArrayList<SortedFace>(translucent.size());
            for(var face:translucent) ordered.add(new SortedFace(face,frame.depth(face.x-cx,face.y-cy,face.z-cz)));
            ordered.sort(Comparator.comparingDouble(SortedFace::depth));
            for(var entry:ordered) draw(frame,entry.face);
        }
        return frame.pixels;
    }

    // Обрабатываем кадр с удвоенной частотой выборки, сохраняя цвет прозрачных краёв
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
        final int width,height;
        final int[] pixels;
        final float[] depth;
        final double cosY,sinY,cosP,sinP,scale;
        final net.minecraft.world.phys.Vec3 eye;
        final double[] x=new double[6],y=new double[6],z=new double[6],u=new double[6],v=new double[6];
        final double[] viewX=new double[4],viewY=new double[4],viewZ=new double[4];

        Frame(int width,int height,double yaw,double pitch,double scale,net.minecraft.world.phys.Vec3 eye) {
            this.width=width;
            this.height=height;
            this.eye=eye;
            this.scale=scale;
            pixels=new int[width*height];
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
        var cull=face.cull;
        if (f.eye!=null) {
            drawPerspective(f,face);
            return;
        }
        if(cull!=null && f.depth(cull.getStepX(),cull.getStepY(),cull.getStepZ())<=0) return;
        for(int i=0;i<4;i++) {
            double bx=face.x-cx+surface.xyz[i*3],by=face.y-cy+surface.xyz[i*3+1],bz=face.z-cz+surface.xyz[i*3+2];
            double forward=bx*f.sinY+bz*f.cosY;
            f.x[i]=f.width/2d+(bx*f.cosY-bz*f.sinY)*f.scale;
            f.y[i]=f.height/2d-(by*f.cosP-forward*f.sinP)*f.scale;
            f.z[i]=f.depth(bx,by,bz);
        }
        triangle(f,surface,1,2);
        triangle(f,surface,2,3);
    }

    private void drawPerspective(Frame f, Face face) {
        var surface=face.surface;
        double bx=face.x-cx-f.eye.x,by=face.y-cy-f.eye.y,bz=face.z-cz-f.eye.z;
        var normal=face.cull;
        if (normal!=null && (bx+surface.xyz[0])*normal.getStepX()
                +(by+surface.xyz[1])*normal.getStepY()+(bz+surface.xyz[2])*normal.getStepZ()>=0) return;
        for (int i=0;i<4;i++) {
            double x=bx+surface.xyz[i*3],y=by+surface.xyz[i*3+1],z=bz+surface.xyz[i*3+2];
            f.viewX[i]=x*f.cosY-z*f.sinY;
            double forward=x*f.sinY+z*f.cosY;
            f.viewY[i]=y*f.cosP-forward*f.sinP;
            f.viewZ[i]=-y*f.sinP-forward*f.cosP;
        }

        // Сделаем обрезание четырёхугольнику перед проекцией, чтобы грань оставалась видимой при пересечении плоскости камеры
        int count=0;
        for (int i=0,prev=3;i<4;prev=i++) {
            double from=f.viewZ[prev],to=f.viewZ[i];
            boolean inside=to>=NEAR_PLANE;
            if ((from>=NEAR_PLANE)!=inside) {
                double t=(NEAR_PLANE-from)/(to-from);
                project(f,count++,lerp(f.viewX[prev],f.viewX[i],t),lerp(f.viewY[prev],f.viewY[i],t),NEAR_PLANE,
                        lerp(surface.uv[prev*2],surface.uv[i*2],t),lerp(surface.uv[prev*2+1],surface.uv[i*2+1],t));
            }
            if (inside) project(f,count++,f.viewX[i],f.viewY[i],to,surface.uv[i*2],surface.uv[i*2+1]);
        }
        for (int i=1;i+1<count;i++) triangle(f,surface,i,i+1);
    }

    private static double lerp(double start,double end,double t) { return start+(end-start)*t; }

    private static void project(Frame f,int i,double x,double y,double z,double u,double v) {
        double inverse=1/z;
        f.x[i]=f.width/2d+x*f.scale*inverse;
        f.y[i]=f.height/2d-y*f.scale*inverse;
        f.z[i]=inverse;
        f.u[i]=u*inverse;
        f.v[i]=v*inverse;
    }

    private static void triangle(Frame f,Surface surface,int a,int b) {
        var x=f.x;
        var y=f.y;
        double dx=x[a]-x[0],dy=y[a]-y[0],ex=x[b]-x[0],ey=y[b]-y[0];
        double det=dx*ey-dy*ex;
        if(Math.abs(det)<1e-6) return;
        int left=Math.max(0,(int)Math.floor(Math.min(x[0],Math.min(x[a],x[b]))));
        int right=Math.min(f.width-1,(int)Math.ceil(Math.max(x[0],Math.max(x[a],x[b]))));
        int top=Math.max(0,(int)Math.floor(Math.min(y[0],Math.min(y[a],y[b]))));
        int bottom=Math.min(f.height-1,(int)Math.ceil(Math.max(y[0],Math.max(y[a],y[b]))));
        var uv=surface.uv;
        double inverseDet=1/det;
        for(int py=top;py<=bottom;py++) for(int px=left;px<=right;px++) {
            double rx=px+0.5-x[0],ry=py+0.5-y[0];
            double u=(rx*ey-ry*ex)*inverseDet,v=(dx*ry-dy*rx)*inverseDet,w=1-u-v;
            if(u< -1e-7 || v< -1e-7 || w< -1e-7) continue;
            float distance=(float)(f.z[0]+u*(f.z[a]-f.z[0])+v*(f.z[b]-f.z[0]));
            int i=py*f.width+px;
            if(distance<=f.depth[i]) continue;
            int sample=f.eye==null
                    ? surface.texture.sample(w*uv[0]+u*uv[a*2]+v*uv[b*2],w*uv[1]+u*uv[a*2+1]+v*uv[b*2+1])
                    : surface.texture.sample((w*f.u[0]+u*f.u[a]+v*f.u[b])/distance,
                            (w*f.v[0]+u*f.v[a]+v*f.v[b])/distance);
            int alpha=sample>>>24;
            if(alpha==0) continue;
            int r=channel(sample,surface,16),g=channel(sample,surface,8),blue=channel(sample,surface,0);
            int under=alpha<255 ? f.pixels[i] : 0;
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
