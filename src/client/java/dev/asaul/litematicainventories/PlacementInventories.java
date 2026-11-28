package dev.asaul.litematicainventories;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.world.item.ItemStack;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Observations scoped to a placement UUID and world, independent of resource tracking/recording. */
public final class PlacementInventories {
    private record Scope(String world,String dimension,UUID placement) {}
    private static final class State { final Map<BlockPos,ContainerSnapshot> items=new HashMap<>(); boolean dirty; }
    private record Recent(List<ItemStack> items,long time) {}
    private static final Map<ContainerRecorder.Opening,Recent> recent=new WeakHashMap<>();
    private static final Queue<Scope> failed=new ConcurrentLinkedQueue<>();
    private static final Map<Scope,State> loaded=new HashMap<>();
    private static final ExecutorService IO=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"StoragesPlus-verifier");t.setDaemon(true);return t;});
    private static Scope scope(SchematicPlacement p){var c=Minecraft.getInstance();return new Scope(SessionContext.serverId(c),SessionContext.dimensionId(c),p.getHashId());}
    private static Path file(Scope s){String world=UUID.nameUUIDFromBytes((s.world+"\n"+s.dimension).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();return StorageSettings.DIRECTORY.resolve("placement-inventories").resolve(world).resolve(s.placement+".nbt");}
    private static State state(Scope key){return loaded.computeIfAbsent(key,k->{var result=new State();Path path=file(k);if(Files.exists(path))try{
        var root=NbtIo.readCompressed(path,NbtAccounter.create(64L*1024*1024));if(root.getIntOr("Schema",0)!=1)throw new IllegalArgumentException("Unknown verifier data schema");
        for(var raw:root.getListOrEmpty("Entries"))if(raw instanceof CompoundTag e){int size=e.getIntOr("Size",0);if(size<1||size>27||result.items.size()>=50000)throw new IllegalArgumentException("Invalid verifier inventory");result.items.put(BlockPos.of(e.getLongOr("Pos",0)),new ContainerSnapshot(e.getStringOr("Block",""),e.getStringOr("State",""),size,e.getLongOr("Observed",0),e.getIntOr("DataVersion",0),e.getCompoundOrEmpty("Data")));}
    }catch(Exception e){result.items.clear();org.slf4j.LoggerFactory.getLogger("StoragesPlus").error("Cannot read placement observations {}",path,e);}return result;});}
    public static void observe(ContainerRecorder.Opening o,List<ItemStack> items){
        if(!o.synchronizedMenu||TrackedStorageStore.personal(o))return;
        var previous=recent.get(o);long now=System.currentTimeMillis();if(previous!=null&&previous.items==items&&now-previous.time<60000)return;recent.put(o,new Recent(items,now));
        for(var p:DataManager.getSchematicPlacementManager().getAllSchematicsPlacements()){
            if(!p.isEnabled())continue;
            State state=null;
            for(int n=0;n<o.adapter.halves().size();n++){
                BlockPos pos=o.adapter.halves().get(n);var expected=SchematicInventoryResolver.at(p,pos);
                if(expected==null||!SchematicInventoryResolver.compatible(expected.state(),o.states.get(n)))continue;
                if(state==null)state=state(scope(p));if(state.items.size()>=50000&&!state.items.containsKey(pos))continue;int size=o.adapter.halfSize();var old=state.items.get(pos);
                var data=InventoryData.encode(items.subList(n*size,(n+1)*size),o.world.registryAccess());
                if(old!=null&&old.state().equals(o.states.get(n).toString())&&old.blockEntityData().equals(data)&&System.currentTimeMillis()-old.observedAt()<60000)continue;
                state.items.put(pos,new ContainerSnapshot(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(o.states.get(n).getBlock()).toString(),o.states.get(n).toString(),size,System.currentTimeMillis(),net.minecraft.SharedConstants.getCurrentVersion().dataVersion().version(),data));state.dirty=true;
            }
        }
    }
    public record Result(BlockPos pos,String status,List<String> details) {}
    public static void blockChanged(BlockPos pos){var c=Minecraft.getInstance();if(c.level==null||!ClientChunks.loaded(c.level,pos))return;String world=SessionContext.serverId(c),dim=SessionContext.dimensionId(c);loaded.forEach((key,state)->{var old=state.items.get(pos);if(key.world.equals(world)&&key.dimension.equals(dim)&&old!=null&&!ContainerMenuAdapter.matchesSnapshotState(old.state(),c.level.getBlockState(pos))){state.items.remove(pos);state.dirty=true;}});}
    public static List<Result> results(SchematicPlacement p){
        var c=Minecraft.getInstance();var observations=state(scope(p)).items;var result=new ArrayList<Result>();var seen=new HashSet<BlockPos>();
        for(String region:p.getEnabledRelativeSubRegionPlacements().keySet()){
            var entities=p.getSchematic().getBlockEntityMapForRegion(region);if(entities==null)continue;
            for(var local:entities.keySet()){
                BlockPos pos=SchematicInventoryResolver.world(p,region,local);if(!seen.add(pos))continue;
                var expected=SchematicInventoryResolver.at(p,pos);if(expected==null)continue;
                String status="unknown";var details=new ArrayList<String>();var actual=observations.get(pos);
                if(expected.known()&&!expected.conflict()&&actual!=null&&actual.slots()==expected.items().size()&&actual.dataVersion()==net.minecraft.SharedConstants.getCurrentVersion().dataVersion().version()&&!actual.stale()&&ContainerMenuAdapter.matchesSnapshotState(actual.state(),expected.state()))try{
                    if(ClientChunks.loaded(c.level,pos)&&!SchematicInventoryResolver.compatible(expected.state(),c.level.getBlockState(pos)))status="block";
                    else{var items=InventoryData.decode(actual.blockEntityData(),actual.slots(),c.level.registryAccess());status="match";
                        for(int i=0;i<expected.items().size();i++){var e=expected.items().get(i);var a=items.get(i);if(ItemStack.matches(e,a))continue;status="different";String need=e.isEmpty()?net.minecraft.network.chat.Component.translatable("verify.empty").getString():e.getHoverName().getString()+" ×"+e.getCount();details.add((i+1)+": "+need);}
                    }
                }catch(RuntimeException ex){status="unknown";}
                result.add(new Result(pos,status,List.copyOf(details)));
            }
        }
        result.sort(Comparator.comparing((Result r)->r.status().equals("match")).thenComparingLong(r->r.pos().asLong()));return result;
    }
    public static void removed(SchematicPlacement p){var key=scope(p);loaded.remove(key);IO.submit(()->{try{Files.deleteIfExists(file(key));}catch(Exception e){org.slf4j.LoggerFactory.getLogger("StoragesPlus").error("Cannot delete placement observations",e);}});}
    public static void flush(){for(Scope key;(key=failed.poll())!=null;){var state=loaded.get(key);if(state!=null)state.dirty=true;}loaded.forEach((key,value)->{if(!value.dirty)return;var map=new HashMap<CacheKey,ContainerSnapshot>();value.items.forEach((pos,s)->map.put(new CacheKey(key.world,key.dimension,pos),s));var tag=PersistentInventoryStore.encode(map);value.dirty=false;IO.submit(()->{try{Path path=file(key);Files.createDirectories(path.getParent());Path tmp=path.resolveSibling(path.getFileName()+".tmp");NbtIo.writeCompressed(tag,tmp);PersistentInventoryStore.replace(tmp,path);}catch(Exception e){failed.add(key);org.slf4j.LoggerFactory.getLogger("StoragesPlus").error("Cannot save placement observations",e);}});});}
    public static void shutdown(){flush();try{IO.submit(()->{}).get(15,TimeUnit.SECONDS);}catch(Exception e){org.slf4j.LoggerFactory.getLogger("StoragesPlus").error("Cannot flush placement observations",e);}}
    private PlacementInventories(){}
}
