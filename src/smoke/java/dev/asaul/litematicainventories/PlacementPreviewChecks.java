package dev.asaul.litematicainventories;

import com.mojang.blaze3d.platform.InputConstants;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.gui.GuiPlacementConfiguration;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.selection.AreaSelection;
import fi.dy.masa.litematica.selection.Box;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

final class PlacementPreviewChecks {
    static void run(Minecraft client,List<String> log) throws Exception {
        var pos=client.player.blockPosition().offset(2,3,2);
        var marker=pos.east();
        var original=client.level.getBlockState(marker);
        var chestPos=marker.east();
        var originalChest=client.level.getBlockState(chestPos);
        var cameraBlocks = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<net.minecraft.world.level.block.state.BlockState>();
        cameraBlocks.put(BlockPos.ZERO.asLong(), Blocks.STONE.defaultBlockState());
        cameraBlocks.put(BlockPos.ZERO.east().asLong(), Blocks.GLASS.defaultBlockState());
        var cameraScene = OrbitSchematicModel.bake(cameraBlocks, null,
                new PlacementPreviewScene.Bounds(BlockPos.ZERO, BlockPos.ZERO));
        check(cameraScene.blocksView(net.minecraft.world.phys.Vec3.ZERO), "terrain hides view inside solid block");
        check(!cameraScene.blocksView(new net.minecraft.world.phys.Vec3(1,0,0)), "glass leaves view visible");
        check(!cameraScene.blocksView(new net.minecraft.world.phys.Vec3(-1,0,0)), "leaving terrain restores view");
        check(!OrbitSchematicModel.bake(cameraBlocks,null,null).blocksView(net.minecraft.world.phys.Vec3.ZERO),
                "standalone schematic keeps free-flight view");

        for (var block : List.of(Blocks.CHEST, Blocks.TRAPPED_CHEST, Blocks.ENDER_CHEST,
                Blocks.SHULKER_BOX, Blocks.REDSTONE_TORCH, Blocks.REPEATER, Blocks.COMPARATOR)) {
            var blocks = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<net.minecraft.world.level.block.state.BlockState>();
            blocks.put(BlockPos.ZERO.asLong(),block.defaultBlockState());
            var model = OrbitSchematicModel.bake(blocks,null,null);
            check(model!=null && model.faceCount(false)>0,"preview bakes " + block);
            if (block != Blocks.COMPARATOR && block instanceof net.minecraft.world.level.block.EntityBlock) {
                check(java.util.stream.IntStream.range(0,model.faceCount(false))
                        .anyMatch(i -> !model.faceAtlas(false,i).equals(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS)),
                        "preview uses native entity atlas for " + block);
            }
        }
        var area=new AreaSelection();
        area.setExplicitOrigin(BlockPos.ZERO);
        area.addSubRegionBox(new Box(BlockPos.ZERO,BlockPos.ZERO,"scene"),false);
        var schematic=LitematicaSchematic.createEmptySchematic(area,"scene");
        schematic.getSubRegionContainer("scene").set(0,0,0,Blocks.STONE.defaultBlockState());
        var placement=SchematicPlacement.createFor(schematic,pos,"preview fixture",true,false);
        var manager=DataManager.getSchematicPlacementManager();
        manager.addSchematicPlacement(placement,false);
        var config=new GuiPlacementConfiguration(placement);
        boolean previousLayout=StorageSettings.INSTANCE.tileInterface;
        try {
            StorageSettings.INSTANCE.tileInterface=false;
            client.level.setBlock(marker,Blocks.GOLD_BLOCK.defaultBlockState(),3);
            client.level.setBlock(chestPos,Blocks.CHEST.defaultBlockState(),3);
            client.setScreenAndShow(config);
            var label=Component.translatable("placement.preview.open").getString();
            var accessor=(dev.asaul.litematicainventories.mixin.GuiBaseButtonsAccess)config;
            fi.dy.masa.malilib.gui.button.ButtonBase open=null;
            for (var button : accessor.storage$buttons()) {
                if (label.equals(field(button,fi.dy.masa.malilib.gui.button.ButtonBase.class,"displayString"))) {
                    open=button;
                    break;
                }
            }
            check(open!=null,"native placement configuration has preview button");
            SmokeTests.checkTileButton(open,false);
            StorageSettings.INSTANCE.tileInterface=true;
            SmokeTests.checkTileButton(open,true);
            StorageSettings.INSTANCE.tileInterface=false;
            config.onMouseClicked(click(open.getX()+2,open.getY()+2),false);
            check(ClientScreenAccess.get(client) instanceof PlacementPreviewScreen,"placement configuration opens contextual preview");
            var screen=(PlacementPreviewScreen)ClientScreenAccess.get(client);
            checkButtonTheme(screen,false);
            ready(client,screen);
            var originalModel = field(screen,ExpandedSchematicScreen.class,"model");
            var resourceModels = PlacementPreviewScreen.class.getDeclaredField("resourceModels");
            resourceModels.setAccessible(true);
            resourceModels.set(screen,new Object());
            ready(client,screen);
            check(originalModel != field(screen,ExpandedSchematicScreen.class,"model"),
                    "resource generation change rebuilds the displayed preview");
            boolean gpu=GpuSchematicPreview.supported();
            if (gpu) checkFrame(client,screen);
            press(screen,"placement.preview.orbit",false);
            var viewport=click(25,55);
            var originalYaw=field(screen,ExpandedSchematicScreen.class,"yaw");
            var originalZoom=field(screen,ExpandedSchematicScreen.class,"zoom");
            var originalEye=field(screen,ExpandedSchematicScreen.class,"eye");
            check(screen.mouseClicked(viewport,false) && screen.mouseDragged(viewport,12,5)
                    && !originalYaw.equals(field(screen,ExpandedSchematicScreen.class,"yaw"))
                    && !(boolean)field(screen,ExpandedSchematicScreen.class,"flying"),
                    "dragging the viewport in orbit mode rotates without capturing the mouse");
            screen.mouseReleased(viewport);
            screen.keyPressed(key(InputConstants.KEY_F));
            check(!(boolean)field(screen,ExpandedSchematicScreen.class,"flying"),"orbit mode keeps the cursor available");
            check(screen.mouseScrolled(25,55,0,1),"orbit viewport handles the wheel");
            screen.advanceFlight(0.05);
            check(!originalZoom.equals(field(screen,ExpandedSchematicScreen.class,"zoom"))
                    && originalEye.equals(field(screen,ExpandedSchematicScreen.class,"eye")),
                    "orbit wheel changes zoom and preserves the free-flight camera");
            if (gpu) {
                checkFrame(client,screen);
                log.add("PLACEMENT GPU PASS: perspective and orbit render into the GPU framebuffer");
            }
            press(screen,"preview.flight",false);
            check(!(boolean)field(screen,ExpandedSchematicScreen.class,"flying"),
                    "selecting free flight waits for a viewport click");
            var capture=(PlacementPreviewScene.Capture)field(screen,PlacementPreviewScreen.class,"capture");
            check(capture.world.get(marker.asLong()).is(Blocks.GOLD_BLOCK),"scene captures nearby loaded blocks");
            var transform=PlacementPreviewScene.Transform.of(placement);
            check(PlacementPreviewScene.composite(capture,placement,transform,true).get(pos.asLong()).is(Blocks.STONE),
                    "after scene overlays the placed block");
            check(PlacementPreviewScene.composite(capture,placement,transform,false).get(pos.asLong())!=Blocks.STONE.defaultBlockState(),
                    "before scene omits the placed block");
            var frozen=PlacementPreviewScene.snapshot(placement);
            schematic.getSubRegionContainer("scene").set(0,0,0,Blocks.DIRT.defaultBlockState());
            check(PlacementPreviewScene.composite(capture,frozen,transform,true).get(pos.asLong()).is(Blocks.STONE),
                    "F07 preview snapshot is independent of later edits");
            schematic.getSubRegionContainer("scene").set(0,0,0,Blocks.STONE.defaultBlockState());
            var coords=(EditBox[])field(screen,PlacementPreviewScreen.class,"coordinates");
            check(capture.margin==24,"small placements capture the wider surroundings");
            var buttons=(Button[])field(screen,PlacementPreviewScreen.class,"nudges");
            var xButton=buttons[0];
            int wheelX=xButton.getX()+2,wheelY=xButton.getY()+2;
            check(screen.mouseScrolled(wheelX,wheelY,0,1) && coords[0].getValue().equals(Integer.toString(pos.getX()+1)),
                    "wheel up on the axis button increases the coordinate");
            check(screen.mouseScrolled(wheelX,wheelY,0,-1) && coords[0].getValue().equals(Integer.toString(pos.getX())),
                    "wheel down on the axis button decreases the coordinate");
            var shiftAlt=new MouseButtonEvent(xButton.getX()+2,xButton.getY()+2,
                    new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT,InputConstants.MOD_SHIFT|InputConstants.MOD_ALT));
            check(screen.mouseClicked(shiftAlt,false) && coords[0].getValue().equals(Integer.toString(pos.getX()+32)),
                    "left click with Shift and Alt uses the native 32-block step");
            ready(client,screen);
            check(field(screen,PlacementPreviewScreen.class,"capture")==capture
                    && field(screen,PlacementPreviewScreen.class,"incoming")!=null,
                    "draft is shown with the old snapshot while its replacement is prepared");
            ready(client,screen);
            var movedCapture=(PlacementPreviewScene.Capture)field(screen,PlacementPreviewScreen.class,"capture");
            check(!movedCapture.world.containsKey(marker.asLong()),"replacement drops blocks outside the new surroundings");
            check(movedCapture!=capture && movedCapture.focus.min().equals(pos.east(32))
                    && movedCapture.area.contains(new PlacementPreviewScene.Bounds(pos.east(32),pos.east(32))),
                    "environment capture follows a draft moved outside the first snapshot");
            var rightAlt=new MouseButtonEvent(xButton.getX()+2,xButton.getY()+2,
                    new MouseButtonInfo(InputConstants.MOUSE_BUTTON_RIGHT,InputConstants.MOD_ALT));
            check(screen.mouseClicked(rightAlt,false) && coords[0].getValue().equals(Integer.toString(pos.getX()+28)),
                    "right click with Alt subtracts four blocks from the same button");
            coords[0].setValue(Integer.toString(pos.getX()));
            ready(client,screen);
            screen.mouseClicked(click(coords[0].getX()+4,coords[0].getY()+4),false);
            coords[0].setValue(Integer.toString(pos.getX()+3));
            screen.keyPressed(key(InputConstants.KEY_F));
            check(!(boolean)field(screen,ExpandedSchematicScreen.class,"flying"),"focused coordinate catches flight hotkey");
            screen.keyPressed(key(InputConstants.KEY_RETURN));
            check(placement.getOrigin().equals(pos),"editing only changes draft");
            screen.mouseClicked(click(25,55),false);
            check((boolean)field(screen,ExpandedSchematicScreen.class,"flying"),"clicking viewport starts flight");
            screen.mouseScrolled(25,55,0,1);
            screen.advanceFlight(0.05);
            var eye=field(screen,ExpandedSchematicScreen.class,"eye");
            screen.keyPressed(key(InputConstants.KEY_ESCAPE));
            check(ClientScreenAccess.get(client)==screen && !(boolean)field(screen,ExpandedSchematicScreen.class,"flying"),
                    "Escape releases flight without closing the editor");
            press(screen,"placement.preview.after",false);
            ready(client,screen);
            check(eye.equals(field(screen,ExpandedSchematicScreen.class,"eye")),"switching the scene retains camera position");
            press(screen,"gui.cancel",false);
            check(ClientScreenAccess.get(client)==config && placement.getOrigin().equals(pos),"cancel discards edits");

            StorageSettings.INSTANCE.tileInterface=true;
            screen=new PlacementPreviewScreen(config,placement);
            client.setScreenAndShow(screen);
            checkButtonTheme(screen,true);
            coords=(EditBox[])field(screen,PlacementPreviewScreen.class,"coordinates");
            coords[0].setValue(Integer.toString(pos.getX()+4));
            var rotate=(Button)field(screen,PlacementPreviewScreen.class,"rotation");
            screen.mouseClicked(click(rotate.getX()+2,rotate.getY()+2),false);
            ready(client,screen);
            press(screen,"placement.preview.apply",false);
            check(ClientScreenAccess.get(client)==config && placement.getOrigin().equals(pos.east(4))
                    && placement.getRotation()==Rotation.CLOCKWISE_90,"Apply commits draft using Litematica");
            check(client.level.getBlockState(marker).is(Blocks.GOLD_BLOCK),"applying placement does not edit world blocks");
        } finally {
            StorageSettings.INSTANCE.tileInterface=previousLayout;
            client.setScreenAndShow(null);
            client.level.setBlock(marker,original,3);
            client.level.setBlock(chestPos,originalChest,3);
            manager.removeSchematicPlacement(placement,false);
        }
        log.add("PLACEMENT PREVIEW PASS: classic and tile controls, orbit and flight switching, wider terrain, background replacement, coordinates, before/after, cancel, apply");
    }

    private static void checkButtonTheme(PlacementPreviewScreen screen,boolean tiles) {
        var buttons=screen.children().stream().filter(Button.class::isInstance).toList();
        check(buttons.size()==10 && buttons.stream().allMatch(button -> (button instanceof PreviewButton)==tiles),
                "toolbar and placement controls all follow the selected interface");
    }

    private static void checkFrame(Minecraft client, PlacementPreviewScreen screen) throws Exception {
        var graphics=new fi.dy.masa.malilib.render.GuiContext(client,
                new net.minecraft.client.renderer.state.gui.GuiRenderState(),0,0).getGuiGraphics();
        SmokeTests.checkFullPreviewFrame(client,screen,graphics);
    }

    private static void ready(Minecraft client,PlacementPreviewScreen screen) throws Exception {
        for (int i=0;i<100;i++) {
            screen.tick();
            var job=(CompletableFuture<?>)field(screen,PlacementPreviewScreen.class,"loading");
            if (job!=null) {
                client.managedBlock(job.completeOnTimeout(null,15,TimeUnit.SECONDS)::isDone);
                check(job.getNow(null)!=null,"placement scene produces a renderable model");
                screen.tick();
                return;
            }
        }
        throw new AssertionError("placement preview never scheduled terrain rendering");
    }

    private static Object field(Object object,Class<?> owner,String name) throws Exception {
        var field=owner.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(object);
    }

    private static void press(PlacementPreviewScreen screen,String key,boolean doubleClick) {
        var label=Component.translatable(key).getString();
        var button=screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(item -> item.getMessage().getString().equals(label)).findFirst().orElseThrow();
        check(screen.mouseClicked(click(button.getX()+2,button.getY()+2),doubleClick),"button handles click: "+key);
    }

    private static MouseButtonEvent click(int x,int y) {
        return new MouseButtonEvent(x,y,new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT,0));
    }

    private static KeyEvent key(int key) { return new KeyEvent(key,0,0); }
    private static void check(boolean condition,String message) { if (!condition) throw new AssertionError(message); }
}
