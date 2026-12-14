package dev.asaul.litematicainventories;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.pipeline.*;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.CompletableFuture;

final class GpuSchematicPreview implements AutoCloseable {
    private record Mesh(ByteBuffer solid, ByteBuffer translucent) {}
    private static final RenderPipeline SOLID = pipeline(false);
    private static final RenderPipeline TRANSLUCENT = pipeline(true);
    private static final Vector4f BACKGROUND = new Vector4f(16/255f,18/255f,22/255f,1);
    private OrbitSchematicModel model, buildingModel;
    private CompletableFuture<Mesh> building;
    private GpuBuffer solid, translucent, indices, camera;
    private TextureTarget target;
    private long[] sorted;
    private ByteBuffer indexData;
    private double sortedYaw=Double.NaN,sortedPitch=Double.NaN;
    private boolean rendered, unavailable;

    private static RenderPipeline pipeline(boolean translucent) {
        var shader=Identifier.fromNamespaceAndPath("litematicainventories","core/placement_preview");
        return RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("litematicainventories",
                        translucent ? "pipeline/preview_translucent" : "pipeline/preview_solid"))
                .withVertexShader(shader).withFragmentShader(shader)
                .withBindGroupLayout(BindGroupLayout.builder()
                        .withUniform("PreviewCamera",UniformType.UNIFORM_BUFFER)
                        .withUniform("BlockAtlas",UniformType.COMBINED_IMAGE_SAMPLER).build())
                .withVertexBinding(0,DefaultVertexFormat.POSITION_TEX_COLOR)
                .withPrimitiveTopology(PrimitiveTopology.QUADS)
                .withCull(false)
                .withColorTargetState(translucent ? new ColorTargetState(BlendFunction.TRANSLUCENT) : ColorTargetState.DEFAULT)
                .withDepthStencilState(new DepthStencilState(CompareOp.LESS_THAN_OR_EQUAL,!translucent))
                .build();
    }

    boolean draw(GuiGraphicsExtractor graphics, OrbitSchematicModel next, int width, int height,
                 int viewWidth, int viewHeight, double yaw, double pitch, double zoom, Vec3 eye, boolean changed) {
        if (unavailable || next==null) return false;
        var client=Minecraft.getInstance();
        if (next.modelSet()!=client.getModelManager().getBlockStateModelSet()) return false;
        try {
            if (model==next) {
                if (building!=null) cancelBuild();
            } else if (buildingModel!=next) {
                cancelBuild();
                buildingModel=next;
                building=CompletableFuture.supplyAsync(() -> new Mesh(next.previewVertices(false),next.previewVertices(true)));
            }
            if (building!=null && building.isDone()) {
                var mesh=building.join();
                releaseMesh();
                model=buildingModel;
                upload(mesh);
                building=null;
                buildingModel=null;
                rendered=false;
            }
            if (model==null) return true;
            if (model.modelSet()!=client.getModelManager().getBlockStateModelSet()) return false;
            if (target==null) {
                target=new TextureTarget("Schematic preview",width,height,GpuFormat.RGBA8_UNORM,GpuFormat.D32_FLOAT);
                rendered=false;
            } else if (target.width!=width || target.height!=height) {
                target.resize(width,height);
                rendered=false;
            }
            if (!rendered || changed) render(client,width,height,yaw,pitch,zoom,eye);
            graphics.blit(target.getColorTextureView(),RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR),
                    0,0,viewWidth,viewHeight,0,1,1,0);
            return true;
        } catch (RuntimeException ex) {
            org.slf4j.LoggerFactory.getLogger("StoragesPlus").warn("GPU schematic preview unavailable",ex);
            close();
            unavailable=true;
            return false;
        }
    }

    private void upload(Mesh mesh) {
        var device=RenderSystem.getDevice();
        if (mesh.solid.hasRemaining()) solid=device.createBuffer(() -> "Schematic vertices",GpuBuffer.USAGE_VERTEX,mesh.solid);
        if (mesh.translucent.hasRemaining()) {
            translucent=device.createBuffer(() -> "Translucent schematic vertices",GpuBuffer.USAGE_VERTEX,mesh.translucent);
            sorted=new long[model.faceCount(true)];
            indexData=ByteBuffer.allocateDirect(sorted.length*6*Integer.BYTES).order(ByteOrder.nativeOrder());
            indices=device.createBuffer(() -> "Translucent schematic order",GpuBuffer.USAGE_INDEX|GpuBuffer.USAGE_COPY_DST,indexData.capacity());
        }
        if (camera==null) camera=device.createBuffer(() -> "Schematic camera",GpuBuffer.USAGE_UNIFORM|GpuBuffer.USAGE_COPY_DST,64);
    }

    private void render(Minecraft client,int width,int height,double yaw,double pitch,double zoom,Vec3 eye) {
        float cy=(float)Math.cos(yaw),sy=(float)Math.sin(yaw),cp=(float)Math.cos(pitch),sp=(float)Math.sin(pitch);
        var view=new Matrix4f().set(cy,-sy*sp,sy*cp,0, 0,cp,sp,0, -sy,-cy*sp,cy*cp,0, 0,0,0,1);
        var projection=new Matrix4f();
        if (eye==null) {
            float scale=(float)model.orbitScale(width,height,yaw,pitch,zoom);
            float x=width/(2*scale), y=height/(2*scale), d=(float)model.flightDistance(0.4);
            projection.ortho(-x,x,-y,y,-d,d,true);
        } else {
            view.translate((float)-eye.x,(float)-eye.y,(float)-eye.z);
            float fov=2*(float)Math.atan(height/(1.7*Math.min(width,height)));
            projection.perspective(fov,(float)width/height,0.08f,Float.POSITIVE_INFINITY,true);
        }
        var encoder=RenderSystem.getDevice().createCommandEncoder();
        try (var stack=MemoryStack.stackPush()) {
            var bytes=stack.malloc(64);
            projection.mul(view).get(0,bytes);
            encoder.writeToBuffer(camera.slice(),bytes);
        }
        if (translucent!=null && (yaw!=sortedYaw || pitch!=sortedPitch)) {
            model.transparentOrder(sy*cp,sp,cy*cp,sorted);
            indexData.clear();
            for (long entry:sorted) {
                int i=(int)entry*4;
                indexData.putInt(i).putInt(i+1).putInt(i+2).putInt(i+2).putInt(i+3).putInt(i);
            }
            encoder.writeToBuffer(indices.slice(),indexData.flip());
            sortedYaw=yaw;
            sortedPitch=pitch;
        }
        var sequential=RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        var solidIndices=solid==null?null:sequential.getBuffer(model.faceCount(false)*6);
        try (var pass=encoder.createRenderPass(() -> "Litematica Utils schematic preview",
                target.getColorTextureView(),Optional.of(BACKGROUND),target.getDepthTextureView(),OptionalDouble.of(1))) {
            if (solid!=null) {
                pass.setPipeline(RenderSystem.getCompiledPipeline(SOLID));
                pass.setUniform("PreviewCamera",camera);
                pass.setVertexBuffer(0,solid.slice());
                pass.setIndexBuffer(solidIndices,sequential.type());
                for (var batch : model.opaqueBatches()) {
                    drawBatch(client,pass,batch.atlas(),batch.firstFace(),batch.faceCount());
                }
            }
            if (translucent!=null) {
                pass.setPipeline(RenderSystem.getCompiledPipeline(TRANSLUCENT));
                pass.setUniform("PreviewCamera",camera);
                pass.setVertexBuffer(0,translucent.slice());
                pass.setIndexBuffer(indices,IndexType.INT);
                drawTranslucentFaces(client,pass);
            }
        }
        rendered=true;
    }

    private void drawTranslucentFaces(Minecraft client, RenderPass pass) {
        int count = model.faceCount(true);
        for (int start = 0; start < count;) {
            var atlasId = model.faceAtlas(true, (int) sorted[start]);
            int end = start + 1;
            while (end < count && atlasId.equals(model.faceAtlas(true, (int) sorted[end]))) {
                end++;
            }
            var atlas = client.getTextureManager().getTexture(atlasId);
            pass.setUniform("BlockAtlas",atlas.getTextureView(),RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
            pass.drawIndexed((end - start)*6,1,start*6,0,0);
            start = end;
        }
    }

    private static void drawBatch(Minecraft client, RenderPass pass, Identifier atlasId, int start, int count) {
        var atlas = client.getTextureManager().getTexture(atlasId);
        pass.setUniform("BlockAtlas",atlas.getTextureView(),RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
        pass.drawIndexed(count*6,1,start*6,0,0);
    }

    static boolean supported() { return true; }
    boolean hasRendered() { return rendered; }

    private void cancelBuild() {
        if (building!=null) building.cancel(false);
        building=null;
        buildingModel=null;
    }

    private void releaseMesh() {
        if (solid!=null) solid.close();
        if (translucent!=null) translucent.close();
        if (indices!=null) indices.close();
        solid=null;
        translucent=null;
        indices=null;
        sorted=null;
        indexData=null;
        sortedYaw=Double.NaN;
        sortedPitch=Double.NaN;
    }

    @Override public void close() {
        cancelBuild();
        releaseMesh();
        if (camera!=null) camera.close();
        if (target!=null) target.destroyBuffers();
        camera=null;
        target=null;
        model=null;
        rendered=false;
    }
}
