package dev.asaul.litematicainventories;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.blockentity.state.ChestRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.UvMapping;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

final class PreviewBlockEntityModels extends SubmitNodeStorage {
    record Quad(float[] positions, float[] uv, TextureAtlasSprite sprite, int tint, float shade) {}

    private final List<Quad> quads = new ArrayList<>();

    static List<Quad> bake(Minecraft client, BlockState state) {
        if (!(state.getBlock() instanceof EntityBlock block)) return List.of();
        var entity = block.newBlockEntity(BlockPos.ZERO, state);
        if (entity == null) return List.of();
        var dispatcher = client.getBlockEntityRenderDispatcher();
        var renderer = dispatcher.getRenderer(entity);
        if (renderer == null) return List.of();
        var collector = new PreviewBlockEntityModels();
        var renderState = renderer.createRenderState();
        var camera = new CameraRenderState();
        camera.pos = Vec3.ZERO;
        camera.blockPos = BlockPos.ZERO;
        try {
            renderer.extractRenderState(entity, renderState, 0, camera.pos, null);
            if (renderState instanceof ChestRenderState chest && block instanceof ChestBlock) {
                chest.facing = state.getValue(ChestBlock.FACING);
                chest.type = state.getValue(ChestBlock.TYPE);
            }
            renderer.submit(renderState, new PoseStack(), collector, camera);
        } catch (RuntimeException ex) {
            return List.of();
        }
        return collector.quads;
    }

    @Override
    public <S> void submitModel(Model<? super S> model, S state, PoseStack pose, RenderType type,
                                int light, int overlay, int tint, UvMapping uv, int outline) {
        if (!(uv instanceof TextureAtlasSprite sprite)) return;
        model.setupAnim(state);
        model.renderToBuffer(pose, new QuadConsumer(sprite), light, overlay, tint);
    }

    private final class QuadConsumer implements VertexConsumer {
        private final TextureAtlasSprite sprite;
        private float[] positions = new float[12];
        private float[] uv = new float[8];
        private int count;
        private int tint;

        QuadConsumer(TextureAtlasSprite sprite) {
            this.sprite = sprite;
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            positions[count * 3] = x;
            positions[count * 3 + 1] = y;
            positions[count * 3 + 2] = z;
            return this;
        }

        @Override public VertexConsumer setUv(float u, float v) {
            uv[count * 2] = u;
            uv[count * 2 + 1] = v;
            return this;
        }

        @Override public VertexConsumer setNormal(float x, float y, float z) {
            if (++count == 4) {
                float shade = y > 0.5f ? 1f : y < -0.5f ? 0.54f : Math.abs(x) > 0.5f ? 0.72f : 0.84f;
                quads.add(new Quad(positions, uv, sprite, tint, shade));
                positions = new float[12];
                uv = new float[8];
                count = 0;
            }
            return this;
        }

        @Override public VertexConsumer setColor(int color) { tint = color; return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return setColor(r << 16 | g << 8 | b); }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setUv3(float u, float v) { return this; }
        @Override public VertexConsumer setLineWidth(float width) { return this; }
    }
}
