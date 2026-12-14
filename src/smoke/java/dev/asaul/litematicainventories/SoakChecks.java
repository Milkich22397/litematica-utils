package dev.asaul.litematicainventories;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.item.*;

final class SoakChecks {
    static boolean running;
    private static long start,transition;
    private static int cycles,ticks,updates;
    private static final String prefix="soak-"+UUID.randomUUID();
    private static java.util.concurrent.CompletableFuture<Void> reload;
    private static String namespace;
    private static boolean tracking;
    private static int stage;

    static boolean tick(Minecraft c,List<String> log)throws Exception{
        int duration=Integer.getInteger("storages.soak",0);
        if(duration<=0)return true;
        long now=System.nanoTime();
        if(!running){
            start=transition=now;running=true;
            namespace=StorageSettings.INSTANCE.namespace;
            tracking=StorageSettings.INSTANCE.resourceTracking;
            StorageSettings.INSTANCE.resourceTracking=true;
            System.out.println("SOAK PID "+ProcessHandle.current().pid());
        }
        long seconds=(now-start)/1000000000;
        if(now-transition>240_000_000_000L)throw new AssertionError("soak timeout "+stage);
        ticks++;
        if(stage==0 && ticks>25 && c.level==null){
            String line="SOAK seconds="+seconds+" cycles="+cycles+" updates="+updates+" heap="+java.lang.management.ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
            System.out.println(line);
            if(seconds>=duration){
                StorageSettings.INSTANCE.namespace=namespace;
                StorageSettings.INSTANCE.resourceTracking=tracking;
                log.add(line);return true;
            }
            String name=prefix+"-"+(cycles%2);
            StorageSettings.INSTANCE.namespace="soak"+(cycles%3);
            stage=1;ticks=0;
            if(cycles<2)c.createWorldOpenFlows().createFreshLevel(name,new LevelSettings(name,GameType.SURVIVAL,
                    new LevelSettings.DifficultySettings(net.minecraft.world.Difficulty.PEACEFUL,false,false),false,WorldDataConfiguration.DEFAULT),
                    new WorldOptions(12831L,false,false),net.minecraft.world.level.levelgen.presets.WorldPresets::createTestWorldDimensions,new TitleScreen());
            else c.createWorldOpenFlows().openWorld(name,()->{});
        }else if(stage==1){
            if(c.gui.screen() instanceof BackupConfirmScreen && ticks%10==0){
                var button=c.gui.screen().children().stream().filter(w->w instanceof net.minecraft.client.gui.components.Button)
                        .map(w->(net.minecraft.client.gui.components.Button)w).filter(b->b.getMessage().getString().equals(net.minecraft.network.chat.Component.translatable("selectWorld.backupJoinSkipButton").getString())).findFirst().orElseThrow();
                c.gui.screen().mouseClicked(LiveMenuChecks.click(button.getX()+4,button.getY()+4),false);
            }
            if(c.level!=null&&c.player!=null&&ticks>40&&c.level.hasChunkAt(c.player.blockPosition())){
                stage=2;ticks=0;
                if(cycles%5==0)reload=c.reloadResourcePacks();
            }
        }else if(stage==2){
            if(reload!=null){if(!reload.isDone()){ticks=0;return false;}reload.join();reload=null;}
            if(ticks%40==0){
                var server=SessionContext.serverId(c);
                var group=StorageGroups.create(server,"Cycle");
                var o=TrackedResourceChecks.chest(c,c.player.blockPosition().above(4),ticks/40);
                TrackedStorageStore.toggle(o);
                var key=TrackedStorageStore.key(o);
                ResourceAccounting.tick(c);
                TrackedStorageStore.edit(key,"Test",group);
                ResourceAccounting.tick(c);
                var stone=new ItemStack(Items.STONE);
                if(ResourceAccounting.stored(stone)!=ticks/40)throw new AssertionError("soak count");
                TrackedStorageStore.remove(key);
                ResourceAccounting.tick(c);
                if(ResourceAccounting.stored(stone)!=0)throw new AssertionError("soak removal");
                StorageGroups.delete(server,group);
                updates++;
                c.setScreenAndShow(ticks%80==0?null:new SettingsScreen(null));
            }
            if(ticks>=800){
                TrackedStorageStore.awaitWrites();
                if(!TrackedStorageStore.error.isEmpty())throw new AssertionError(TrackedStorageStore.error);
                TrackedResourceChecks.persistRestartProof();
                c.disconnect(new TitleScreen(),false);
                cycles++;ticks=0;stage=0;transition=now;
            }
        }
        return false;
    }
}
