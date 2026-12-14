package dev.asaul.litematicainventories;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import dev.asaul.litematicainventories.mixin.SchematicThumbnailAccess;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.RecipeBookCategories;
import net.minecraft.world.item.crafting.display.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.ChestType;
import fi.dy.masa.litematica.schematic.*;
import fi.dy.masa.litematica.schematic.placement.*;
import fi.dy.masa.litematica.selection.*;
import fi.dy.masa.litematica.util.FileType;
import fi.dy.masa.malilib.util.data.tag.CompoundData;
import fi.dy.masa.malilib.util.data.tag.converter.DataConverterNbt;
import java.nio.file.*;
import java.util.*;

public final class SmokeTests implements ClientModInitializer {
 private static int checks;
 private static boolean ran,worldStarted;
 private static java.util.concurrent.CompletableFuture<fi.dy.masa.litematica.schematic.SchematicMetadata> previewJob;
 private static Path previewFixture;
 private static long previewDeadline;
 private static int previewStage;
 private static fi.dy.masa.litematica.schematic.SchematicMetadata firstPreview;
 private static final SchematicCardPreloader previewPreloader=new SchematicCardPreloader();
 private static final List<String> log=new ArrayList<>();
 private static void check(boolean b,String message){checks++;if(!b)throw new AssertionError(message);}
 @Override public void onInitializeClient(){ClientTickEvents.END_CLIENT_TICK.register(c->{
  if(!worldStarted&&c.gui.screen() instanceof TitleScreen){worldStarted=true;c.createWorldOpenFlows().createFreshLevel("storage-preview-smoke-"+System.currentTimeMillis(),new net.minecraft.world.level.LevelSettings("Storage Preview integration",net.minecraft.world.level.GameType.SURVIVAL,new net.minecraft.world.level.LevelSettings.DifficultySettings(net.minecraft.world.Difficulty.PEACEFUL,false,false),false,net.minecraft.world.level.WorldDataConfiguration.DEFAULT),new net.minecraft.world.level.levelgen.WorldOptions(12831L,false,false),net.minecraft.world.level.levelgen.presets.WorldPresets::createTestWorldDimensions,new TitleScreen());}
  if(!ran&&c.level!=null&&c.player!=null&&c.level.getGameTime()>40){
   try {
    if (!checkAsyncPreview()) return;
    ran=true;run();
    RecoveryChecks.run(c);
    StoreFixChecks.run();
    CountsFixChecks.run();
    InventoryVerifierChecks.run(c,log);
    log.add("FIX PASS: D01-D05, F01, snapshot, batches, settings and verifier");PlacementPreviewChecks.run(c,log);TrackedResourceChecks.run(c,log);OptimizationChecks.run(c,log);StorageFeatureChecks.run(c,log);log.add("SMOKE PASS: "+checks+" assertions");LiveMenuChecks.start(c,log);
   } catch(Throwable e){ran=true;finish(c,e);}
  }
  else if(ran&&LiveMenuChecks.started){try{if((SoakChecks.running||LiveMenuChecks.tick(c))&&SoakChecks.tick(c,log))finish(c,null);}catch(Throwable e){finish(c,e);}}
 });}
 private static void checkCardBatch(Minecraft client, Path parent) throws Exception {
  if (net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("schematicpreview")) return;
  var batch = Files.createDirectory(parent.resolve("CardBatch"));
  var area = new AreaSelection();
  area.setExplicitOrigin(BlockPos.ZERO);
  area.addSubRegionBox(new Box(BlockPos.ZERO,new BlockPos(55,39,55),"batch"),false);
  var fixture = LitematicaSchematic.createEmptySchematic(area,"batch");
  fixture.getMetadata().setTotalVolume(56*40*56);
  fixture.getMetadata().setTotalBlocks(56*10*56);
  var blocks = fixture.getSubRegionContainer("batch");
  for(int y=0;y<40;y+=4) for(int z=0;z<56;z++) for(int x=0;x<56;x++)
   blocks.set(x,y,z,Blocks.STONE_BRICKS.defaultBlockState());
  check(fixture.writeToFile(batch,"Generated",true),"write batch fixture");
  var paths = new ArrayList<Path>();
  for(int i=0;i<20;i++) paths.add(Files.copy(
      i<8 ? batch.resolve("Generated.litematic") : parent.resolve("First.litematic"),
      batch.resolve(UUID.randomUUID()+".litematic")));
  var screen = new fi.dy.masa.litematica.gui.GuiSchematicLoad();
  client.setScreenAndShow(screen);
  try {
   var getList = fi.dy.masa.malilib.gui.GuiListBase.class.getDeclaredMethod("getListWidget");
   getList.setAccessible(true);
   var access = (dev.asaul.litematicainventories.mixin.SchematicThumbnailAccess)getList.invoke(screen);
   var queue = new SchematicCardQueue();
   for (String phase : List.of("cold","warm")) {
    queue.clear();
    long start = System.nanoTime();
    long[] saved = {0};
    client.managedBlock(() -> {
     for (var path : paths) queue.update(path,access);
     if (saved[0]==0 && paths.subList(8,20).stream().noneMatch(queue::loading))
      saved[0]=System.nanoTime()-start;
     return paths.stream().noneMatch(queue::loading) || System.nanoTime()-start>20_000_000_000L;
    });
    long all = System.nanoTime()-start;
    check(paths.stream().allMatch(access.storages$previews()::containsKey),"all 20 cards have a texture");
    check(paths.stream().noneMatch(queue::loading),"all 20 cards complete within the test deadline");
    log.add("CARD BATCH PASS "+phase+": saved="+saved[0]/1_000_000+" ms, all="+all/1_000_000+" ms");
   }
  } finally {
   client.setScreenAndShow(null);
   for (var path : paths) Files.deleteIfExists(path);
   Files.deleteIfExists(batch.resolve("Generated.litematic"));
   Files.deleteIfExists(batch);
  }
 }
 private static boolean checkAsyncPreview() throws Exception {
  if (previewFixture==null) {
   var area=new AreaSelection();
   area.setExplicitOrigin(BlockPos.ZERO);
   area.addSubRegionBox(new Box(BlockPos.ZERO,BlockPos.ZERO,"async"),false);
   var fixture=LitematicaSchematic.createEmptySchematic(area,"async");
   fixture.getMetadata().setTotalVolume(1);
   fixture.getSubRegionContainer("async").set(0,0,0,Blocks.SHULKER_BOX.defaultBlockState());
   var directory=Files.createTempDirectory(Path.of(".").toAbsolutePath(),"async-preview-");
   previewFixture=directory.resolve("smoke.litematic");
   var olderData=DataConverterNbt.toVanillaCompound(fixture.writeToData());
   olderData.putInt("MinecraftDataVersion",4440);
   NbtIo.writeCompressed(olderData,previewFixture);
   previewDeadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
  }
  if (previewJob==null) {
   previewPreloader.warm(previewFixture.getParent(),null);
   var field=SchematicCardPreloader.class.getDeclaredField("loading");
   field.setAccessible(true);
   @SuppressWarnings("unchecked")
   var warmJob=(java.util.concurrent.CompletableFuture<SchematicMetadata>)field.get(previewPreloader);
   check(warmJob!=null || System.nanoTime()<previewDeadline,"background discovery finds the schematic without opening a browser");
   if (warmJob==null) return false;
   previewJob=warmJob;
   check(SchematicCardPreview.request(previewFixture)==warmJob || warmJob.isDone(),"the browser shares the in-flight thumbnail");
  }
  if (!previewJob.isDone() && System.nanoTime()<previewDeadline) return false;
  boolean finished=true;
  try {
   var metadata=previewJob.getNow(null);
   check(metadata!=null&&Arrays.stream(metadata.getPreviewImagePixelData()).anyMatch(pixel->pixel!=0),
       "thumbnail worker renders a single shulker box saved with an older Minecraft data version");
   if (previewStage==0) {
    firstPreview=metadata;
    var orbit=SchematicCardPreview.requestOrbit(previewFixture,1,128);
    Minecraft.getInstance().managedBlock(orbit.completeOnTimeout(null,15,java.util.concurrent.TimeUnit.SECONDS)::isDone);
    check(orbit.getNow(null)!=null && Arrays.stream(orbit.getNow(null).pixels()).anyMatch(pixel->pixel!=0),
        "side panel renders a single shulker box");
    if (!net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("schematicpreview")) {
     try (var entries=Files.list(StorageSettings.DIRECTORY.resolve("preview-cache"))) {
      check(entries.anyMatch(path->path.getFileName().toString().endsWith(".bin")),"generated thumbnail is saved with built-in packs");
     }
    }
   } else if (previewStage==1) {
    check(metadata==firstPreview,"reopening reuses the generated thumbnail");
    var modified=Files.getLastModifiedTime(previewFixture);
    Files.setLastModifiedTime(previewFixture,java.nio.file.attribute.FileTime.fromMillis(modified.toMillis()+10000));
   } else {
    check(metadata!=firstPreview,"modified file invalidates thumbnail cache");
    log.add("ASYNC PREVIEW PASS: reads older schematics before opening a browser, shares jobs, reuses cached pixels and refreshes changed files");
    return true;
   }
   previewJob=SchematicCardPreview.request(previewFixture);
   check(previewJob!=null,"thumbnail worker accepted cache verification");
   previewDeadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
   previewStage++;
   finished=false;
   return false;
  } finally {
   if(finished) {
    Files.deleteIfExists(previewFixture);
    Files.deleteIfExists(previewFixture.getParent());
   }
  }
 }
 static void checkFullPreviewFrame(Minecraft client,ExpandedSchematicScreen preview,
                                           net.minecraft.client.gui.GuiGraphicsExtractor graphics) throws Exception {
  preview.extractRenderState(graphics,0,0,0);
  if (GpuSchematicPreview.supported()) {
   var field=ExpandedSchematicScreen.class.getDeclaredField("gpu");field.setAccessible(true);
   var gpu=(GpuSchematicPreview)field.get(preview);
   if (!gpu.hasRendered()) {
    var building=GpuSchematicPreview.class.getDeclaredField("building");building.setAccessible(true);
    var mesh=(java.util.concurrent.CompletableFuture<?>)building.get(gpu);
    check(mesh!=null,"fullscreen preview schedules GPU geometry");
    client.managedBlock(mesh.completeOnTimeout(null,15,java.util.concurrent.TimeUnit.SECONDS)::isDone);
    preview.extractRenderState(graphics,0,0,0);
   }
   check(gpu.hasRendered(),"fullscreen preview renders on GPU");
   var fieldTarget=GpuSchematicPreview.class.getDeclaredField("target");fieldTarget.setAccessible(true);
   var target=(com.mojang.blaze3d.pipeline.RenderTarget)fieldTarget.get(gpu);
   var visible=new java.util.concurrent.CompletableFuture<Boolean>();
   net.minecraft.client.Screenshot.takeScreenshot(target,image->{
    try (image) {
     int background=image.getPixel(0,0), different=0;
     for (int y=0;y<image.getHeight();y+=4) for (int x=0;x<image.getWidth();x+=4) {
      if (image.getPixel(x,y)!=background) different++;
     }
     visible.complete(different>20);
    } catch (RuntimeException failure) { visible.completeExceptionally(failure); }
   });
   var renderSystem=com.mojang.blaze3d.systems.RenderSystem.class;
   var device=renderSystem.getMethod("getDevice").invoke(null);
   var encoder=Class.forName("com.mojang.renderpearl.api.device.GpuDevice").getMethod("createCommandEncoder").invoke(device);
   Class.forName("com.mojang.renderpearl.api.commands.CommandEncoder").getMethod("submit").invoke(encoder);
   long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
   client.managedBlock(()->{
    com.mojang.blaze3d.systems.RenderSystem.executePendingTasks();
    return visible.isDone()||System.nanoTime()>=deadline;
   });
   check(visible.isDone(),"GPU framebuffer readback completes");
   check(Boolean.TRUE.equals(visible.getNow(false)),"GPU framebuffer contains visible geometry");
  } else {
   var frameField=ExpandedSchematicScreen.class.getDeclaredField("frame");frameField.setAccessible(true);
   var frame=(java.util.concurrent.CompletableFuture<?>)frameField.get(preview);
   if (frame!=null) {
    client.managedBlock(frame.completeOnTimeout(null,15,java.util.concurrent.TimeUnit.SECONDS)::isDone);
    check(frame.getNow(null) instanceof int[] pixels && Arrays.stream(pixels).anyMatch(pixel->pixel!=0),
        "fullscreen software preview produces geometry");
    preview.extractRenderState(graphics,0,0,0);
   }
   var texture=ExpandedSchematicScreen.class.getDeclaredField("texture");texture.setAccessible(true);
   check(texture.get(preview)!=null,"fullscreen software preview uploads texture");
  }
 }

 private static void checkRawMaterials(Minecraft client) throws Exception {
  var book=client.player.getRecipeBook();
  var repeaterId=new RecipeDisplayId(1_000_000);
  var torchId=new RecipeDisplayId(1_000_001);
  var station=new SlotDisplay.ItemSlotDisplay(Items.CRAFTING_TABLE);
  var dust=new SlotDisplay.ItemSlotDisplay(Items.REDSTONE);
  var torch=new SlotDisplay.ItemSlotDisplay(Items.REDSTONE_TORCH);
  for (var entry : List.of(
      new RecipeDisplayEntry(repeaterId,new ShapelessCraftingRecipeDisplay(List.of(dust,torch,torch),
          new SlotDisplay.ItemSlotDisplay(Items.REPEATER),station),OptionalInt.empty(),RecipeBookCategories.CRAFTING_REDSTONE,Optional.empty()),
      new RecipeDisplayEntry(torchId,new ShapelessCraftingRecipeDisplay(List.of(dust),torch,station),
          OptionalInt.empty(),RecipeBookCategories.CRAFTING_REDSTONE,Optional.empty()))) book.add(entry);
  book.rebuildCollections();
  try {
   var list=new fi.dy.masa.litematica.materials.MaterialListCustom("raw fixture",Map.of(),Path.of("raw-fixture.json"));
   var ignored=new fi.dy.masa.litematica.materials.MaterialListEntry(new ItemStack(Items.REDSTONE),64,64,0,0);
   list.setMaterialListEntries(List.of(new fi.dy.masa.litematica.materials.MaterialListEntry(new ItemStack(Items.REPEATER),4,4,0,0),ignored));
   list.ignoreEntry(ignored);
   var screen=new RawMaterialsScreen(null,list);
   client.setScreenAndShow(screen);
   var totalsField=RawMaterialsScreen.class.getDeclaredField("totals");
   totalsField.setAccessible(true);
   var totals=(Map<?,?>)totalsField.get(screen);
   var dustKey=new InventoryComparator.Key(new ItemStack(Items.REDSTONE));
   var torchKey=new InventoryComparator.Key(new ItemStack(Items.REDSTONE_TORCH));
   check(((RawMaterialsScreen.Part)totals.get(dustKey)).count()==12,"recipe tree includes direct and indirect redstone");
   var graphics=new fi.dy.masa.malilib.render.GuiContext(client,
       new net.minecraft.client.renderer.state.gui.GuiRenderState(),0,0);
   screen.drawContents(graphics,0,0,0);
   int left=com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT;
   int right=com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_RIGHT;
   check(screen.onMouseClicked(rawClick(15,28,left),false),"raw table opens recipe graph");
   var graphField=RawMaterialsScreen.class.getDeclaredField("graph");
   graphField.setAccessible(true);
   var graph=(RecipeGraph)graphField.get(screen);
   long layouts=graph.rebuildCount();
   ResourceAccounting.groupsChanged();screen.tick();
   check(layouts>0&&graph.rebuildCount()==layouts,"coverage reused graph");
   for(int width:new int[]{1,20,37,48,120})for(String value:List.of("123456789",Long.toString(Long.MAX_VALUE),"1")){
    String fitted=StorageMaterialScreen.fitNumber(client.font,value,width);
    check(client.font.width(fitted)<=width,"number column overflow");
   }
   var top=RawMaterialsScreen.class.getDeclaredField("contentY");
   top.setAccessible(true);
   int canvasTop=top.getInt(screen);
   int torchX=-1,torchY=-1;
   for(int y=canvasTop;y<screen.height-32&&torchX<0;y+=4) {
    for(int x=12;x<screen.width-12;x+=4) {
     var branch=graph.branchAt(x-12,y-canvasTop);
     if(branch!=null&&branch.part().item().is(Items.REDSTONE_TORCH)) { torchX=x;torchY=y;break; }
    }
   }
   check(torchX>=0,"recipe graph places an interactive torch card inside the viewport");
   screen.drawContents(graphics,torchX,torchY,0);
   check(screen.onMouseClicked(rawClick(torchX,torchY,right),false),"right-click folds the torch recipe");
   check(((RawMaterialsScreen.Part)totals.get(dustKey)).count()==4
       &&((RawMaterialsScreen.Part)totals.get(torchKey)).count()==8,"folding removes only that branch's redstone");
   var expand=rawClick(torchX,torchY,left);
   check(screen.onMouseClicked(expand,false)&&screen.onMouseReleased(expand),"left-click expands the torch recipe");
   check(((RawMaterialsScreen.Part)totals.get(dustKey)).count()==12&&!totals.containsKey(torchKey),
       "expanding restores the branch's ingredients");
   check(screen.onMouseScrolled(torchX,torchY,0,1),"recipe graph handles wheel zoom");
   check(screen.onMouseClicked(expand,false)&&screen.onMouseDragged(expand,30,15)&&screen.onMouseReleased(expand),
       "drag pans without toggling the branch");
   check(((RawMaterialsScreen.Part)totals.get(dustKey)).count()==12,"pan preserves recipe totals");
   log.add("RAW MATERIALS PASS: table render, recipe graph, fold/expand totals, pan and zoom");
   checkRecipeGraphCrossings(client.font);
  } finally {
   book.remove(repeaterId);
   book.remove(torchId);
   book.rebuildCollections();
   client.setScreenAndShow(null);
  }
 }
 private static void checkRecipeGraphCrossings(net.minecraft.client.gui.Font font) throws Exception {
  var a=new RawMaterialsScreen.Part(new ItemStack(Items.REDSTONE),1);
  var b=new RawMaterialsScreen.Part(new ItemStack(Items.STICK),1);
  var c=new RawMaterialsScreen.Part(new ItemStack(Items.IRON_INGOT),1);
  var first=new RawMaterialsScreen.Node(new RawMaterialsScreen.Part(new ItemStack(Items.REPEATER),1),
      List.of(new RawMaterialsScreen.Node(a,List.of()),new RawMaterialsScreen.Node(b,List.of())));
  var second=new RawMaterialsScreen.Node(new RawMaterialsScreen.Part(new ItemStack(Items.COMPARATOR),1),
      List.of(new RawMaterialsScreen.Node(c,List.of()),new RawMaterialsScreen.Node(a,List.of())));
  var graph=new RecipeGraph();
  graph.rebuild(List.of(first,second),Set.of(),Map.of(
      new InventoryComparator.Key(a.item()),a.plus(a),
      new InventoryComparator.Key(b.item()),b,
      new InventoryComparator.Key(c.item()),c),Map.of(),false,400,240,font);
  var links=RecipeGraph.class.getDeclaredField("links");
  links.setAccessible(true);
  var visibleLinks=(List<?>)links.get(graph);
  var crossings=RecipeGraph.class.getDeclaredMethod("countCrossings",List.class);
  crossings.setAccessible(true);
  check(visibleLinks.size()==4&&(int)crossings.invoke(graph,visibleLinks)==0,
      "recipe graph reorders the shared ingredient to remove a crossing");
  log.add("RECIPE LAYOUT PASS: shared ingredient and four links without crossings");
 }
 private static void checkBreadcrumbs(Minecraft client,fi.dy.masa.litematica.gui.widgets.WidgetSchematicBrowser browser) throws Exception {
  browser.switchToRootDirectory();
  var root=browser.getCurrentDirectory().toAbsolutePath().normalize();
  check(root.startsWith(Path.of(".").toAbsolutePath().normalize()),"breadcrumb fixture stays in the test client");
  var parent=Files.createTempDirectory(root,"path-");
  var child=Files.createDirectory(parent.resolve("child"));
  var navigation=fi.dy.masa.malilib.gui.widgets.WidgetFileBrowserBase.class.getDeclaredField("directoryNavigationWidget");
  navigation.setAccessible(true);
  var opener=fi.dy.masa.malilib.gui.widgets.WidgetDirectoryNavigation.class.getDeclaredField("iconOpenDir");
  opener.setAccessible(true);
  try {
   browser.switchToDirectory(child);
   for (var target : List.of(parent,root)) {
    var widget=(fi.dy.masa.malilib.gui.widgets.WidgetDirectoryNavigation)navigation.get(browser);
    var icon=(fi.dy.masa.malilib.gui.widgets.WidgetIcon)opener.get(widget);
    int x=icon.getX()+icon.getWidth()+25;
    if (target.equals(parent)) x+=client.font.width(root.getFileName()+" / ");
    int y=widget.getY()+5;
    var graphics=new fi.dy.masa.malilib.render.GuiContext(client,
            new net.minecraft.client.renderer.state.gui.GuiRenderState(),x,y);
    widget.render(graphics,x,y,false);
    widget.onMouseClicked(rawClick(x,y,com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT),false);
    check(browser.getCurrentDirectory().equals(target),"clicking a folder name navigates to it");
   }
  } finally {
   browser.switchToRootDirectory();
   Files.deleteIfExists(child);
   Files.deleteIfExists(parent);
  }
 }

 private static void clickSchematicView(fi.dy.masa.litematica.gui.widgets.WidgetSchematicBrowser browser) throws Exception {
  var field=fi.dy.masa.malilib.gui.widgets.WidgetFileBrowserBase.class.getDeclaredField("directoryNavigationWidget");
  field.setAccessible(true);
  var navigation=(fi.dy.masa.malilib.gui.widgets.WidgetDirectoryNavigation)field.get(browser);
  var opener=fi.dy.masa.malilib.gui.widgets.WidgetDirectoryNavigation.class.getDeclaredField("iconOpenDir");
  opener.setAccessible(true);
  var icon=(fi.dy.masa.malilib.gui.widgets.WidgetIcon)opener.get(navigation);
  boolean style=StorageSettings.INSTANCE.tileInterface;
  check(browser.onMouseClicked(rawClick(icon.getX()+icon.getWidth()+8,navigation.getY()+5,
          com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT),false),"browser handles the view toggle");
  check(StorageSettings.INSTANCE.tileInterface==style,"view toggle keeps the current interface style");
 }

 private static net.minecraft.client.input.MouseButtonEvent rawClick(int x,int y,int button) {
  return new net.minecraft.client.input.MouseButtonEvent(x,y,new net.minecraft.client.input.MouseButtonInfo(button,0));
 }
 private static void finish(Minecraft c,Throwable error){
  LiveMenuChecks.started=false;if(error!=null){error.printStackTrace();log.add("SMOKE FAIL: "+error);}
  try{Files.write(Path.of("smoke-result.txt"),log);}catch(Exception e){throw new RuntimeException(e);}c.stop();
 }
 private static void checkCornerButtons(fi.dy.masa.litematica.gui.GuiMainMenu menu, boolean classic) throws Exception {
  var buttons=((dev.asaul.litematicainventories.mixin.GuiBaseButtonsAccess)menu).storage$buttons();
  for(int y : new int[]{5,menu.getScreenHeight()-26}) {
   var button=buttons.stream().filter(b->b.getY()==y).findFirst().orElseThrow();
   checkTileButton(button,!classic);
  }
 }
 static void checkTileButton(fi.dy.masa.malilib.gui.button.ButtonBase button,boolean tiles) throws Exception {
  var visible=fi.dy.masa.malilib.gui.button.ButtonBase.class.getDeclaredField("visible");
  visible.setAccessible(true);
  if (!visible.getBoolean(button)) return;
  var state=new net.minecraft.client.renderer.state.gui.GuiRenderState();
  var graphics=new fi.dy.masa.malilib.render.GuiContext(Minecraft.getInstance(),state,0,0);
  button.render(graphics,-1,-1,false);
  var flat=new java.util.concurrent.atomic.AtomicBoolean();
  int background=InterfaceTheme.buttonBackground(false), disabled=InterfaceTheme.tone(0xA0131313);
  state.forEachElement(element -> {
   if (element instanceof net.minecraft.client.renderer.state.gui.ColoredRectangleRenderState r
       && Math.min(r.x0(),r.x1())==button.getX() && Math.min(r.y0(),r.y1())==button.getY()
       && (r.col1()==background || r.col1()==disabled)) flat.set(true);
  },net.minecraft.client.renderer.state.gui.GuiRenderState.TraverseRange.ALL);
  check(flat.get()==tiles,"MaLiLib button follows the selected style: "+button.getClass().getSimpleName());
 }
 private static void checkLitematicaButtonThemes(Minecraft client) throws Exception {
  var region=new AreaSelection();
  region.setName("theme");
  region.addSubRegionBox(new Box(BlockPos.ZERO,BlockPos.ZERO,"theme"),false);
  region.setSelectedSubRegionBox("theme");
  for (var screen : List.of(new fi.dy.masa.litematica.gui.GuiSchematicPlacementsList(),
          new fi.dy.masa.litematica.gui.GuiSchematicLoadedList(),new fi.dy.masa.litematica.gui.GuiConfigs(),
          new fi.dy.masa.litematica.gui.GuiAreaSelectionEditorSimple(region),new fi.dy.masa.litematica.gui.GuiAreaSelectionManager(),
          new fi.dy.masa.litematica.gui.GuiSchematicManager(),new fi.dy.masa.litematica.gui.GuiSchematicLoad())) {
   client.setScreenAndShow(screen);
   var buttons=((dev.asaul.litematicainventories.mixin.GuiBaseButtonsAccess)screen).storage$buttons();
   check(!buttons.isEmpty(),"screen exposes native controls: "+screen.getClass().getSimpleName());
   for (boolean tiles : new boolean[]{false,true}) {
    StorageSettings.INSTANCE.tileInterface=tiles;
    var graphics=new fi.dy.masa.malilib.render.GuiContext(client,
            new net.minecraft.client.renderer.state.gui.GuiRenderState(),0,0).getGuiGraphics();
    screen.extractRenderState(graphics,0,0,0);
    for (var button : buttons) {
     if (button instanceof fi.dy.masa.malilib.gui.button.ButtonGeneric) checkTileButton(button,tiles);
    }
   }
  }
  client.setScreenAndShow(null);
  check(!InterfaceTheme.usesTileButtons(),"Litematica theme stays scoped to its screens");
  log.add("LITEMATICA BUTTON THEME PASS: placement lists, loaded files, settings, region editors and schematic browsers");
 }
 private static void checkDashboardShortcut(Minecraft client,fi.dy.masa.litematica.gui.GuiMainMenu menu,boolean done) throws Exception {
  var buttons=((dev.asaul.litematicainventories.mixin.GuiBaseButtonsAccess)menu).storage$buttons();
  var shortcuts=buttons.stream().filter(button->((dev.asaul.litematicainventories.mixin.ButtonLabelAccess)button)
      .storages$label().equals("Litematica Utils")).toList();
  check(shortcuts.size()==1,"main menu has one Litematica Utils button");
  var shortcut=shortcuts.getFirst();
  var icon=fi.dy.masa.malilib.gui.button.ButtonGeneric.class.getDeclaredField("icon");
  icon.setAccessible(true);
  check(icon.get(shortcut)==DashboardMenuIcon.INSTANCE,"dashboard shortcut uses the transparent logo");
  var graphics=new fi.dy.masa.malilib.render.GuiContext(client,new net.minecraft.client.renderer.state.gui.GuiRenderState(),0,0);
  shortcut.render(graphics,shortcut.getX()+2,shortcut.getY()+2,false);
  int left=com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT;
  menu.onMouseClicked(rawClick(shortcut.getX()+2,shortcut.getY()+2,left),false);
  check(client.gui.screen() instanceof SettingsScreen,"Litematica Utils button opens the storage dashboard");
  var dashboard=(SettingsScreen)client.gui.screen();
  if(done) {
   String label=Component.translatable("litematicainventories.done").getString();
   var control=((dev.asaul.litematicainventories.mixin.GuiBaseButtonsAccess)(Object)dashboard).storage$buttons().stream()
       .filter(b->((dev.asaul.litematicainventories.mixin.ButtonLabelAccess)b).storages$label().equals(label)).findFirst().orElseThrow();
   dashboard.onMouseClicked(rawClick(control.getX()+2,control.getY()+2,left),false);
  } else dashboard.onClose();
  check(client.gui.screen()==menu,"closing the dashboard returns to the original main menu");
 }
  private static void run() throws Exception {
  StorageUiChecks.checkInterfaceTheme(Minecraft.getInstance(),log);
  var client=Minecraft.getInstance();
  boolean oldLayout=StorageSettings.INSTANCE.tileInterface;
  var oldSchematicTiles=StorageSettings.INSTANCE.schematicTiles;
  try {
   var menu=new fi.dy.masa.litematica.gui.GuiMainMenu();
   var buttons=(dev.asaul.litematicainventories.mixin.GuiBaseButtonsAccess)menu;
   StorageSettings.INSTANCE.tileInterface=false;
   client.setScreenAndShow(menu);
   checkCornerButtons(menu,true);
   checkDashboardShortcut(client,menu,true);
   int count=buttons.storage$buttons().size();
   StorageSettings.INSTANCE.tileInterface=true;
   menu.initGui();
   check(buttons.storage$buttons().size()==count,"tile layout retains all native menu actions");
   check(buttons.storage$buttons().stream().anyMatch(b->b.getHeight()>20),"tile layout enlarges navigation controls");
   checkCornerButtons(menu,false);
   checkDashboardShortcut(client,menu,false);
   checkLitematicaButtonThemes(client);
   client.setScreenAndShow(menu);
   StorageSettings.INSTANCE.tileInterface=false;
   menu.initGui();
   checkCornerButtons(menu,true);
   StorageSettings.INSTANCE.tileInterface=true;
   menu.initGui();
   var temporary = Files.createTempDirectory(Path.of(".").toAbsolutePath(), "grid-smoke-");
   try {
    Files.createDirectory(temporary.resolve("Folder"));
        var fixtureArea = new AreaSelection();
    fixtureArea.setExplicitOrigin(BlockPos.ZERO);
    fixtureArea.addSubRegionBox(new Box(BlockPos.ZERO,BlockPos.ZERO,"grid"),false);
    var fixture = LitematicaSchematic.createEmptySchematic(fixtureArea,"grid");
    int[] pixels = new int[32*32];
    Arrays.fill(pixels,0xFF438FC7);
    fixture.getMetadata().setTotalVolume(1);
    fixture.getMetadata().setTimeCreated(1_700_000_000_000L);
    fixture.getMetadata().setAuthor("Preview fixture author");
    fixture.getSubRegionContainer("grid").set(0,0,0,Blocks.STONE.defaultBlockState());
    fixture.getMetadata().setPreviewImagePixelData(pixels);
    check(fixture.writeToFile(temporary,"First",true),"write first preview fixture");
    fixture.getMetadata().setPreviewImagePixelData(null);
    fixture.getSubRegionContainer("grid").set(0,0,0,Blocks.OAK_STAIRS.defaultBlockState());
    check(fixture.writeToFile(temporary,"Second",true),"write second preview fixture");
    checkCardBatch(client,temporary);
    var largeArea = new AreaSelection();
    largeArea.setExplicitOrigin(BlockPos.ZERO);
    largeArea.addSubRegionBox(new Box(BlockPos.ZERO,new BlockPos(131,34,162),"large"),false);
    var large = LitematicaSchematic.createEmptySchematic(largeArea,"large");
    int largeVolume = 132*35*163;
    large.getMetadata().setTotalVolume(largeVolume);
    large.getMetadata().setTotalBlocks(largeVolume);
    var sparse = LitematicaSchematic.createEmptySchematic(largeArea,"sparse");
    sparse.getMetadata().setTotalVolume(largeVolume);
    sparse.getMetadata().setTotalBlocks(1);
    sparse.getSubRegionContainer("large").set(0,0,0,Blocks.STONE.defaultBlockState());
    var largeBlocks=large.getSubRegionContainer("large");
    for(int x=0;x<132;x++) for(int y=0;y<35;y++) for(int z=0;z<163;z++)
        largeBlocks.set(x,y,z,Blocks.STONE_BRICKS.defaultBlockState());
    var largeFolder = temporary.resolve("Folder");
    check(sparse.writeToFile(largeFolder,"Sparse",true),"write a sparse schematic with a large bounding volume");
    large.getMetadata().setPreviewImagePixelData(pixels);
    check(large.writeToFile(largeFolder,"Large",true),"write schematic above old thumbnail volume limit");
    var largePath=largeFolder.resolve("Large.litematic");
    var limitedCard=SchematicCardPreview.request(largePath);
    var smallCard=SchematicCardPreview.request(temporary.resolve("Second.litematic"));
    var sparseCard=SchematicCardPreview.request(largeFolder.resolve("Sparse.litematic"));
    var largeOrbit=SchematicCardPreview.requestOrbit(largePath,largeVolume,192);
    check(limitedCard!=null&&smallCard!=null,"card loader accepts multiple visible schematics");
    var ready=java.util.concurrent.CompletableFuture.allOf(limitedCard,smallCard,sparseCard,largeOrbit);
    client.managedBlock(ready.completeOnTimeout(null,20,java.util.concurrent.TimeUnit.SECONDS)::isDone);
    var oversized=limitedCard.getNow(null);
    check(oversized!=null&&SchematicCardPreview.tooLarge(oversized)&&oversized.getPreviewImagePixelData()==null,
        "an oversized card receives the size warning even with a saved preview");
    check(smallCard.getNow(null)!=null,"small card still generates while large preview is prepared");
    var sparseThumbnail=sparseCard.getNow(null);
    check(sparseThumbnail!=null && sparseThumbnail.getPreviewImagePixelData()!=null,
        "a sparse schematic still gets a thumbnail above the old bounding-volume cap");
    check(largeOrbit.getNow(null)!=null&&Arrays.stream(largeOrbit.getNow(null).pixels()).anyMatch(pixel->pixel!=0),
        "side preview still renders a schematic above the card volume cap");
    var thumbnail = SchematicCardPreview.generate(temporary.resolve("Second.litematic"),1);
    check(thumbnail != null && Arrays.stream(thumbnail).anyMatch(pixel -> pixel != 0),"generate preview from stored blocks without embedded image");
    check(Arrays.equals(thumbnail,smallCard.getNow(null).getPreviewImagePixelData()),
        "fixed-angle card drops only faces that the full renderer would hide");
    var cacheKey=java.util.UUID.randomUUID();
    var writeThumbnail=SchematicCardPreview.class.getDeclaredMethod("writeThumbnail",java.util.UUID.class,int[].class);
    var readThumbnail=SchematicCardPreview.class.getDeclaredMethod("readThumbnail",java.util.UUID.class);
    var thumbnailPath=SchematicCardPreview.class.getDeclaredMethod("thumbnailPath",java.util.UUID.class);
    writeThumbnail.setAccessible(true); readThumbnail.setAccessible(true); thumbnailPath.setAccessible(true);
    try {
     writeThumbnail.invoke(null,cacheKey,thumbnail);
     check(Arrays.equals(thumbnail,(int[])readThumbnail.invoke(null,cacheKey)),"thumbnail survives round trip through disk cache");
     var sameSlot=new java.util.UUID(cacheKey.getMostSignificantBits()^512L,cacheKey.getLeastSignificantBits());
     check(readThumbnail.invoke(null,sameSlot)==null,"disk slot rejects a different thumbnail key");
    } finally {
     Files.deleteIfExists((Path)thumbnailPath.invoke(null,cacheKey));
    }
    var orbit=OrbitSchematicModel.load(temporary.resolve("Second.litematic"),1);
    check(orbit!=null,"load orbit geometry from schematic without embedded image");
    var firstFrame=orbit.render(128,0.55,0.42,1);
    var worker=new OrbitSchematicModel.BrowserRenderer();
    for(boolean smooth:new boolean[]{false,true,false}){
     var expected=smooth?orbit.renderSmooth(128,0.55,0.42,1):firstFrame;
     var rendered=worker.submit(orbit,128,0.55,0.42,1,smooth).get(10,java.util.concurrent.TimeUnit.SECONDS);
     check(Arrays.equals(expected,rendered),"async orbit output and reused depth buffer");
    }
    check(Arrays.stream(firstFrame).filter(pixel -> pixel!=0).distinct().count()>6,"baked oak stair surface has textured pixels, not flat faces");
    var cube=OrbitSchematicModel.load(temporary.resolve("First.litematic"),1).render(128,0.55,0.42,1);
    check(Arrays.stream(firstFrame).filter(pixel -> pixel!=0).count()<Arrays.stream(cube).filter(pixel -> pixel!=0).count(),
        "stair mesh has a smaller silhouette than a full cube");
    check(!Arrays.equals(firstFrame,orbit.render(128,1.9,0.42,1)),"camera yaw changes voxel frame");
    var getList = fi.dy.masa.malilib.gui.GuiListBase.class.getDeclaredMethod("getListWidget");
    getList.setAccessible(true);
    var getRows = fi.dy.masa.malilib.gui.widgets.WidgetListBase.class.getDeclaredField("listWidgets");
    getRows.setAccessible(true);
    StorageSettings.INSTANCE.schematicTiles=false;
    for (var browserScreen : List.of(new fi.dy.masa.litematica.gui.GuiSchematicLoad(),
                                    new fi.dy.masa.litematica.gui.GuiSchematicManager())) {
     client.setScreenAndShow(browserScreen);
     var browser = (fi.dy.masa.litematica.gui.widgets.WidgetSchematicBrowser)getList.invoke(browserScreen);
     if (browser.getClass()==fi.dy.masa.litematica.gui.widgets.WidgetSchematicBrowser.class) checkBreadcrumbs(client,browser);
     browser.switchToDirectory(temporary);
     var rows = (List<?>)getRows.get(browser);
     if (net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("schematicpreview")) {
      check(browser.getClass().getName().equals("ru.dimaskama.schematicpreview.gui.widget.CustomSchematicBrowser"),
          "SchematicPreview owns the browser when installed");
      check(rows.size() >= 2, "external browser preserves folders and files");
      var file = (fi.dy.masa.malilib.gui.widgets.WidgetDirectoryEntry)rows.get(1);
      var select = new net.minecraft.client.input.MouseButtonEvent(file.getX()+4,file.getY()+4,
          new net.minecraft.client.input.MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT,0));
      browser.onMouseClicked(select,false);
      check(file.getDirectoryEntry().equals(browser.getLastSelectedEntry()),"external browser selects a real schematic");
      var widget = (fi.dy.masa.malilib.gui.widgets.WidgetBase)browser.getClass()
          .getMethod("schematicpreview_getSideWidget").invoke(browser);
      check(widget != null, "interactive 3D side panel exists");
      widget.getClass().getMethod("setSchematic",Path.class).invoke(widget,file.getDirectoryEntry().getFullPath());
      var distance = widget.getClass().getDeclaredField("distance");
      distance.setAccessible(true);
      float before = distance.getFloat(widget);
      check(widget.onMouseScrolledImpl(0,0,0,-1) && before != distance.getFloat(widget), "mouse wheel changes 3D zoom");
      var yaw = widget.getClass().getDeclaredField("yRot");
      yaw.setAccessible(true);
      float originalYaw = yaw.getFloat(widget);
      var startDrag = widget.getClass().getDeclaredMethod("onMouseClickedImpl",net.minecraft.client.input.MouseButtonEvent.class,boolean.class);
      startDrag.setAccessible(true);
      check((boolean)startDrag.invoke(widget,select,false),"left button starts 3D rotation");
      var drag = widget.getClass().getDeclaredMethod("mouseDragged",int.class,int.class);
      drag.setAccessible(true);
      drag.invoke(widget,(int)select.x()+24,(int)select.y()+8);
      widget.onMouseReleasedImpl(select);
      check(originalYaw != yaw.getFloat(widget),"drag changes camera angle");
      browser.switchToRootDirectory();
      client.setScreenAndShow(null);
      continue;
     }
     boolean classic=browserScreen instanceof fi.dy.masa.litematica.gui.GuiSchematicLoad;
     StorageSettings.INSTANCE.tileInterface=!classic;
     var first=(fi.dy.masa.malilib.gui.widgets.WidgetDirectoryEntry)rows.getFirst();
     check((first.getWidth()==first.getHeight())!=classic,"both browsers share the previous view independently of style");
     if (!classic) clickSchematicView(browser);
     first=(fi.dy.masa.malilib.gui.widgets.WidgetDirectoryEntry)rows.getFirst();
     check(first.getWidth()>first.getHeight(),"list view displays native rows");
     var directory=browser.getCurrentDirectory();
     clickSchematicView(browser);
     check(browser.getCurrentDirectory().equals(directory),"view toggle preserves the directory");
     StorageSettings.INSTANCE.tileInterface=true;
     check(rows.size() >= 2 && rows.stream().allMatch(row -> row instanceof DirectoryCard), "schematic grid rows="+rows.size()+" entries="+browser.getCurrentEntries()+" screen="+browserScreen.getScreenWidth()+"×"+browserScreen.getScreenHeight());
     var file = (fi.dy.masa.malilib.gui.widgets.WidgetDirectoryEntry)rows.get(1);
     check(file.getWidth()==file.getHeight() && file.getHeight()>30,"schematic cards are square");
     var click = new net.minecraft.client.input.MouseButtonEvent(file.getX()+4,file.getY()+4,
         new net.minecraft.client.input.MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT,0));
     browser.onMouseClicked(click,false);
     check(file.getDirectoryEntry().equals(browser.getLastSelectedEntry()),"grid hit selects native browser entry");
     var graphics = new fi.dy.masa.malilib.render.GuiContext(client,
         new net.minecraft.client.renderer.state.gui.GuiRenderState(),0,0);
     browser.drawContents(graphics,0,0,0);
     var browserClass = browser.getClass();
     var metadataLines=browserClass.getDeclaredField("storages$infoLines"); metadataLines.setAccessible(true);
     var previewY=browserClass.getDeclaredField("storages$y"); previewY.setAccessible(true);
     var beforeLines=(List<?>)metadataLines.get(browser);
     int beforeY=previewY.getInt(browser);
     check(beforeLines.size()>=7 && beforeY>0,"metadata and preview slot render before the 3D model");
     var pendingField=browserClass.getDeclaredField("storages$pending"); pendingField.setAccessible(true);
     var pending=(java.util.concurrent.CompletableFuture<?>)pendingField.get(browser);
     check(pending!=null,"selection schedules background preview");
     var timeout=pending.completeOnTimeout(null,15,java.util.concurrent.TimeUnit.SECONDS);
     client.managedBlock(timeout::isDone);
     check(pending.getNow(null)!=null,"background preview completes");
     var cached=SchematicCardPreview.requestOrbit(file.getDirectoryEntry().getFullPath(),1,512)
         .completeOnTimeout(null,15,java.util.concurrent.TimeUnit.SECONDS);
     client.managedBlock(cached::isDone);
     check(cached.getNow(null)==pending.getNow(null),"repeat selection reuses baked preview and first frame");
     browser.drawContents(graphics,0,0,0);
     var cardPath=file.getDirectoryEntry().getFullPath();
     var card=SchematicCardPreview.request(cardPath).completeOnTimeout(null,15,java.util.concurrent.TimeUnit.SECONDS);
     client.managedBlock(card::isDone);
     check(card.getNow(null)!=null,"grid fixture has thumbnail pixels");
     var cardState=new net.minecraft.client.renderer.state.gui.GuiRenderState();
     graphics=new fi.dy.masa.malilib.render.GuiContext(client,cardState,0,0);
     browser.drawContents(graphics,0,0,0);
     var thumbnailTexture=((SchematicThumbnailAccess)browser).storages$previews().get(cardPath);
     check(thumbnailTexture!=null,"grid draws the ready thumbnail texture");
     var image=client.getTextureManager().getTexture(thumbnailTexture.getLeft());
     var sampler=RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
     boolean[] filtered={false};
     cardState.forEachElement(element -> {
      if (element instanceof net.minecraft.client.renderer.state.gui.BlitRenderState blit
          && blit.textureSetup().texure0()==image.getTextureView()
          && blit.x1()-blit.x0()==file.getWidth()-20)
       filtered[0]=blit.textureSetup().sampler0()==sampler;
     },net.minecraft.client.renderer.state.gui.GuiRenderState.TraverseRange.ALL);
     check(filtered[0],"grid card uses linear filtering at its displayed size");
     check(metadataLines.get(browser)==beforeLines && previewY.getInt(browser)==beforeY,
         "the same metadata and layout survive preview loading");
     var xpos=browserClass.getDeclaredField("storages$x"); xpos.setAccessible(true);
     var ypos=browserClass.getDeclaredField("storages$y"); ypos.setAccessible(true);
     var yaw=browserClass.getDeclaredField("storages$yaw"); yaw.setAccessible(true);
     var texture=browserClass.getDeclaredField("storages$texture"); texture.setAccessible(true);
     var scale=browserClass.getDeclaredField("storages$scale"); scale.setAccessible(true);
     int px=xpos.getInt(browser)+5, py=ypos.getInt(browser)+5;
     check(texture.get(browser)!=null,"native side panel uploads a 3D frame");
     var info=browserClass.getDeclaredField("storages$info");
     info.setAccessible(true);
     var text=(List<?>)info.get(browser);
     check(text.size()>=6 && text.stream().anyMatch(line->line.toString().contains("Preview fixture author")),
         "interactive side panel includes the schematic metadata");
     var orbitClick=new net.minecraft.client.input.MouseButtonEvent(px,py,
         new net.minecraft.client.input.MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT,0));
     double yawBefore=yaw.getDouble(browser), zoomBefore=scale.getDouble(browser);
     check(browserScreen.onMouseClicked(orbitClick,false),"side panel consumes mouse press");
     browser.drawContents(graphics,px+16,py+6,0);
     check(yaw.getDouble(browser)<yawBefore,"drag right rotates the model to the right");
     check(browserScreen.onMouseReleased(orbitClick),"side panel consumes mouse release");
     check(browserScreen.onMouseScrolled(px,py,0,1) && scale.getDouble(browser)>zoomBefore,"wheel zooms native orbit");
     int left=com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT;
     var size=browserClass.getDeclaredField("storages$size"); size.setAccessible(true);
     int buttonX=xpos.getInt(browser)+size.getInt(browser)-12, buttonY=ypos.getInt(browser)+10;
     check(browserScreen.onMouseClicked(rawClick(buttonX,buttonY,left),false),"expand control opens fullscreen preview");
     check(ClientScreenAccess.get(client) instanceof ExpandedSchematicScreen,"fullscreen screen opens from browser");
     var expanded=(ExpandedSchematicScreen)ClientScreenAccess.get(client);
     var extractor=graphics.getGuiGraphics();
     checkFullPreviewFrame(client,expanded,extractor);
     var gpuField=ExpandedSchematicScreen.class.getDeclaredField("gpu");gpuField.setAccessible(true);
     var previewGpu=(GpuSchematicPreview)gpuField.get(expanded);
     var vertexBuffer=GpuSchematicPreview.supported()?GpuSchematicPreview.class.getDeclaredField("solid"):null;
     if (vertexBuffer!=null) vertexBuffer.setAccessible(true);
     var uploaded=vertexBuffer==null?null:vertexBuffer.get(previewGpu);
     check(expanded.children().stream().filter(net.minecraft.client.gui.components.Button.class::isInstance)
         .allMatch(PreviewButton.class::isInstance),"all fullscreen buttons use the flat theme");
     var modeField=ExpandedSchematicScreen.class.getDeclaredField("modeButton"); modeField.setAccessible(true);
     var mode=(net.minecraft.client.gui.components.Button)modeField.get(expanded);
     check(expanded.mouseClicked(rawClick(mode.getX()+4,mode.getY()+4,left),false),"mode button enables flight");
     var eyeField=ExpandedSchematicScreen.class.getDeclaredField("eye"); eyeField.setAccessible(true);
     var before=(net.minecraft.world.phys.Vec3)eyeField.get(expanded);
     var playerPosition=client.player.position();
     expanded.mouseScrolled(0,0,0,1);
     check(before.equals(eyeField.get(expanded)),"scroll queues camera travel without a position jump");
     expanded.advanceFlight(1d/120);
     double firstTravel=before.distanceTo((net.minecraft.world.phys.Vec3)eyeField.get(expanded));
     check(firstTravel>0 && firstTravel<3,"scroll advances the camera by a fraction on the first frame");
     for(int i=0;i<20;i++) expanded.advanceFlight(0.05);
     var closer=(net.minecraft.world.phys.Vec3)eyeField.get(expanded);
     check(Math.abs(closer.distanceTo(before)-3)<0.000001,"wheel moves the flight camera three blocks");
     expanded.mouseScrolled(0,0,0,-1);
     for(int i=0;i<20;i++) expanded.advanceFlight(0.05);
     check(before.distanceTo((net.minecraft.world.phys.Vec3)eyeField.get(expanded))<0.000001,"reverse wheel moves camera back");
     var flightYaw=ExpandedSchematicScreen.class.getDeclaredField("flightYaw"); flightYaw.setAccessible(true);
     double beforeLook=flightYaw.getDouble(expanded);
     var window=client.getWindow();
     client.mouseHandler.onMove(window.handle(),100,100,0,0);
     client.mouseHandler.onMove(window.handle(),120,100,20,0);
     check(flightYaw.getDouble(expanded)==beforeLook,"mouse input does not snap the rendered view");
     expanded.advanceFlight(1d/120);
     check(flightYaw.getDouble(expanded)<beforeLook,"mouse movement rotates the flight camera between ticks");
     var key=new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_W,0,0);
     expanded.keyPressed(key);
     for(int i=0;i<12;i++) expanded.advanceFlight(1d/120);
     expanded.keyReleased(key);
     check(before.distanceTo((net.minecraft.world.phys.Vec3)eyeField.get(expanded))>0.7,"W moves the preview camera at increased flight speed");
     check(client.player.position().equals(playerPosition),"free flight leaves the real player in place");
     checkFullPreviewFrame(client,expanded,extractor);
     if (vertexBuffer!=null) check(uploaded!=null && uploaded==vertexBuffer.get(previewGpu),
         "flight reuses the same GPU vertex buffer as orbit");
     var esc=new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE,0,0);
     expanded.keyPressed(esc);
     check(ClientScreenAccess.get(client)==expanded,"first Escape returns to orbit");
     expanded.keyPressed(esc);
     check(ClientScreenAccess.get(client)==browserScreen,"closing fullscreen preview returns to its browser");
     client.setScreenAndShow(null);
     check(texture.get(browser)==null,"closing browser releases orbit texture");
     browser.switchToRootDirectory();
     client.setScreenAndShow(null);
    }
   } finally {
    Files.deleteIfExists(temporary.resolve("First.litematic"));
    Files.deleteIfExists(temporary.resolve("Second.litematic"));
    Files.deleteIfExists(temporary.resolve("Folder/Large.litematic"));
    Files.deleteIfExists(temporary.resolve("Folder/Sparse.litematic"));
    Files.deleteIfExists(temporary.resolve("Folder"));
    Files.deleteIfExists(temporary);
   }
   client.setScreenAndShow(menu);
   StorageSettings.INSTANCE.tileInterface=false;
   menu.initGui();
   check(buttons.storage$buttons().stream().noneMatch(b->b.getHeight()>20),"classic layout restores original button sizes");
   if (net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("schematicpreview")) log.add("SCHEMATICPREVIEW PASS: both browsers, selection, zoom and rotation");
   if (!net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("schematicpreview")) {
    log.add("CARD FILTER PASS: both native browsers submit grid thumbnails with linear filtering");
    log.add("ORBIT PREVIEW PASS: parallel cards, independent side volume, both browsers, textured stair geometry, GPU upload, orbit controls, fullscreen flight, wheel movement, texture cleanup");
   }
   log.add("TILE MENU PASS: classic and tiles render native actions");
  } finally {
   StorageSettings.INSTANCE.tileInterface=oldLayout;
   StorageSettings.INSTANCE.schematicTiles=oldSchematicTiles;
   StorageSettings.save();
   client.setScreenAndShow(null);
  }
  checkRawMaterials(client);
  var translationKey = "litematica.config.hotkeys.name.openGuiMainMenu";
  var missingKey = "litematica.gui.label.material_list.title.missing";
  var verifierKey = "litematica.gui.label.schematic_verifier_display_type.missing";
  var languages = fi.dy.masa.malilib.util.i18n.i18nManager.create("litematica");
  languages.setLang("ru_ru");
  check(languages.translate(translationKey).equals("Открыть главное меню"),"Russian patch reaches independent MaLiLib locale");
  check(languages.translate(missingKey).equals("Не хватает")&&languages.translate(verifierKey).equals("Недостающие"),
      "Russian material list and verifier distinguish missing items and blocks");
  languages.setLang("rpr");
  check(languages.translate(translationKey).equals("Открыть главное меню"),"pre-reform game locale can use Russian Litematica");
  check(languages.translate(missingKey).equals("Не хватаетъ")&&languages.translate(verifierKey).equals("Недостающіе"),
      "pre-reform material list and verifier have their own localized labels");
  languages.setLang("en_us");
  check(languages.translate(translationKey).equals("openGuiMainMenu"),"English locale unaffected");
  check(languages.translate(missingKey).equals("Missing"),"English material list label remains native");
  var locale = net.minecraft.resources.Identifier.fromNamespaceAndPath("litematica","lang/ru_ru.json");
  var layers = client.getResourceManager().getResourceStack(locale);
  try (var reader = layers.getLast().openAsReader()) {
   var overlay = com.google.gson.JsonParser.parseReader(reader).getAsJsonObject();
   check(overlay.get(translationKey).getAsString().equals("Открыть главное меню"),"Russian resource pack has priority");
  }
  for (String language : List.of("ru_ru","rpr")) {
   var chestTrackerLocale = net.minecraft.resources.Identifier.fromNamespaceAndPath("chesttracker","lang/"+language+".json");
   var resources = client.getResourceManager().getResourceStack(chestTrackerLocale);
   try (var reader = resources.getLast().openAsReader()) {
    var overlay = com.google.gson.JsonParser.parseReader(reader).getAsJsonObject();
    check(overlay.get("chesttracker.compatibility.litematica.searchMissing").getAsString().equals("Найти недостающее"),
        "Chest Tracker material toolbar gets the corrected search label");
   }
  }
  log.add(" RUSSIAN PASS: resource pack priority and independent MaLiLib locale");
  String binary=System.getProperty("storages.binaryUnderTest");
  if(binary!=null){var actual=Path.of(ContainerRecorder.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();check(actual.equals(Path.of(binary).toRealPath()),"integration loads the exact distributable JAR rather than development classes");log.add("BINARY PASS: production classes loaded from "+actual.getFileName());}
  // Force all mandatory hooks to transform, including classes not normally loaded by title screen.
  for(String name:List.of("fi.dy.masa.litematica.scheduler.tasks.TaskSaveSchematic","fi.dy.masa.litematica.gui.GuiMaterialList","fi.dy.masa.litematica.materials.MaterialListSchematic","fi.dy.masa.litematica.materials.MaterialListPlacement","net.minecraft.client.gui.screens.inventory.AbstractContainerScreen"))Class.forName(name);
  log.add("Mandatory mixin target classes loaded");
  var legacySettings=new com.google.gson.Gson().fromJson("{\"aggregate\":true,\"recording\":true,\"overlay\":false,\"namespace\":\"legacy-slot-only\"}",StorageSettings.class);
  check(legacySettings.recording&&!legacySettings.overlay&&legacySettings.namespace.equals("legacy-slot-only"),"legacy whole-container setting is ignored without losing other preferences");
  check(!new com.google.gson.Gson().toJsonTree(legacySettings).getAsJsonObject().has("aggregate"),"obsolete comparison setting is not saved again");
  check(Arrays.stream(Minecraft.getInstance().options.keyMappings).noneMatch(k->k.getName().equals("key.litematicainventories.toggle_mode")),"comparison-mode key binding no longer registered");
  log.add("SLOT-ONLY PASS: legacy aggregate=true ignored, other settings retained, obsolete mode not saved and F7 toggle removed");
  var reg=Minecraft.getInstance().level.registryAccess();
  if(SessionInventoryCache.snapshot().containsKey(new CacheKey("restart-proof","test:dim",BlockPos.ZERO)))log.add("RESTART PASS: prior process persisted known-empty marker and new client loaded it");
  ItemStack sword=new ItemStack(Items.DIAMOND_SWORD);ItemStack damaged=sword.copy();damaged.set(DataComponents.DAMAGE,7);
  check(InventoryComparator.strict(sword,damaged)==ComparisonEngine.Status.WRONG,"damage identity");
  ItemStack enchanted=sword.copy();enchanted.enchant(reg.lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT).getOrThrow(net.minecraft.world.item.enchantment.Enchantments.SHARPNESS),2);
  check(InventoryComparator.strict(sword,enchanted)==ComparisonEngine.Status.WRONG,"enchantment identity");
  ItemStack healing=net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.POTION,net.minecraft.world.item.alchemy.Potions.HEALING);
  ItemStack poison=net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.POTION,net.minecraft.world.item.alchemy.Potions.POISON);
  check(InventoryComparator.strict(healing,poison)==ComparisonEngine.Status.WRONG,"potion identity");
  ItemStack shulker=new ItemStack(Items.SHULKER_BOX);shulker.set(DataComponents.CONTAINER,net.minecraft.world.item.component.ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIAMOND,32))));
  check(InventoryComparator.strict(shulker,new ItemStack(Items.SHULKER_BOX))==ComparisonEngine.Status.WRONG,"nested shulker identity");
  var variants=List.of(sword,damaged,enchanted,healing,poison,shulker);
  check(ItemStack.listMatches(variants,InventoryData.decode(InventoryData.encode(variants,reg),variants.size(),reg)),"damage/enchantment/potion/shulker component round trip");
  ItemStack named=new ItemStack(Items.DIAMOND,32);named.set(DataComponents.CUSTOM_NAME,Component.literal("Keep components"));
  List<ItemStack> items=new ArrayList<>(Collections.nCopies(27,ItemStack.EMPTY));items.set(5,named);
  var encoded=InventoryData.encode(items,reg);var decoded=InventoryData.decode(encoded,27,reg);
  check(ItemStack.listMatches(items,decoded),"registry-aware item/component round trip");
  check(!InventoryComparator.amount(named).key().equals(InventoryComparator.amount(new ItemStack(Items.DIAMOND,32)).key()),"named components differ");
  var empty=InventoryData.encode(Collections.nCopies(27,ItemStack.EMPTY),reg);check(empty.get("Items") instanceof ListTag&&empty.getListOrEmpty("Items").isEmpty(),"explicit known empty Items");
  CompoundTag broken=encoded.copy();broken.getListOrEmpty("Items").getCompoundOrEmpty(0).putString("id","missing:unavailable");
  boolean rejected=false;try{InventoryData.decode(broken,27,reg);}catch(Exception e){rejected=true;}check(rejected,"unknown item rejected");
  var snapshot=new ContainerSnapshot("minecraft:chest",Blocks.CHEST.defaultBlockState().toString(),27,System.currentTimeMillis(),net.minecraft.SharedConstants.getCurrentVersion().dataVersion().version(),encoded);
  snapshot.blockEntityData().remove("Items");check(snapshot.blockEntityData().contains("Items"),"snapshot defensive accessor");
  Inventory inv=Minecraft.getInstance().player.getInventory();BlockPos pos=new BlockPos(15,64,15);
  for(Direction facing:List.of(Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST))for(ChestType type:List.of(ChestType.LEFT,ChestType.RIGHT)){
   var state=Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,facing).setValue(ChestBlock.TYPE,type);
   var menu=ChestMenu.sixRows(7,inv);var adapter=ContainerMenuAdapter.create(menu,pos,state);check(adapter!=null,"double chest adapter");
   var other=ChestBlock.getConnectedBlockPos(pos,state);var opposite=state.setValue(ChestBlock.TYPE,type==ChestType.LEFT?ChestType.RIGHT:ChestType.LEFT);
   var fromOther=ContainerMenuAdapter.create(menu,other,opposite);check(adapter.halves().equals(fromOther.halves()),"opened half independent");
   check(adapter.halves().get(0).equals(type==ChestType.RIGHT?pos:other),"right half first");check(adapter.slots().size()==54,"54 logical slots");
  }
  for(var pair:List.of(new Object[]{Blocks.CHEST,ChestMenu.threeRows(1,inv)},new Object[]{Blocks.TRAPPED_CHEST,ChestMenu.threeRows(2,inv)},new Object[]{Blocks.BARREL,ChestMenu.threeRows(3,inv)},new Object[]{Blocks.SHULKER_BOX,new ShulkerBoxMenu(4,inv)},new Object[]{Blocks.DISPENSER,new DispenserMenu(5,inv)},new Object[]{Blocks.DROPPER,new DispenserMenu(6,inv)},new Object[]{Blocks.HOPPER,new HopperMenu(7,inv)},new Object[]{Blocks.BREWING_STAND,new BrewingStandMenu(8,inv)},new Object[]{Blocks.FURNACE,new FurnaceMenu(9,inv)},new Object[]{Blocks.BLAST_FURNACE,new BlastFurnaceMenu(10,inv)},new Object[]{Blocks.SMOKER,new SmokerMenu(11,inv)})){
   var block=(Block)pair[0];var menu=(AbstractContainerMenu)pair[1];check(ContainerMenuAdapter.create(menu,pos,block.defaultBlockState())!=null,"adapter "+block);
  }
  check(ContainerMenuAdapter.create(ChestMenu.threeRows(1,inv),pos,Blocks.ENDER_CHEST.defaultBlockState())!=null&&ContainerMenuAdapter.size(Blocks.ENDER_CHEST.defaultBlockState())==0,"ender chest tracked but excluded from schematic injection");
  check(ContainerMenuAdapter.create(ChestMenu.threeRows(1,inv),pos,Blocks.FURNACE.defaultBlockState())==null,"menu mismatch rejected");
  var expectationA=new SchematicInventoryResolver.Expected(pos,Blocks.CHEST.defaultBlockState(),items,true,false,1,"a");
  var expectationB=new SchematicInventoryResolver.Expected(pos,Blocks.CHEST.defaultBlockState().setValue(ChestBlock.TYPE,ChestType.LEFT),items,true,false,1,"b");
  check(SchematicInventoryResolver.merge(expectationA,expectationB).conflict(),"overlap with incompatible chest topology is a conflict");
  log.add("Stack serialization, components, empty, invalid ids, supported menu adapters and chest halves passed");
  AreaSelection area=new AreaSelection();area.setExplicitOrigin(new BlockPos(11,60,11));
  area.addSubRegionBox(new Box(new BlockPos(17,65,18),new BlockPos(14,63,14),"negative"),false);
  area.addSubRegionBox(new Box(new BlockPos(14,63,14),new BlockPos(17,65,18),"overlap"),false);
  var schematic=LitematicaSchematic.createEmptySchematic(area,"StoragePreviewTest");
  BlockPos local=new BlockPos(1,1,1),world=new BlockPos(15,64,15);
  for(String r:area.getAllSubRegionNames()){
   schematic.getSubRegionContainer(r).set(1,1,1,Blocks.CHEST.defaultBlockState());
   CompoundData be=new CompoundData();be.putString("id","minecraft:chest");be.putInt("BurnTime",123);be.putString("LootTable","minecraft:chests/simple_dungeon");
   fi.dy.masa.malilib.util.data.tag.util.DataTypeUtils.writeBlockPosToTag(local,be);schematic.getBlockEntityMapForRegion(r).put(local,be);
  }
  var result=SessionInventoryCache.injectInto(schematic,area.getAllSubRegions(),"test","test:dim",Map.of(new CacheKey("test","test:dim",world),snapshot));
  check(result.injected()==2,"inject all overlapping regions including negative size");
  for(String r:area.getAllSubRegionNames()){
   var be=schematic.getBlockEntityMapForRegion(r).get(local);check(be.getIntOrDefault("BurnTime",0)==123,"preserve fields");check(!be.containsLenient("LootTable"),"remove loot table");
   check(ItemStack.listMatches(items,InventoryData.decode(DataConverterNbt.toVanillaCompound(be),27,reg)),"schematic Items");
  }
  var data=schematic.writeToData();data.getCompound("litematicainventories:storage").putString("TestPreserved","yes");check(data.getCompound("litematicainventories:storage").getIntOrDefault("Schema",0)==1,"root metadata");
  var loaded=new LitematicaSchematic(null,data,FileType.LITEMATICA_SCHEMATIC);check(loaded.writeToData().getCompound("litematicainventories:storage").getStringOrDefault("TestPreserved","").equals("yes"),"root metadata survives read and rewrite");
  for(String r:area.getAllSubRegionNames())check(loaded.getBlockEntityMapForRegion(r).get(local).getCompound(InventoryData.OBSERVATION).getBooleanOrDefault("Complete",false),"observation round trip");
  Path dir=Path.of("test-schematics");Files.createDirectories(dir);check(loaded.writeToFile(dir,"portable",true),"write actual litematic file");
  var reread=LitematicaSchematic.createFromFile(dir,"portable.litematic");check(reread!=null,"read actual litematic file");
  var emptySnapshot=new ContainerSnapshot(snapshot.blockId(),snapshot.state(),27,System.currentTimeMillis(),snapshot.dataVersion(),empty);
  check(SessionInventoryCache.injectInto(loaded,area.getAllSubRegions(),"test","test:dim",Map.of(new CacheKey("test","test:dim",world),emptySnapshot)).injected()==2,"empty overwrites both regions");
  for(String r:area.getAllSubRegionNames())check(DataConverterNbt.toVanillaCompound(loaded.getBlockEntityMapForRegion(r).get(local)).getListOrEmpty("Items").isEmpty(),"old items removed");
  var placement=SchematicPlacement.createTemporary(schematic,new BlockPos(-100,70,200));
  var feedback=new fi.dy.masa.litematica.gui.GuiMaterialList(new fi.dy.masa.litematica.materials.MaterialListSchematic(schematic,false));
  for(Rotation global:Rotation.values())for(Mirror gm:Mirror.values())for(Rotation sub:Rotation.values())for(Mirror sm:Mirror.values()){
   placement.setRotation(global,feedback);placement.setMirror(gm,feedback);
   placement.setSubRegionRotation("negative",sub,feedback);placement.setSubRegionMirror("negative",sm,feedback);
   for(int x=0;x<4;x++)for(int y=0;y<3;y++)for(int z=0;z<5;z++){
    var l=new BlockPos(x,y,z);var absolute=SchematicInventoryResolver.world(placement,"negative",l);
    check(SchematicInventoryResolver.local(placement,"negative",absolute).equals(l),"all transforms inverse");
    var box=placement.getSubRegionBoxes(SubRegionPlacement.RequiredEnabled.PLACEMENT_ENABLED).get("negative");
    var min=fi.dy.masa.litematica.util.PositionUtils.getMinCorner(box.getPos1(),box.getPos2());var max=fi.dy.masa.litematica.util.PositionUtils.getMaxCorner(box.getPos1(),box.getPos2());
    check(absolute.getX()>=min.getX()&&absolute.getY()>=min.getY()&&absolute.getZ()>=min.getZ()&&absolute.getX()<=max.getX()&&absolute.getY()<=max.getY()&&absolute.getZ()<=max.getZ(),"matches native placement boxes");
   }
  }
  log.add("Schematic injection/empty/loot/preservation/file round trip and 8640 placement transform cases passed");
  SessionInventoryCache.clear();SessionInventoryCache.put(new CacheKey("test-a","dim",pos),snapshot);SessionInventoryCache.put(new CacheKey("test-b","dim",pos),emptySnapshot);SessionInventoryCache.flush();PersistentInventoryStore.awaitWrites();
  var persisted=PersistentInventoryStore.load();check(persisted.size()==2,"cache persisted with separate worlds");
  Files.write(StorageSettings.DIRECTORY.resolve("containers.nbt"),new byte[]{1,2,3});check(PersistentInventoryStore.load().size()==2,"backup recovery");
  SessionInventoryCache.clear();SessionInventoryCache.flush();PersistentInventoryStore.awaitWrites();check(PersistentInventoryStore.load().isEmpty(),"clear persists");
  log.add("Cache disk round trip, world isolation, corrupted primary backup recovery, persistent clear passed");
 }
}


