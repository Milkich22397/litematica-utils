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
            c.setScreenAndShow(new fi.dy.masa.litematica.gui.GuiSchematicVerifier(placement));c.setScreenAndShow(new InventoryVerifierScreen(c.gui.screen(),placement));c.setScreenAndShow(null);
            PlacementInventories.shutdown();manager.removeSchematicPlacement(placement,false);check(PlacementInventories.results(placement).getFirst().status().equals("unknown"),"removed observation is hidden immediately");PlacementInventories.shutdown();((Map<?,?>)field.get(null)).clear();check(PlacementInventories.results(placement).getFirst().status().equals("unknown"),"explicit removal deletes persisted observations");
            log.add("INVENTORY VERIFIER PASS: unknown, missing slot, match, disk reload, native verifier UI, placement removal");
        }finally{manager.removeSchematicPlacement(placement,false);PlacementInventories.removed(placement);}
    }
}
