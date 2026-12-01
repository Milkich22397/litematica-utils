package dev.asaul.litematicainventories;

import dev.asaul.litematicainventories.mixin.*;
import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import java.util.*;

// Метаданные сохраняются вместе с записями о содержимом
public final class StorageGroups {
    public static final String ALL="*";
    private static final Map<String,LinkedHashMap<String,String>> groups=new LinkedHashMap<>();
    private static final Map<String,String> selections=new LinkedHashMap<>();
    private static final Map<String,Set<String>> bindings=new LinkedHashMap<>();
    private static final Map<MaterialListBase,String> schematicKeys=new WeakHashMap<>();
    private record Choice(String server,long revision,Set<String> selection){}
    private static final Map<MaterialListBase,Choice> choicesCache=new WeakHashMap<>();
    private static long revision;
    public static long revision(){TrackedStorageStore.load();return revision;}
    public static String server(){return SessionContext.serverId(Minecraft.getInstance());}
    public static Map<String,String> groups(String server){TrackedStorageStore.load();var map=groups.get(server);return map==null?Map.of():Collections.unmodifiableMap(map);}
    public static String name(String server,String id){return id.equals(ALL)?Component.translatable("storages.groups.all").getString():id.isEmpty()?Component.translatable("storages.groups.none").getString():groups(server).getOrDefault(id,Component.translatable("storages.groups.unknown").getString());}
    private static String clean(String name){String s=name.strip();return s.length()>64?s.substring(0,64):s;}
    public static String create(String server,String name){TrackedStorageStore.load();name=clean(name);if(name.isBlank())return null;var map=groups.computeIfAbsent(server,k->new LinkedHashMap<>());for(var existing:map.entrySet())if(existing.getValue().equalsIgnoreCase(name))return existing.getKey();if(map.size()>=256)return null;String id=UUID.randomUUID().toString();map.put(id,name);changed();return id;}
    public static void rename(String server,String id,String name){TrackedStorageStore.load();name=clean(name);if(name.isBlank()||!groups(server).containsKey(id))return;groups.get(server).put(id,name);changed();}
    public static void delete(String server,String id){
        TrackedStorageStore.load();if(!groups(server).containsKey(id))return;
        groups.get(server).remove(id);
        if(id.equals(selections.get(server)))selections.put(server,ALL);
        var it=bindings.entrySet().iterator();
        while(it.hasNext()){
            var entry=it.next();
            if(!entry.getKey().startsWith(server+"\n")||!entry.getValue().contains(id))continue;
            var remaining=new LinkedHashSet<>(entry.getValue());
            remaining.remove(id);
            if(remaining.isEmpty())it.remove();else entry.setValue(Collections.unmodifiableSet(remaining));
        }
        TrackedStorageStore.ungroup(server,id);changed();
    }
    private static boolean valid(String server,String selection){var map=groups.get(server);return selection.equals(ALL)||selection.isEmpty()||map!=null&&map.containsKey(selection);}
    public static void select(String server,String selection){TrackedStorageStore.load();if(!valid(server,selection))return;selections.put(server,selection);changed();}
    public static String schematicId(MaterialListBase list){
        if(list==null)return null;if(schematicKeys.containsKey(list))return schematicKeys.get(list);
        String id=fileId(schematicFor(list));if(id!=null)schematicKeys.put(list,id);return id;
    }
    public static LitematicaSchematic schematicFor(MaterialListBase list){
        return list instanceof MaterialListPlacementAccess p?p.storage$placement().getSchematic()
                :list instanceof MaterialListSchematicAccess s?s.storage$schematic():null;
    }
    public static String fileId(LitematicaSchematic schematic){
        return schematic==null||schematic.getFile()==null?null:schematic.getFile().toAbsolutePath().normalize().toString();
    }
    public static Set<String> boundGroups(String server,String file){
        TrackedStorageStore.load();return file==null?Set.of():bindings.getOrDefault(server+"\n"+file,Set.of());
    }
    public static boolean bound(String server,MaterialListBase list){return !boundGroups(server,schematicId(list)).isEmpty();}
    public static void bind(String server,MaterialListBase list,String selection){bindGroups(server,schematicId(list),Set.of(selection));}
    public static void bindGroups(String server,String file,Set<String> selection){
        if(file!=null)saveBindings(server,Map.of(file,selection));
    }
    static void saveBindings(String server,Map<String,Set<String>> changes){
        TrackedStorageStore.load();
        boolean dirty=false;
        for(var entry:changes.entrySet())dirty|=updateBinding(server,entry.getKey(),entry.getValue());
        if(dirty)changed();
    }
    private static boolean updateBinding(String server,String file,Set<String> selection){
        var filtered=new LinkedHashSet<String>();
        for(String id:selection)if(valid(server,id))filtered.add(id);
        Set<String> next=filtered.contains(ALL)?Set.of(ALL):Collections.unmodifiableSet(filtered);
        String key=server+"\n"+file;
        if(next.equals(bindings.getOrDefault(key,Set.of())))return false;
        if(next.isEmpty())bindings.remove(key);else bindings.put(key,next);
        return true;
    }
    public static void unbind(String server,MaterialListBase list){bindGroups(server,schematicId(list),Set.of());}
    public static String selection(MaterialListBase list){return selection(server(),list);}
    public static String selection(String server,MaterialListBase list){return selectedGroups(server,list).iterator().next();}
    public static Set<String> selectedGroups(String server,MaterialListBase list){
        TrackedStorageStore.load();var cached=choicesCache.get(list);
        if(cached!=null&&cached.revision()==revision&&cached.server().equals(server))return cached.selection();
        var binding=boundGroups(server,schematicId(list));
        var result=new LinkedHashSet<String>();
        for(String group:binding)if(valid(server,group))result.add(group);
        if(result.isEmpty()){
            String fallback=selections.getOrDefault(server,ALL);
            result.add(valid(server,fallback)?fallback:ALL);
        }
        Set<String> resolved=Collections.unmodifiableSet(result);
        choicesCache.put(list,new Choice(server,revision,resolved));return resolved;
    }
    public static List<String> choices(String server){var result=new ArrayList<String>();result.add(ALL);result.add("");result.addAll(groups(server).keySet());return result;}
    private static void changed(){revision++;TrackedStorageStore.organizationChanged();ResourceAccounting.groupsChanged();ResourceAccounting.tick(Minecraft.getInstance());}
    public static CompoundTag encode(){
        var root=new CompoundTag();var gs=new ListTag();groups.forEach((server,map)->map.forEach((id,name)->{var n=new CompoundTag();n.putString("World",server);n.putString("Id",id);n.putString("Name",name);gs.add(n);}));root.put("Groups",gs);
        var ss=new ListTag();selections.forEach((key,value)->{var n=new CompoundTag();n.putString("Key",key);n.putString("Value",value);ss.add(n);});root.put("Selections",ss);
        var bs=new ListTag();bindings.forEach((key,value)->{
            var n=new CompoundTag();n.putString("Key",key);n.putString("Value",value.iterator().next());
            if(value.size()>1){var ids=new ListTag();value.forEach(id->ids.add(StringTag.valueOf(id)));n.put("GroupIds",ids);}
            bs.add(n);
        });root.put("Bindings",bs);return root;
    }
    public static void restore(CompoundTag root){
        var gs=new LinkedHashMap<String,LinkedHashMap<String,String>>();var ss=new LinkedHashMap<String,String>();var bs=new LinkedHashMap<String,Set<String>>();
        for(var raw:root.getListOrEmpty("Groups"))if(raw instanceof CompoundTag n){String server=n.getStringOr("World",""),id=n.getStringOr("Id",""),name=clean(n.getStringOr("Name",""));if(server.isBlank()||id.isBlank()||id.equals(ALL)||name.isBlank())throw new IllegalArgumentException("Invalid storage group");var map=gs.computeIfAbsent(server,k->new LinkedHashMap<>());map.put(id,name);if(map.size()>256||gs.size()>10000)throw new IllegalArgumentException("Too many storage groups");}
        for(var raw:root.getListOrEmpty("Selections"))if(raw instanceof CompoundTag n)ss.put(n.getStringOr("Key",""),n.getStringOr("Value",ALL));
        for(var raw:root.getListOrEmpty("Bindings"))if(raw instanceof CompoundTag n){
            var ids=n.getListOrEmpty("GroupIds");
            if(ids.size()>257)throw new IllegalArgumentException("Too many groups in schematic binding");
            var set=new LinkedHashSet<String>();
            for(int i=0;i<ids.size();i++)ids.getString(i).ifPresent(set::add);
            if(set.isEmpty())set.add(n.getStringOr("Value",ALL));
            bs.put(n.getStringOr("Key",""),set.contains(ALL)?Set.of(ALL):Collections.unmodifiableSet(set));
        }
        if(ss.size()>10000||bs.size()>10000)throw new IllegalArgumentException("Too many group selections");groups.clear();groups.putAll(gs);selections.clear();selections.putAll(ss);bindings.clear();bindings.putAll(bs);schematicKeys.clear();choicesCache.clear();revision++;
    }
    private StorageGroups(){}
}
