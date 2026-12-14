package dev.asaul.litematicainventories;

import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;

public final class StoreFixChecks {
    private static void check(boolean value,String message){
        if(!value)throw new AssertionError(message);
    }

    public static void run() throws Exception {
        verifyStructure();
        verifyTimeout();
    }

    private static void verifyStructure() throws Exception {
        Files.createDirectories(StorageSettings.DIRECTORY);
        var dir=Files.createTempDirectory(StorageSettings.DIRECTORY,"store-smoke-");
        var file=dir.resolve("cache.nbt");
        var backup=dir.resolve("cache.nbt.bak");
        try{
            var good=PersistentInventoryStore.encode(Map.of());
            NbtIo.writeCompressed(good,backup);
            check(TrackedStorageStore.decode(good).isEmpty(),"empty Entries is valid");
            for(boolean missing:new boolean[]{true,false}){
                var invalid=new CompoundTag();invalid.putInt("Schema",1);
                if(!missing)invalid.putInt("Entries",7);
                try{TrackedStorageStore.decode(invalid);throw new AssertionError("accepted malformed ledger");}
                catch(IllegalArgumentException expected){}
                try{PersistentInventoryStore.decode(invalid);throw new AssertionError("accepted malformed cache");}
                catch(IllegalArgumentException expected){}
                NbtIo.writeCompressed(invalid,file);
                check(SafeNbt.read(file,1024*1024,PersistentInventoryStore::decode).isEmpty()&&SafeNbt.recovered(file),"cache backup selected");
                check(SafeNbt.read(file,1024*1024,TrackedStorageStore::decode).isEmpty()&&SafeNbt.recovered(file),"ledger backup selected");
            }
            NbtIo.writeCompressed(good,file);
            SafeNbt.read(file,1024*1024,PersistentInventoryStore::decode);
        }finally{
            Files.deleteIfExists(file);Files.deleteIfExists(backup);Files.deleteIfExists(dir);
        }
    }

    private static Field cacheField(String name)throws Exception{
        Field f=SessionInventoryCache.class.getDeclaredField(name);f.setAccessible(true);return f;
    }
    @SuppressWarnings("unchecked")
    private static void verifyTimeout() throws Exception {
        SessionInventoryCache.flush();PersistentInventoryStore.awaitWrites();
        Field loading=cacheField("LOADING"),loaded=cacheField("loaded"),dirty=cacheField("dirty");
        check(loaded.getBoolean(null),"cache ready before timeout simulation");
        var cache=(Map<CacheKey,ContainerSnapshot>)cacheField("CACHE").get(null);
        var saved=new HashMap<>(cache);
        String oldError=PersistentInventoryStore.error;
        var delayed=new CompletableFuture<Map<CacheKey,ContainerSnapshot>>(){
            @Override public Map<CacheKey,ContainerSnapshot> get(long timeout,TimeUnit unit)throws TimeoutException{
                throw new TimeoutException("controlled timeout");
            }
        };
        var old=new CacheKey("timeout","dim",BlockPos.ZERO);
        var removed=new CacheKey("timeout","dim",BlockPos.ZERO.above());
        var added=new CacheKey("timeout","dim",BlockPos.ZERO.below());
        var data=new CompoundTag();data.put("Items",new ListTag());
        var value=new ContainerSnapshot("minecraft:chest","chest",27,1,1,data);
        try{
            cache.clear();loading.set(null,delayed);loaded.setBoolean(null,false);
            SessionInventoryCache.put(added,value);SessionInventoryCache.remove(removed);
            SessionInventoryCache.removeOlderThan(1);
            SessionInventoryCache.flush();
            check(!loaded.getBoolean(null)&&loading.get(null)==delayed&&dirty.getBoolean(null),"timeout retains pending merge and forbids partial save");
            delayed.complete(Map.of(old,value,removed,value));
            check(SessionInventoryCache.snapshot().keySet().equals(Set.of(old,added)),"late merge honors additions and removals");
        }finally{
            cache.clear();cache.putAll(saved);loaded.setBoolean(null,true);loading.set(null,null);
            ((Set<?>)cacheField("removed").get(null)).clear();dirty.setBoolean(null,false);
            PersistentInventoryStore.error=oldError;
        }
    }
}
