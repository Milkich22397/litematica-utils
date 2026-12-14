package dev.asaul.litematicainventories;
import java.util.*;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.selection.*;
import fi.dy.masa.litematica.schematic.*;
import fi.dy.masa.litematica.schematic.placement.*;
import fi.dy.masa.malilib.util.data.tag.converter.DataConverterNbt;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.inventory.ChestMenu;
final class InventoryVerifierChecks {
    private static void check(boolean b,String text){if(!b)throw new AssertionError(text);}
    static void run(Minecraft c,List<String> log)throws Exception{
        var pos=c.player.blockPosition().offset(3,0,4);var area=new AreaSelection();area.setExplicitOrigin(BlockPos.ZERO);area.addSubRegionBox(new Box(BlockPos.ZERO,BlockPos.ZERO,"inventory-verifier"),false);
        var schematic=LitematicaSchematic.createEmptySchematic(area,"inventory-verifier");var region=schematic.getSubRegionContainer("inventory-verifier");region.set(0,0,0,Blocks.CHEST.defaultBlockState());
        var expected=new ArrayList<ItemStack>(Collections.nCopies(27,ItemStack.EMPTY));expected.set(4,new ItemStack(Items.DIAMOND,8));
        schematic.getBlockEntityMapForRegion("inventory-verifier").put(BlockPos.ZERO,DataConverterNbt.fromVanillaCompound(InventoryData.encode(expected,c.level.registryAccess())));
        var placement=SchematicPlacement.createFor(schematic,pos,"inventory-verifier",true,false);var manager=DataManager.getSchematicPlacementManager();manager.addSchematicPlacement(placement,false);
        try{
            c.level.setBlock(pos,Blocks.CHEST.defaultBlockState(),3);var menu=ChestMenu.threeRows(90,c.player.getInventory());var o=new ContainerRecorder.Opening(c.level,menu,ContainerMenuAdapter.create(menu,pos,Blocks.CHEST.defaultBlockState()));o.synchronizedMenu=true;
            check(PlacementInventories.results(placement).getFirst().status().equals("unknown"),"unopened container is unknown");
            PlacementInventories.observe(o,o.adapter.copyItems());var result=PlacementInventories.results(placement).getFirst();check(result.status().equals("different")&&result.details().getFirst().startsWith("5:"),"missing item reports its exact slot");
            menu.slots.get(4).set(new ItemStack(Items.DIAMOND,7));PlacementInventories.observe(o,o.adapter.copyItems());check(PlacementInventories.results(placement).getFirst().status().equals("different"),"wrong quantity is not a match");
            menu.slots.get(4).set(new ItemStack(Items.STONE,8));PlacementInventories.observe(o,o.adapter.copyItems());check(PlacementInventories.results(placement).getFirst().status().equals("different"),"wrong item is not a match");
            menu.slots.get(4).set(new ItemStack(Items.DIAMOND,8));PlacementInventories.observe(o,o.adapter.copyItems());check(PlacementInventories.results(placement).getFirst().status().equals("match"),"matching synchronized contents");
            PlacementInventories.shutdown();var field=PlacementInventories.class.getDeclaredField("loaded");field.setAccessible(true);((Map<?,?>)field.get(null)).clear();check(PlacementInventories.results(placement).getFirst().status().equals("match"),"saved observation reloads from disk");
            ((Map<?,?>)field.get(null)).clear();
            c.level.setBlock(pos,Blocks.AIR.defaultBlockState(),3);PlacementInventories.blockChanged(pos);c.level.setBlock(pos,Blocks.CHEST.defaultBlockState(),3);check(PlacementInventories.results(placement).getFirst().status().equals("unknown"),"container replaced before verifier opens cannot inherit old contents");
            PlacementInventories.shutdown();((Map<?,?>)field.get(null)).clear();check(PlacementInventories.results(placement).getFirst().status().equals("unknown"),"container invalidation persists to disk");PlacementInventories.observe(o,o.adapter.copyItems());
            PlacementInventories.shutdown();((Map<?,?>)field.get(null)).clear();
            placement.setEnabled(false);
            c.level.setBlock(pos,Blocks.AIR.defaultBlockState(),3);
            PlacementInventories.blockChanged(pos);
            placement.setEnabled(true);
            check(PlacementInventories.results(placement).getFirst().status().equals("block"),"wrong block without observation");
            c.level.setBlock(pos,Blocks.CHEST.defaultBlockState(),3);check(PlacementInventories.results(placement).getFirst().status().equals("unknown"),"container replaced before verifier opens cannot inherit old contents");
            PlacementInventories.shutdown();((Map<?,?>)field.get(null)).clear();check(PlacementInventories.results(placement).getFirst().status().equals("unknown"),"container invalidation persists to disk");PlacementInventories.observe(o,o.adapter.copyItems());
            var rotated=Blocks.CHEST.defaultBlockState().setValue(net.minecraft.world.level.block.ChestBlock.FACING,net.minecraft.core.Direction.EAST);
            c.level.setBlock(pos,rotated,3);
            PlacementInventories.blockChanged(pos);
            var rotatedOpening=new ContainerRecorder.Opening(c.level,menu,ContainerMenuAdapter.create(menu,pos,rotated));
            rotatedOpening.synchronizedMenu=true;
            PlacementInventories.observe(rotatedOpening,rotatedOpening.adapter.copyItems());
            check(PlacementInventories.results(placement).getFirst().status().equals("match"),"single chest orientation does not change contents");
            PlacementInventories.shutdown();
            ((Map<?,?>)field.get(null)).clear();
            for(int cycle=0;cycle<12;cycle++) {
                check(PlacementInventories.results(placement).getFirst().status().equals("match"),"reload before detach");
                PlacementInventories.disconnect();
                PlacementInventories.shutdown();
                PlacementInventories.tick();
                check(((Map<?,?>)field.get(null)).isEmpty(),"M01 clean verifier states released");
            }
            var path=PlacementInventories.file(placement);
            var backup=path.resolveSibling(path.getFileName()+".bak");
            var invalid=new net.minecraft.nbt.CompoundTag();
            invalid.putInt("Schema",1);
            net.minecraft.nbt.NbtIo.writeCompressed(invalid,path);
            check(PlacementInventories.results(placement).getFirst().status().equals("match"),"missing Entries recovers from verifier backup");
            ((Map<?,?>)field.get(null)).clear();
            java.nio.file.Files.deleteIfExists(backup);
            invalid.putInt("Schema",2);
            net.minecraft.nbt.NbtIo.writeCompressed(invalid,path);
            var original=java.nio.file.Files.readAllBytes(path);
            PlacementInventories.observe(rotatedOpening,rotatedOpening.adapter.copyItems());
            PlacementInventories.shutdown();
            check(Arrays.equals(original,java.nio.file.Files.readAllBytes(path)),"newer verifier schema remains untouched");
            ((Map<?,?>)field.get(null)).clear();
            check(PlacementInventories.results(placement).getFirst().status().equals("match"),"new observations survive separately");
            c.setScreenAndShow(new fi.dy.masa.litematica.gui.GuiSchematicVerifier(placement));var screen=new InventoryVerifierScreen(c.gui.screen(),placement);
            c.setScreenAndShow(screen);
            var rows=InventoryVerifierScreen.class.getDeclaredField("rows");
            var page=InventoryVerifierScreen.class.getDeclaredField("page");
            rows.setAccessible(true);page.setAccessible(true);
            var actualRows=rows.get(screen);
            var many=new java.util.ArrayList<PlacementInventories.Result>();
            for(int i=0;i<20000;i++)many.add(new PlacementInventories.Result(new net.minecraft.core.BlockPos(i,64,1),"unknown",java.util.List.of()));
            rows.set(screen,many);
            long start=System.nanoTime();
            for(int i=0;i<100;i++){page.setInt(screen,i);screen.initGui();}
            check(rows.get(screen)==many,"navigation reused 20k rows");
            log.add("VERIFIER pages100 20000 synthetic rows ns "+(System.nanoTime()-start));
            rows.set(screen,actualRows);
            var first=PlacementInventories.results(placement).getFirst().pos();
            screen.chunkChanged(first.getX()>>4,first.getZ()>>4);
            screen.tick();
            check(rows.get(screen)!=actualRows,"chunk transition refreshes verifier");
            c.setScreenAndShow(null);
            PlacementInventories.shutdown();manager.removeSchematicPlacement(placement,false);check(PlacementInventories.results(placement).getFirst().status().equals("unknown"),"removed observation is hidden immediately");PlacementInventories.shutdown();((Map<?,?>)field.get(null)).clear();check(PlacementInventories.results(placement).getFirst().status().equals("unknown"),"explicit removal deletes persisted observations");
            log.add("INVENTORY VERIFIER PASS: unknown, missing slot, match, disk reload, native verifier UI, placement removal");
        }finally{manager.removeSchematicPlacement(placement,false);PlacementInventories.removed(placement);}
    }
}
