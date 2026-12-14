package dev.asaul.litematicainventories;

import dev.asaul.litematicainventories.RawMaterialsScreen.*;
import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.ChestType;

public final class CountsFixChecks {
    private static void check(boolean ok,String message){
        if(!ok)throw new AssertionError(message);
    }

    public static void run(){
        bindingLimit();
        sharedBatch();
        snapshot();
        offlineSlots();
    }

    private static void offlineSlots(){
        var contents=new CompoundTag();
        contents.putInt("Size",ContainerMenuAdapter.size(Blocks.HOPPER.defaultBlockState()));
        var item=new CompoundTag();
        item.putString("id","minecraft:stone");
        item.putInt("count",1);
        item.putByte("Slot",(byte)10);
        var list=new ListTag();
        list.add(item);
        contents.put("Items",list);
        check(StorageMaterialList.offlineCounts(contents)==null,"hopper cannot have slot 10");
        item.putByte("Slot",(byte)4);
        check(StorageMaterialList.offlineCounts(contents).size()==1,"last valid hopper slot");
        list.add(item.copy());
        check(StorageMaterialList.offlineCounts(contents)==null,"duplicate offline slot");
    }

    private static void bindingLimit(){
        TrackedStorageStore.load();
        var saved=StorageGroups.encode();
        String oldError=TrackedStorageStore.error;
        try {
            var root=new CompoundTag();
            var list=new ListTag();
            root.put("Bindings",list);
            for(int i=0;i<10_000;i++){
                var entry=new CompoundTag();
                entry.putString("Key","test\n"+i);
                entry.putString("Value",StorageGroups.ALL);
                list.add(entry);
            }
            StorageGroups.validate(root);
            check(StorageGroups.encode().equals(saved),"validation must not install a new organization");
            StorageGroups.restore(root);
            var before=StorageGroups.encode();
            long revision=StorageGroups.revision();
            var changes=new LinkedHashMap<String,Set<String>>();
            changes.put("0",Set.of(""));
            changes.put("extra",Set.of(StorageGroups.ALL));
            check(!StorageGroups.saveBindings("test",changes),"reject binding 10001");
            check(revision==StorageGroups.revision()&&StorageGroups.encode().equals(before),"reject entire batch without mutation");
            StorageGroups.validate(before);
            var extra=new CompoundTag();
            extra.putString("Key","other\nextra");
            extra.putString("Value",StorageGroups.ALL);
            list.add(extra);
            try {
                StorageGroups.validate(root);
                throw new AssertionError("reject global limit across profiles");
            } catch(IllegalArgumentException expected) {}
        } finally {
            StorageGroups.restore(saved);
            TrackedStorageStore.error=oldError;
        }
    }

    private static void sharedBatch(){
        var stick=new Part(new ItemStack(Items.STICK),1);
        var boards=new Part(new ItemStack(Items.OAK_PLANKS),2);
        var recipe=new Recipe(4,List.of(boards));
        var a=new Node(stick,List.of(new Node(boards,List.of())),recipe);
        var b=new Node(stick,List.of(new Node(boards,List.of())),recipe);
        var totals=new HashMap<InventoryComparator.Key,Part>();
        var leftovers=new IdentityHashMap<Recipe,Long>();
        RawMaterialsScreen.collect(a,1,Set.of(),leftovers,totals);
        RawMaterialsScreen.collect(b,1,Set.of(),leftovers,totals);
        check(totals.get(new InventoryComparator.Key(boards.item())).count()==2,"one shared stick batch");
        totals.clear();
        leftovers.clear();
        RawMaterialsScreen.collect(a,1,Set.of(a),leftovers,totals);
        RawMaterialsScreen.collect(b,1,Set.of(a),leftovers,totals);
        check(totals.size()==2&&b.children().getFirst().part().count()==2,"folded branch cannot supply extra sticks");
    }

    private static void snapshot(){
        var single=Blocks.CHEST.defaultBlockState();
        var half=single.setValue(ChestBlock.TYPE,ChestType.RIGHT);
        int version=net.minecraft.SharedConstants.getCurrentVersion().dataVersion().version();
        var snapshot=new ContainerSnapshot("minecraft:chest",half.toString(),27,0,version,new CompoundTag());
        check(!StorageMaterialList.compatibleSnapshot(single,snapshot),"single chest cannot use a double chest snapshot");
        check(StorageMaterialList.compatibleSnapshot(half,snapshot),"matching unloaded chest remains available");
        check(!StorageMaterialList.compatibleSnapshot(half,new ContainerSnapshot("minecraft:chest",half.toString(),27,0,version-1,new CompoundTag())),"wrong version");
        check(!StorageMaterialList.compatibleSnapshot(half,new ContainerSnapshot("minecraft:chest",half.toString(),54,0,version,new CompoundTag())),"wrong size");
    }
}
