package dev.asaul.litematicainventories;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public class ExpandedSchematicScreen extends Screen {
    private static final int MAX_FRAME_SIDE = 4096;
    private static final int MAX_FRAME_PIXELS = 6_000_000;
    private static final int MIN_MOTION_SIDE = 1440;
    private static final int MAX_MOTION_SIDE = 2304;
    private static final long MOTION_TARGET_NS = 40_000_000L;
    private static final long DETAIL_DELAY_NS = 180_000_000L;
    private static final double FLIGHT_SPEED = 16;
    private static final double WHEEL_DISTANCE = 3;
    private static final double STEERING_RATE = 28;
    private static final double MOVEMENT_RATE = 18;
    private static final double WHEEL_RATE = 24;
    private final Screen parent;
    private OrbitSchematicModel model;
    private final Set<Integer> held = new HashSet<>();
    private final Identifier textureId = Identifier.fromNamespaceAndPath("litematicainventories",
            "expanded/" + UUID.randomUUID());
    private final GpuSchematicPreview gpu = new GpuSchematicPreview();
    private CompletableFuture<int[]> frame;
    private DynamicTexture texture;
    private Button modeButton;
    private int frameWidth, frameHeight;
    private int requestedWidth, requestedHeight;
    private int textureWidth, textureHeight;
    private long lastMotion, frameStarted;
    private int motionSide = 1920;
    private boolean requestedMotion;
    private double yaw, pitch, zoom;
    private double flightYaw, flightPitch;
    private double targetYaw, targetPitch;
    private long previousFrame;
    private double mouseX = Double.NaN, mouseY;
    private Vec3 eye = Vec3.ZERO;
    private Vec3 velocity = Vec3.ZERO;
    private Vec3 wheelRemaining = Vec3.ZERO;
    private boolean flying, placementOrbit, orbitDrag, dirty = true, cameraReady;

    public ExpandedSchematicScreen(Screen parent, OrbitSchematicModel model, double yaw, double pitch, double zoom) {
        super(Component.translatable("preview.expand"));
        this.parent = parent;
        this.model = model;
        this.yaw = yaw;
        this.pitch = pitch;
        this.zoom = zoom;
    }

    @Override protected void init() {
        var back = Component.translatable("gui.back");
        int backWidth = font.width(back) + 16;
        addPreviewButton(8,8,backWidth,20,back,button -> onClose());
        int modeWidth = Math.max(font.width(modeLabel(false)), font.width(modeLabel(true))) + 16;
        modeButton = addPreviewButton(backWidth+12,8,modeWidth,20,modeLabel(perspectiveView()),
                button -> switchCameraMode());
        double pixelsPerGuiUnit = (double) minecraft.getWindow().getWidth() / Math.max(1, width);
        double area = Math.max(1.0, (double) viewWidth() * height);
        double scale = Math.min(pixelsPerGuiUnit, Math.sqrt(MAX_FRAME_PIXELS / area));
        scale = Math.min(scale, (double) MAX_FRAME_SIDE / Math.max(1, Math.max(viewWidth(), height)));
        frameWidth = Math.max(1, (int) Math.round(viewWidth() * scale));
        frameHeight = Math.max(1, (int) Math.round(height * scale));
        releaseFrame();
        dirty = true;
    }

    protected int viewWidth() { return width; }
    protected boolean placementView() { return false; }

    protected final Button addPreviewButton(int x,int y,int width,int height,Component label,Button.OnPress action) {
        return addRenderableWidget(InterfaceTheme.button(x,y,width,height,label,action));
    }

    protected void setPreviewModel(OrbitSchematicModel model) {
        if (this.model != model) releaseFrame();
        this.model = model;
        dirty = true;
        if (model != null && placementView() && !cameraReady) resetFlightCamera();
    }

    protected boolean isFlying() { return flying; }

    private Component modeLabel(boolean flight) {
        return Component.translatable(flight ? (placementView() ? "placement.preview.orbit" : "preview.orbit") : "preview.flight");
    }

    private boolean perspectiveView() {
        return flying || (placementView() && !placementOrbit);
    }

    private void switchCameraMode() {
        if (!placementView()) {
            toggleFlight();
            return;
        }
        placementOrbit = !placementOrbit;
        orbitDrag = false;
        wheelRemaining = Vec3.ZERO;
        modeButton.setMessage(modeLabel(perspectiveView()));
        dirty = true;
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int x, int y, float delta) {
        long now=System.nanoTime();
        if (previousFrame!=0 && minecraft.isWindowActive()) {
            advanceFlight(Math.clamp((now-previousFrame)*1e-9,0,0.05));
        }
        previousFrame=now;
        modeButton.active = model != null;
        graphics.fill(0, 0, width, height, 0xFF101216);
        boolean perspective = perspectiveView();
        boolean obscured = perspective && model != null && model.blocksView(eye);
        boolean accelerated = gpu.draw(graphics,model,frameWidth,frameHeight,viewWidth(),height,
                perspective?flightYaw:yaw,perspective?flightPitch:pitch,zoom,perspective?eye:null,dirty);
        if (accelerated) dirty=false;
        else updateFrame();
        if (!accelerated && texture != null) {
            graphics.blit(RenderPipelines.GUI_TEXTURED, textureId, 0, 0, 0, 0,
                    viewWidth(), height, textureWidth, textureHeight, textureWidth, textureHeight);
        }
        if (obscured) drawBlockedView(graphics);
        int barColor = placementView() && !StorageSettings.INSTANCE.tileInterface
                ? InterfaceTheme.tone(0xA0181818) : 0xA0181B20;
        graphics.fill(0, 0, width, 36, barColor);
        var hint = Component.translatable(flying ? "preview.flight_hint"
                : perspective ? "placement.preview.inspect" : "preview.orbit_hint");
        String line = font.plainSubstrByWidth(hint.getString(), Math.max(0, width - 16));
        graphics.fill(0, height - 22, width, height, barColor);
        graphics.text(font, line, 8, height - 15, 0xFFE2E6EC);
        if (flying) {
            int cx = viewWidth() / 2, cy = height / 2;
            graphics.fill(cx - 3, cy, cx + 4, cy + 1, 0xA0FFFFFF);
            graphics.fill(cx, cy - 3, cx + 1, cy + 4, 0xA0FFFFFF);
        }
        drawPanel(graphics);
        super.extractRenderState(graphics, flying ? -1 : x, flying ? -1 : y, delta);
    }

    private void drawBlockedView(GuiGraphicsExtractor graphics) {
        int viewport = viewWidth();
        graphics.fill(0, 0, viewport, height, 0x38000000);
        var title = Component.translatable("preview.inside_block");
        var help = Component.translatable(flying ? "preview.inside_block.fly" : "preview.inside_block.inspect");
        int panelWidth = Math.min(viewport - 8, Math.max(font.width(title), font.width(help)) + 20);
        if (panelWidth <= 20) return;
        int left = (viewport - panelWidth) / 2;
        int top = height / 2 - 44;
        graphics.fill(left, top, left + panelWidth, top + 36, 0xC0181818);
        graphics.fill(left, top, left + panelWidth, top + 1, 0xFF9D7854);
        String heading = font.plainSubstrByWidth(title.getString(), panelWidth - 12);
        String instruction = font.plainSubstrByWidth(help.getString(), panelWidth - 12);
        graphics.text(font, heading, (viewport - font.width(heading)) / 2, top + 7, 0xFFF5DDC3);
        graphics.text(font, instruction, (viewport - font.width(instruction)) / 2, top + 21, 0xFFF0E8E0);
    }

    protected void drawPanel(GuiGraphicsExtractor graphics) {}

    private void updateFrame() {
        if (frame != null && frame.isDone()) {
            int[] pixels = frame.getNow(null);
            frame = null;
            if (pixels != null) {
                if (requestedMotion && Math.max(frameWidth,frameHeight)>MIN_MOTION_SIDE) {
                    long elapsed=System.nanoTime()-frameStarted;
                    if (elapsed>MOTION_TARGET_NS*3/2) motionSide=Math.max(MIN_MOTION_SIDE,motionSide-128);
                    else if (elapsed<MOTION_TARGET_NS*3/4) motionSide=Math.min(MAX_MOTION_SIDE,motionSide+128);
                }
                upload(pixels, requestedWidth, requestedHeight);
            }
        }
        if (frame != null || model == null) return;
        boolean moving = lastMotion != 0 && System.nanoTime() - lastMotion < DETAIL_DELAY_NS;
        double scale = moving ? Math.min(1.0, (double) motionSide / Math.max(frameWidth, frameHeight)) : 1;
        int w = Math.max(1, (int) Math.round(frameWidth * scale));
        int h = Math.max(1, (int) Math.round(frameHeight * scale));
        if (!dirty && w == requestedWidth && h == requestedHeight) return;
        requestedMotion = moving;
        frameStarted = System.nanoTime();
        requestedWidth = w;
        requestedHeight = h;
        boolean perspective = perspectiveView();
        double y = perspective ? flightYaw : yaw;
        double p = perspective ? flightPitch : pitch;
        double z = zoom;
        Vec3 position = perspective ? eye : null;
        var snapshot = model;
        dirty = false;
        frame = CompletableFuture.supplyAsync(() -> {
            var pixels = position == null ? snapshot.renderOrbit(w, h, y, p, z)
                    : snapshot.renderFlight(w, h, y, p, position);
            boolean littleEndian = java.nio.ByteOrder.nativeOrder() == java.nio.ByteOrder.LITTLE_ENDIAN;
            for (int i = 0; i < pixels.length; i++) {
                int argb = pixels[i];
                pixels[i] = littleEndian
                        ? Integer.rotateRight(Integer.reverseBytes(argb), 8) : Integer.rotateLeft(argb, 8);
            }
            return pixels;
        }).exceptionally(error -> null);
    }

    private void upload(int[] pixels, int w, int h) {
        if (texture == null || textureWidth != w || textureHeight != h) {
            if (texture != null) minecraft.getTextureManager().release(textureId);
            texture = new DynamicTexture(() -> "Expanded schematic", new NativeImage(w, h, false));
            minecraft.getTextureManager().register(textureId, texture);
            textureWidth = w;
            textureHeight = h;
        }
        org.lwjgl.system.MemoryUtil.memIntBuffer(texture.getPixels().getPointer(), pixels.length).put(pixels);
        texture.upload();
    }

    private void cameraMoved() {
        lastMotion = System.nanoTime();
        dirty = true;
    }

    private void toggleFlight() {
        if (model == null) return;
        if (flying) {
            stopFlight();
        } else {
            if (!placementView() || !cameraReady) resetFlightCamera();
            flying = true;
            previousFrame=System.nanoTime();
            targetYaw=flightYaw;
            targetPitch=flightPitch;
            orbitDrag = false;
            mouseX = Double.NaN;
            var window = minecraft.getWindow();
            InputConstants.grabMouse(window, window.getScreenWidth() / 2d, window.getScreenHeight() / 2d);
        }
        modeButton.setMessage(modeLabel(perspectiveView()));
        dirty = true;
    }

    private void resetFlightCamera() {
        flightYaw = yaw;
        flightPitch = pitch;
        eye = direction(flightYaw, flightPitch).scale(-model.flightDistance(zoom));
        cameraReady = true;
    }

    private void stopFlight() {
        if (!flying) return;
        flying = false;
        held.clear();
        velocity=Vec3.ZERO;
        wheelRemaining=Vec3.ZERO;
        var window = minecraft.getWindow();
        InputConstants.releaseMouse(window, window.getScreenWidth() / 2d, window.getScreenHeight() / 2d);
    }

    private static Vec3 direction(double yaw, double pitch) {
        return new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), -Math.cos(yaw) * Math.cos(pitch));
    }

    @Override public void tick() {
        if (!flying) return;
        if (!minecraft.isWindowActive()) {
            toggleFlight();
            return;
        }
    }

    void advanceFlight(double seconds) {
        if (seconds<=0 || (!flying && wheelRemaining.lengthSqr()==0)) return;
        boolean changed=false;
        if (flying) {
            double yawDelta=Math.IEEEremainder(targetYaw-flightYaw,2*Math.PI);
            double pitchDelta=targetPitch-flightPitch;
            double steering=-Math.expm1(-STEERING_RATE*seconds);
            if (yawDelta!=0 || pitchDelta!=0) {
                flightYaw=Math.abs(yawDelta)<1e-6?targetYaw:flightYaw+yawDelta*steering;
                flightPitch=Math.abs(pitchDelta)<1e-6?targetPitch:flightPitch+pitchDelta*steering;
                changed=true;
            }

            int forward=axis(InputConstants.KEY_W,InputConstants.KEY_S);
            int right=axis(InputConstants.KEY_D,InputConstants.KEY_A);
            int vertical=(held.contains(InputConstants.KEY_SPACE)?1:0)
                    -(held.contains(InputConstants.KEY_LSHIFT)||held.contains(InputConstants.KEY_RSHIFT)?1:0);
            if (forward!=0 || right!=0 || vertical!=0 || velocity.lengthSqr()>1e-8) {
                var side=new Vec3(Math.cos(flightYaw),0,-Math.sin(flightYaw));
                var desired=direction(flightYaw,flightPitch).scale(forward).add(side.scale(right))
                        .add(0,vertical,0).normalize().scale(FLIGHT_SPEED);
                var difference=velocity.subtract(desired);
                double blend=-Math.expm1(-MOVEMENT_RATE*seconds);
                eye=eye.add(desired.scale(seconds)).add(difference.scale(blend/MOVEMENT_RATE));
                velocity=velocity.subtract(difference.scale(blend));
                changed=true;
            } else {
                velocity=Vec3.ZERO;
            }
        }
        if (wheelRemaining.lengthSqr()>0) {
            double blend=wheelRemaining.lengthSqr()<1e-12?1:-Math.expm1(-WHEEL_RATE*seconds);
            var travel=wheelRemaining.scale(blend);
            eye=eye.add(travel);
            wheelRemaining=wheelRemaining.subtract(travel);
            changed=true;
        }
        if (changed) cameraMoved();
    }

    private int axis(int positive, int negative) {
        return (held.contains(positive) ? 1 : 0) - (held.contains(negative) ? 1 : 0);
    }

    public void lookRelative(double dx, double dy) {
        if (!flying || (dx == 0 && dy == 0)) return;
        targetYaw = Math.IEEEremainder(targetYaw - dx * 0.003, 2 * Math.PI);
        targetPitch = Math.clamp(targetPitch + dy * 0.003, -1.56, 1.56);
    }

    public void lookAbsolute(double x, double y) {
        if (!flying) return;
        if (!Double.isNaN(mouseX)) lookRelative(x - mouseX, y - mouseY);
        mouseX = x;
        mouseY = y;
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_F && !placementOrbit
                && !(getFocused() instanceof net.minecraft.client.gui.components.EditBox)
                && held.add(event.key())) {
            toggleFlight();
            held.add(event.key());
            return true;
        }
        if (flying) {
            if (event.key() == InputConstants.KEY_ESCAPE) toggleFlight();
            else held.add(event.key());
            return true;
        }
        return super.keyPressed(event);
    }

    @Override public boolean keyReleased(KeyEvent event) {
        return held.remove(event.key()) || super.keyReleased(event);
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (flying || super.mouseClicked(event, doubleClick)) return true;
        boolean viewClick = event.button() == InputConstants.MOUSE_BUTTON_LEFT && event.y() >= 36
                && event.x() < viewWidth() && event.y() < height - 22;
        if (!viewClick || model == null) return false;
        if (placementView()) {
            setFocused(null);
            if (perspectiveView()) {
                toggleFlight();
                return true;
            }
        }
        orbitDrag = true;
        return true;
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (flying) return true;
        if (!orbitDrag || event.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseDragged(event, dx, dy);
        yaw = Math.IEEEremainder(yaw - dx * 0.018, 2 * Math.PI);
        pitch = Math.clamp(pitch + dy * 0.018, -1.45, 1.45);
        cameraMoved();
        return true;
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) orbitDrag = false;
        return flying || super.mouseReleased(event);
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (vertical == 0 || (placementView() && !flying && x >= viewWidth())) return false;
        if (perspectiveView() && cameraReady) {
            wheelRemaining=wheelRemaining.add(direction(flightYaw,flightPitch).scale(vertical*WHEEL_DISTANCE));
        } else {
            zoom = Math.clamp(zoom * Math.pow(1.14, vertical), 0.4, 5);
            cameraMoved();
        }
        return true;
    }

    @Override public void onClose() { minecraft.setScreenAndShow(parent); }

    @Override public void removed() {
        stopFlight();
        gpu.close();
        releaseFrame();
    }

    private void releaseFrame() {
        if (frame != null) frame.cancel(false);
        frame = null;
        if (texture != null) minecraft.getTextureManager().release(textureId);
        texture = null;
    }

    @Override public boolean isPauseScreen() { return false; }
}
