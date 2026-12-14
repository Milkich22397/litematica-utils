package dev.asaul.litematicainventories;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.world.item.*;
import net.minecraft.client.Minecraft;

final class RecoveryChecks {
    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }

    static void run(Minecraft client) throws Exception {
        rejectsOversized();
        if(Boolean.getBoolean("storages.stress")) {largeSnapshots(); validFrames();}
        rejectsInvalidStack(client);
        var legacy=StorageSettings.parse("{\"missingColor\":-11167233,\"maxEntries\":0}");
        check(legacy.missingColor==0x665599FF && legacy.maxEntries==1,"legacy settings migration");
        legacy.missingColor=0xFF5599FF;
        check(StorageSettings.parse(new com.google.gson.Gson().toJson(legacy)).missingColor==0xFF5599FF,"custom opacity preserved");
    }

    private static boolean exceedsBudget(Throwable failure) {
        while(failure!=null) {
            if(failure instanceof NbtAccounterException)return true;
            failure=failure.getCause();
        }
        return false;
    }

    private static void rejectsOversized() throws Exception {
        Path dir=Files.createTempDirectory(StorageSettings.DIRECTORY,"budget-check-");
        Path path=dir.resolve("test.nbt"), backup=dir.resolve("test.nbt.bak"), tmp=dir.resolve("test.nbt.tmp");
        try {
            CompoundTag good=PersistentInventoryStore.encode(Map.of());
            SafeNbt.write(path,good,4096,PersistentInventoryStore::decode);
            byte[] original=Files.readAllBytes(path);
            CompoundTag large=good.copy();
            large.putByteArray("Large",new byte[8192]);
            try {
                SafeNbt.write(path,large,4096,PersistentInventoryStore::decode);
                throw new AssertionError("D01 accepted oversize");
            } catch(IOException expected) {
                check(exceedsBudget(expected),"real reader budget");
            }
            check(Arrays.equals(original,Files.readAllBytes(path))&&Arrays.equals(original,Files.readAllBytes(backup)),"D01 both files intact");
            Files.write(tmp,new byte[]{1,2});
            check(SafeNbt.read(path,4096,PersistentInventoryStore::decode).isEmpty(),"interrupted temp ignored");
            Files.write(path,new byte[]{1}); Files.write(backup,new byte[]{2});
            try { SafeNbt.read(path,4096,PersistentInventoryStore::decode);throw new AssertionError("both corrupt"); }
            catch(IOException expected) {}
            try { SafeNbt.write(path,good,4096,PersistentInventoryStore::decode);throw new AssertionError("overwrote corrupt originals"); }
            catch(IOException expected) {}
            check(Files.size(path)==1 && Files.size(backup)==1,"preserve corrupt originals");
            Files.write(path,original);
            SafeNbt.read(path,4096,PersistentInventoryStore::decode);
        } finally {
            Files.deleteIfExists(tmp); Files.deleteIfExists(path); Files.deleteIfExists(backup); Files.deleteIfExists(dir);
        }
    }

    // Run separately from the JFR comparison. Real budgets, compressed contents and disk transaction.
    private static void largeSnapshots() throws Exception {
        Path dir=Files.createTempDirectory(StorageSettings.DIRECTORY,"stress-");
        Path file=dir.resolve("stress.nbt");
        var root=PersistentInventoryStore.encode(Map.of());
        var entries=root.getListOrEmpty("Entries");
        var items=new ListTag();
        for(int i=0;i<27;i++) {
            var stack=new CompoundTag();
            stack.putString("id","minecraft:stone");
            stack.putInt("count",64);
            stack.putByte("Slot",(byte)i);
            items.add(stack);
        }
        var data=new CompoundTag();
        data.put("Items",items);
        try {
            SafeNbt.write(file,root,4096,PersistentInventoryStore::decode);
            byte[] baseline=Files.readAllBytes(file);
            for(int i=1;i<=50000;i++) {
                var e=new CompoundTag();
                e.putLong("Pos",i);
                e.putInt("Size",27);
                e.put("Data",data);
                entries.add(e);
                if(i!=10000 && i!=50000)continue;
                int mib=i==10000?64:256;
                long start=System.nanoTime();
                try {
                    SafeNbt.write(file,root,mib*1024L*1024,PersistentInventoryStore::decode);
                    throw new AssertionError("budget not enforced");
                } catch(IOException failure) {
                    check(exceedsBudget(failure),"budget cause at "+i);
                }
                check(Arrays.equals(baseline,Files.readAllBytes(file)) &&
                        Arrays.equals(baseline,Files.readAllBytes(dir.resolve("stress.nbt.bak"))),"both generations survive");
                System.out.println("NBT STRESS PASS "+i+" / "+mib+" MiB, rejected in "+(System.nanoTime()-start)/1000000+" ms");
            }
        } finally {
            for(String suffix:List.of("",".tmp",".bak"))Files.deleteIfExists(dir.resolve("stress.nbt"+suffix));
            Files.deleteIfExists(dir);
        }
    }

    private static void validFrames() throws IOException {
        var path=Files.createTempDirectory(StorageSettings.DIRECTORY,"frames-").resolve("fixture.nbt");
        var root=PersistentInventoryStore.encode(Map.of());
        var entries=root.getListOrEmpty("Entries");
        var data=new CompoundTag();
        data.put("Items",new ListTag());
        data.putByteArray("padding",new byte[8192]);
        for(int i=0;i<8500;i++){
            var row=new CompoundTag();
            row.putString("Block","minecraft:chest");row.putString("State","chest");
            row.putString("World","fixture");row.putString("Dimension","test");
            row.putInt("Size",27);row.putLong("Pos",i);row.put("Data",data);
            entries.add(row);
        }
        SafeNbt.write(path,root,64L<<20,PersistentInventoryStore::decode);
        check(NbtIo.readCompressed(path,NbtAccounter.create(64L<<20)).contains("Parts"),"expected partitioned file");
        var restored=SafeNbt.read(path,64L<<20,PersistentInventoryStore::decode);
        check(restored.size()==8500,"partitioned count");
        for(int i=0;i<8500;i++)check(restored.get(new CacheKey("fixture","test",net.minecraft.core.BlockPos.of(i))).blockEntityData().equals(data),"partitioned content");
        System.out.println("FRAMES PASS 8500 / 64 MiB");
        Files.delete(path);Files.delete(path.resolveSibling("fixture.nbt.bak"));Files.delete(path.getParent());
    }

    private static void rejectsInvalidStack(Minecraft client) {
        var before=PersistentInventoryStore.error;
        try {
            var stack=new ItemStack(Items.STONE,128);
            var result=new CompoundTag[]{new CompoundTag()};
            var prior=result[0];
            check(!ContainerRecorder.safelyRecord(()->result[0]=InventoryData.encode(List.of(stack),client.level.registryAccess()))
                    && result[0]==prior,"F01 codec error preserves snapshot");
            stack.setCount(1);
            check(ContainerRecorder.safelyRecord(()->result[0]=InventoryData.encode(List.of(stack),client.level.registryAccess()))
                    && result[0]!=prior,"F01 next valid item saved");
        } finally {PersistentInventoryStore.error=before;}
    }
}
