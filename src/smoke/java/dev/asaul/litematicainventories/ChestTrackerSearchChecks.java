package dev.asaul.litematicainventories;

import java.util.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.*;
import fi.dy.masa.litematica.gui.widgets.WidgetMaterialListEntry;
import fi.dy.masa.litematica.materials.*;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.button.ButtonBase;
import fi.dy.masa.malilib.gui.widgets.*;
import dev.asaul.litematicainventories.mixin.ButtonLabelAccess;

/** Synthetic memories use only the generated integration world; the real external search/rendering runs. */
final class ChestTrackerSearchChecks {
    private static Object field(Object o,Class<?> type,String name)throws Exception{var f=type.getDeclaredField(name);f.setAccessible(true);return f.get(o);}
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static net.minecraft.client.input.MouseButtonEvent click(int x,int y){return new net.minecraft.client.input.MouseButtonEvent(x,y,new net.minecraft.client.input.MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT,0));}
    private static List<WidgetBase> children(Object widget)throws Exception{return (List<WidgetBase>)field(widget,WidgetContainer.class,"subWidgets");}
    private static ButtonBase rowSearch(WidgetMaterialListEntry widget)throws Exception{
        var buttons=children(widget).stream().filter(w->w instanceof ButtonBase).map(w->(ButtonBase)w).toList();
        var matches=buttons.stream().filter(b->((ButtonLabelAccess)b).storages$label().equals("Search")||((ButtonLabelAccess)b).storages$label().isEmpty()).toList();
        check(matches.size()==1,"exactly one resource search per native material row");
        var search=matches.getFirst();for(var b:buttons)if(b!=search)check(search.getX()+search.getWidth()<=b.getX()||search.getX()>=b.getX()+b.getWidth(),"search does not overlap native row buttons");return search;
    }
    static void run(Minecraft c,StorageMaterialScreen screen,List<String> log)throws Exception{
        var buttons=(List<ButtonBase>)field(screen,StorageMaterialScreen.class,"searchButtons");
        if(!FabricLoader.getInstance().isModLoaded("chesttracker")){
            check(!ChestTrackerSearch.available()&&buttons.isEmpty(),"optional controls absent without Chest Tracker");
            check(!ChestTrackerSearch.search(new ItemStack(Items.DIAMOND))&&c.gui.screen()==screen,"missing dependency does not close material screen");
            log.add("CHEST TRACKER SEARCH PASS: absent dependency, no optional controls or class-loading failure");return;
        }
        check(ChestTrackerSearch.available()&&!buttons.isEmpty(),"search API and visible material-row buttons available");
        var rows=(List<StorageMaterialList.Row>)field(screen,StorageMaterialScreen.class,"visible");var target=rows.getFirst().key().stack().copy();
        int table=(int)field(screen,StorageMaterialScreen.class,"tableY");
        for(var b:buttons)check(b.getX()>=0&&b.getX()+b.getWidth()<screen.width&&b.getY()>table,"storage row controls stay inside material table");
        screen.onMouseScrolled(40,table+30,0,-1);
        check(((List<?>)field(screen,StorageMaterialScreen.class,"searchButtons")).size()<=rows.size(),"scroll rebuilds bounded row controls");
        screen.onMouseScrolled(40,table+30,0,100);
        var access=Class.forName("red.jackf.chesttracker.api.memory.MemoryBankAccess");
        var bank=((Optional<?>)access.getMethod("getLoaded").invoke(access.getField("INSTANCE").get(null))).orElseThrow();
        var bankApi=Class.forName("red.jackf.chesttracker.api.memory.MemoryBank");var memory=Class.forName("red.jackf.chesttracker.api.memory.Memory");var builder=Class.forName("red.jackf.chesttracker.api.providers.MemoryBuilder");
        var dimension=c.level.dimension().identifier();var a=c.player.blockPosition().offset(20,0,20);var b=a.offset(1,0,0);var wrong=b.offset(1,0,0);var other=wrong.offset(1,0,0);var otherDimension=Identifier.withDefaultNamespace("the_nether");
        var add=bankApi.getMethod("addMemory",Identifier.class,BlockPos.class,memory);var remove=bankApi.getMethod("removeMemory",Identifier.class,BlockPos.class);
        var rendering=Class.forName("red.jackf.whereisit.client.render.Rendering");
        Object matched=builder.getMethod("build").invoke(builder.getMethod("create",List.class).invoke(null,List.of(target)));
        Object different=builder.getMethod("build").invoke(builder.getMethod("create",List.class).invoke(null,List.of(new ItemStack(Items.BEDROCK))));
        try{
            add.invoke(bank,dimension,a,matched); // Separate objects: Memory stores its populated position.
            add.invoke(bank,dimension,b,builder.getMethod("build").invoke(builder.getMethod("create",List.class).invoke(null,List.of(target.copy()))));
            add.invoke(bank,dimension,wrong,different);
            add.invoke(bank,otherDimension,other,builder.getMethod("build").invoke(builder.getMethod("create",List.class).invoke(null,List.of(target.copy()))));
            buttons=(List<ButtonBase>)field(screen,StorageMaterialScreen.class,"searchButtons");var search=buttons.getFirst();
            screen.onMouseClicked(click(search.getX()+4,search.getY()+4),false);
            check(c.gui.screen()==null,"real per-row click closes material menu after native search");
            var results=(Map<?,?>)rendering.getMethod("getResults").invoke(null);
            check(results.containsKey(a)&&results.containsKey(b)&&!results.containsKey(wrong)&&!results.containsKey(other),"native highlight contains both matching chests and excludes a different resource and dimension");
            // Exercise the normal Litematica material widget with Chest Tracker's native option both on and off.
            var config=Class.forName("red.jackf.chesttracker.impl.config.ChestTrackerConfig");var handler=config.getField("INSTANCE").get(null);var handlerApi=Class.forName("dev.isxander.yacl3.config.v2.api.ConfigClassHandler");var instance=handlerApi.getMethod("instance").invoke(handler);
            var compatibility=config.getField("compatibility").get(instance);var lite=compatibility.getClass().getField("litematica").get(compatibility);var option=lite.getClass().getField("materialListSearchButtons");boolean old=option.getBoolean(lite);
            try{
                for(boolean nativeEnabled:new boolean[]{false,true}){
                    option.setBoolean(lite,nativeEnabled);
                    var list=new MaterialListCustom("native search",Map.of(),java.nio.file.Path.of("ct-search-test.json"));var row=new MaterialListEntry(target,64,64,0,0);list.setMaterialListEntries(List.of(row));
                    var nativeRow=new WidgetMaterialListEntry(10,10,900,22,false,list,row,0,null);
                    // Injected setup occurs before rendering; use the same transformed handler with no drawing context.
                    var setup=Arrays.stream(nativeRow.getClass().getDeclaredMethods()).filter(m->m.getName().endsWith("storages$searchButton")).findFirst().orElseThrow();setup.setAccessible(true);
                    setup.invoke(nativeRow,null,0,0,false,new org.spongepowered.asm.mixin.injection.callback.CallbackInfo("render",false));
                    var nativeSearch=rowSearch(nativeRow);nativeRow.onMouseClicked(click(nativeSearch.getX()+3,nativeSearch.getY()+3),false);
                    check(((Map<?,?>)rendering.getMethod("getResults").invoke(null)).keySet().containsAll(List.of(a,b)),"native material row starts a single-item search with native option="+nativeEnabled);
                }
            }finally{option.setBoolean(lite,old);}
            log.add("CHEST TRACKER SEARCH PASS: actual single-resource buttons in both material lists; native control reuse and fallback, two matching containers highlighted, unrelated resource excluded, bounded scrolling controls");
        }finally{
            remove.invoke(bank,dimension,a);remove.invoke(bank,dimension,b);remove.invoke(bank,dimension,wrong);remove.invoke(bank,otherDimension,other);rendering.getMethod("clearResults").invoke(null);c.setScreenAndShow(screen);
        }
    }
}
