package dev.asaul.litematicainventories;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

import java.util.function.Supplier;

public final class PreviewTexture implements AutoCloseable {
    private final Identifier id;
    private final NativeImage pixels;
    private final TextureResources resources;

    public PreviewTexture(Identifier id, Supplier<String> label, NativeImage pixels) {
        this.id = id;
        this.pixels = pixels;
        this.resources = TextureResources.from2dImage(label, pixels);
        Minecraft.getInstance().getTextureManager().registerProvider(id, new ExternalTextureProvider(resources));
    }

    public NativeImage getPixels() {
        return pixels;
    }

    public void upload() {
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        pixels.writeToGpuTexture(encoder, resources.texture());
        encoder.submit();
    }

    @Override
    public void close() {
        Minecraft.getInstance().getTextureManager().release(id);
        resources.textureView().close();
        resources.texture().close();
        pixels.close();
    }
}
