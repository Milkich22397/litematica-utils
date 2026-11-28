package dev.asaul.litematicainventories;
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
 private static final List<String> log=new ArrayList<>();
 private static void check(boolean b,String message){checks++;if(!b)throw new AssertionError(message);}
 @Override public void onInitializeClient(){ClientTickEvents.END_CLIENT_TICK.register(c->{
  if(!worldStarted&&c.gui.screen() instanceof TitleScreen){worldStarted=true;c.createWorldOpenFlows().createFreshLevel("storage-preview-smoke-"+System.currentTimeMillis(),new net.minecraft.world.level.LevelSettings("Storage Preview integration",net.minecraft.world.level.GameType.SURVIVAL,new net.minecraft.world.level.LevelSettings.DifficultySettings(net.minecraft.world.Difficulty.PEACEFUL,false,false),false,net.minecraft.world.level.WorldDataConfiguration.DEFAULT),new net.minecraft.world.level.levelgen.WorldOptions(12831L,false,false),net.minecraft.world.level.levelgen.presets.WorldPresets::createTestWorldDimensions,new TitleScreen());}
  if(!ran&&c.level!=null&&c.player!=null&&c.level.getGameTime()>40){ran=true;try{run();InventoryVerifierChecks.run(c,log);TrackedResourceChecks.run(c,log);OptimizationChecks.run(c,log);StorageFeatureChecks.run(c,log);log.add("SMOKE PASS: "+checks+" assertions");LiveMenuChecks.start(c,log);}catch(Throwable e){finish(c,e);}}
  else if(ran&&LiveMenuChecks.started){try{if(LiveMenuChecks.tick(c))finish(c,null);}catch(Throwable e){finish(c,e);}}
 });}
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
   list.setMaterialListEntries(List.of(new fi.dy.masa.litematica.materials.MaterialListEntry(new ItemStack(Items.REPEATER),4,4,0,0)));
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
  } finally {
   book.remove(repeaterId);
   book.remove(torchId);
   book.rebuildCollections();
   client.setScreenAndShow(null);
  }
 }
 private static net.minecraft.client.input.MouseButtonEvent rawClick(int x,int y,int button) {
  return new net.minecraft.client.input.MouseButtonEvent(x,y,new net.minecraft.client.input.MouseButtonInfo(button,0));
 }
 private static void finish(Minecraft c,Throwable error){
  LiveMenuChecks.started=false;if(error!=null){error.printStackTrace();log.add("SMOKE FAIL: "+error);}
  try{Files.write(Path.of("smoke-result.txt"),log);}catch(Exception e){throw new RuntimeException(e);}c.stop();
 }
  private static void run() throws Exception {
  StorageUiChecks.checkInterfaceTheme(Minecraft.getInstance(),log);
  var client=Minecraft.getInstance();
  boolean oldLayout=StorageSettings.INSTANCE.tileInterface;
  try {
   var menu=new fi.dy.masa.litematica.gui.GuiMainMenu();
   var buttons=(dev.asaul.litematicainventories.mixin.GuiBaseButtonsAccess)menu;
   StorageSettings.INSTANCE.tileInterface=false;
   client.setScreenAndShow(menu);
   int count=buttons.storage$buttons().size();
   StorageSettings.INSTANCE.tileInterface=true;
   menu.initGui();
   check(buttons.storage$buttons().size()==count,"tile layout retains all native menu actions");
   check(buttons.storage$buttons().stream().anyMatch(b->b.getHeight()>20),"tile layout enlarges navigation controls");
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
    var largeArea = new AreaSelection();
    largeArea.setExplicitOrigin(BlockPos.ZERO);
    largeArea.addSubRegionBox(new Box(BlockPos.ZERO,new BlockPos(131,34,162),"large"),false);
    var large = LitematicaSchematic.createEmptySchematic(largeArea,"large");
    int largeVolume = 132*35*163;
    large.getMetadata().setTotalVolume(largeVolume);
    var largeBlocks=large.getSubRegionContainer("large");
    for(int x=0;x<132;x++) for(int y=0;y<35;y++) for(int z=0;z<163;z++)
        largeBlocks.set(x,y,z,Blocks.STONE_BRICKS.defaultBlockState());
    var largeFolder = temporary.resolve("Folder");
    check(large.writeToFile(largeFolder,"Large",true),"write schematic above old thumbnail volume limit");
    var largeThumbnail = SchematicCardPreview.generate(largeFolder.resolve("Large.litematic"),largeVolume);
    check(largeThumbnail!=null && largeThumbnail.length==192*192 && Arrays.stream(largeThumbnail).anyMatch(pixel->pixel!=0),
        "large schematic receives a detailed card thumbnail");
    var thumbnail = SchematicCardPreview.generate(temporary.resolve("Second.litematic"),1);
    check(thumbnail != null && Arrays.stream(thumbnail).anyMatch(pixel -> pixel != 0),"generate preview from stored blocks without embedded image");
    var orbit=OrbitSchematicModel.load(temporary.resolve("Second.litematic"),1);
    check(orbit!=null,"load orbit geometry from schematic without embedded image");
    var firstFrame=orbit.render(128,0.55,0.42,1);
    check(Arrays.stream(firstFrame).filter(pixel -> pixel!=0).distinct().count()>6,"baked oak stair surface has textured pixels, not flat faces");
    var cube=OrbitSchematicModel.load(temporary.resolve("First.litematic"),1).render(128,0.55,0.42,1);
    check(Arrays.stream(firstFrame).filter(pixel -> pixel!=0).count()<Arrays.stream(cube).filter(pixel -> pixel!=0).count(),
        "stair mesh has a smaller silhouette than a full cube");
    check(!Arrays.equals(firstFrame,orbit.render(128,1.9,0.42,1)),"camera yaw changes voxel frame");
    var getList = fi.dy.masa.malilib.gui.GuiListBase.class.getDeclaredMethod("getListWidget");
    getList.setAccessible(true);
    var getRows = fi.dy.masa.malilib.gui.widgets.WidgetListBase.class.getDeclaredField("listWidgets");
    getRows.setAccessible(true);
    for (var browserScreen : List.of(new fi.dy.masa.litematica.gui.GuiSchematicLoad(),
                                    new fi.dy.masa.litematica.gui.GuiSchematicManager())) {
     client.setScreenAndShow(browserScreen);
     var browser = (fi.dy.masa.litematica.gui.widgets.WidgetSchematicBrowser)getList.invoke(browserScreen);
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
     client.setScreenAndShow(null);
     check(texture.get(browser)==null,"closing browser releases orbit texture");
     browser.switchToRootDirectory();
     client.setScreenAndShow(null);
    }
   } finally {
    Files.deleteIfExists(temporary.resolve("First.litematic"));
    Files.deleteIfExists(temporary.resolve("Second.litematic"));
    Files.deleteIfExists(temporary.resolve("Folder/Large.litematic"));
    Files.deleteIfExists(temporary.resolve("Folder"));
    Files.deleteIfExists(temporary);
   }
   client.setScreenAndShow(menu);
   StorageSettings.INSTANCE.tileInterface=false;
   menu.initGui();
   check(buttons.storage$buttons().stream().noneMatch(b->b.getHeight()>20),"classic layout restores original button sizes");
   if (net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("schematicpreview")) log.add("SCHEMATICPREVIEW PASS: both browsers, selection, zoom and rotation");
   if (!net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("schematicpreview")) log.add("ORBIT PREVIEW PASS: large thumbnail, both browsers, textured stair geometry, GPU upload, corrected drag, zoom, texture cleanup");
   log.add("TILE MENU PASS: classic and tiles render native actions");
  } finally { StorageSettings.INSTANCE.tileInterface=oldLayout;client.setScreenAndShow(null); }
  checkRawMaterials(client);
  var translationKey = "litematica.config.hotkeys.name.openGuiMainMenu";
  var languages = fi.dy.masa.malilib.util.i18n.i18nManager.create("litematica");
  languages.setLang("ru_ru");
  check(languages.translate(translationKey).equals("Открыть главное меню"),"Russian patch reaches independent MaLiLib locale");
  languages.setLang("rpr");
  check(languages.translate(translationKey).equals("Открыть главное меню"),"pre-reform game locale can use Russian Litematica");
  languages.setLang("en_us");
  check(languages.translate(translationKey).equals("openGuiMainMenu"),"English locale unaffected");
  var locale = net.minecraft.resources.Identifier.fromNamespaceAndPath("litematica","lang/ru_ru.json");
  var layers = client.getResourceManager().getResourceStack(locale);
  try (var reader = layers.getLast().openAsReader()) {
   var overlay = com.google.gson.JsonParser.parseReader(reader).getAsJsonObject();
   check(overlay.get(translationKey).getAsString().equals("Открыть главное меню"),"Russian resource pack has priority");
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


