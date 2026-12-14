package dev.asaul.litematicainventories;

import com.mojang.blaze3d.platform.InputConstants;
import dev.asaul.litematicainventories.mixin.ResourceMaterialListAccess;
import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.malilib.gui.GuiScrollBar;
import fi.dy.masa.malilib.gui.GuiTextFieldGeneric;
import fi.dy.masa.malilib.render.GuiContext;
import net.minecraft.client.input.MouseButtonEvent;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.display.*;
import java.util.*;

public final class RawMaterialsScreen extends GuiBase {
    private static final int MAX_NODES = 6000;
    record Part(ItemStack item, long count) {
        Part plus(Part other) { return new Part(item, Math.addExact(count, other.count)); }
    }
    record Recipe(int output, List<Part> inputs) {}
    static final class Node {
        final Part requested;
        final Recipe recipe;
        private final List<Node> children;
        private Part part;
        Node(Part requested,List<Node> children){ this(requested, children, null); }
        Node(Part requested,List<Node> children,Recipe recipe){
            this.requested=requested;
            this.part=requested;
            this.children=children;
            this.recipe=recipe;
        }
        Part part(){return part;}
        List<Node> children(){return children;}
    }
    private record Row(Part part, String name, long available) {
        long missing() { return Math.max(0, part.count() - available); }
    }

    private static final String[] COLUMNS = {"item", "total", "missing", "available"};

    private static String columnLabel(int column) {
        return fi.dy.masa.malilib.util.StringUtils.translate("litematica.gui.label.material_list.title." + COLUMNS[column]);
    }
    private static final int ROW_HEIGHT = 22;
    private final MaterialListBase materials;
    private final List<Node> roots = new ArrayList<>();
    private final Set<Node> collapsed = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<InventoryComparator.Key, Part> totals = new LinkedHashMap<>();
    private final Map<InventoryComparator.Key, Long> available = new HashMap<>();
    private final List<StorageMaterialScreen.ColumnButton> headers = new ArrayList<>();
    private final GuiScrollBar scrollbar = new GuiScrollBar();
    private final RecipeGraph graph = new RecipeGraph();
    private List<Row> rows = List.of();
    private String query = "";
    private boolean tree;
    private boolean missingOnly;
    private boolean descending = true;
    private int sort = 1;
    private int contentY;
    private long resourceGeneration = -1;
    private int budget = MAX_NODES;
    private boolean limited;

    public RawMaterialsScreen(Screen parent, MaterialListBase materials) {
        setParent(parent);
        this.materials = materials;
        title = tr("raw.title");
        useTitleHierarchy = false;
        var recipes = new HashMap<net.minecraft.world.item.Item, List<Recipe>>();
        if (mc.player != null && mc.level != null) {
            var context = SlotDisplayContext.fromLevel(mc.level);
            for (var collection : mc.player.getRecipeBook().getCollections()) {
                for (var entry : collection.getRecipes()) {
                    var slots = switch (entry.display()) {
                        case ShapedCraftingRecipeDisplay shaped -> shaped.ingredients();
                        case ShapelessCraftingRecipeDisplay shapeless -> shapeless.ingredients();
                        case FurnaceRecipeDisplay furnace -> List.of(furnace.ingredient());
                        default -> List.<SlotDisplay>of();
                    };
                    if (slots.isEmpty()) continue;
                    var output = entry.resultItems(context);
                    if (output.size() != 1 || output.getFirst().isEmpty()) continue;
                    var inputs = new LinkedHashMap<InventoryComparator.Key, Part>();
                    boolean valid = true;
                    for (var slot : slots) {
                        if (slot instanceof SlotDisplay.Empty) continue;
                        var stack = slot.resolveForFirstStack(context);
                        if (stack.isEmpty()) { valid = false; break; }
                        inputs.merge(new InventoryComparator.Key(stack), new Part(stack, stack.getCount()), Part::plus);
                    }
                    if (valid && !inputs.isEmpty()) {
                        var result = output.getFirst();
                        recipes.computeIfAbsent(result.getItem(), item -> new ArrayList<>())
                                .add(new Recipe(result.getCount(), List.copyOf(inputs.values())));
                    }
                }
            }
        }
        var ignored = ((ResourceMaterialListAccess) materials).storages$ignored();
        for (var entry : materials.getMaterialsAll()) {
            if (ignored.contains(entry)) continue;
            long count = ResourceAccounting.required(entry, materials);
            if (count > 0) roots.add(expand(new Part(entry.getStack(), count), recipes, new HashSet<>()));
        }
    }

    private static Node leaf(Part part) { return new Node(part, List.of()); }

    private Node expand(Part part, Map<net.minecraft.world.item.Item, List<Recipe>> recipes,
                        Set<net.minecraft.world.item.Item> path) {
        var item = part.item().getItem();
        if (path.size() >= 16 || budget-- <= 0) {
            limited = true;
            return leaf(part);
        }
        if (!path.add(item)) return leaf(part);
        try {
            for (var recipe : recipes.getOrDefault(item, List.of())) {
                if (recipe.inputs().stream().anyMatch(input -> path.contains(input.item().getItem()))) continue;
                long batches = 1 + (part.count() - 1) / recipe.output();
                var children = new ArrayList<Node>();
                for (var input : recipe.inputs()) {
                    long count = Math.multiplyExact(batches, input.count());
                    children.add(expand(new Part(input.item(), count), recipes, path));
                }
                return new Node(part, List.copyOf(children), recipe);
            }
            return leaf(part);
        } catch (ArithmeticException overflow) {
            limited = true;
            return leaf(part);
        } finally {
            path.remove(item);
        }
    }

    static void collect(Node node, long count, Set<Node> collapsed, Map<Recipe,Long> leftovers,
                        Map<InventoryComparator.Key,Part> totals) {
        node.part=new Part(node.requested.item(),count);
        if(count==0)return;
        if(node.children.isEmpty()||collapsed.contains(node)){
            totals.merge(new InventoryComparator.Key(node.part.item()),node.part,Part::plus);
            return;
        }
        var recipe=node.recipe;
        long need=count-leftovers.getOrDefault(recipe,0L);
        long batches=need<=0 ? 0 : 1+(need-1)/recipe.output();
        leftovers.put(recipe,need<=0 ? -need : recipe.output()-1-(need-1)%recipe.output());
        for(int i=0;i<node.children.size();i++){
            collect(node.children.get(i), batches*recipe.inputs().get(i).count(),collapsed,leftovers,totals);
        }
    }

    private void updateTotals() {
        totals.clear();
        var leftovers=new IdentityHashMap<Recipe,Long>();
        for(var root:roots)collect(root,root.requested.count(),collapsed,leftovers,totals);
        updateAvailability(true);
    }

    private void updateAvailability(boolean rebuild) {
        resourceGeneration = ResourceAccounting.generation();
        if(rebuild)available.clear();
        for(var entry:totals.entrySet()){
            var part=entry.getValue();
            long count=ResourceAccounting.available(part.item(),materials);
            var prior=available.put(entry.getKey(),count);
            if(missingOnly && prior!=null && (prior>=part.count())!=(count>=part.count()))rebuild=true;
        }
        updateRows();
        if(tree&&!rebuild)graph.updateCoverage(totals,available);
        else if (tree) graph.rebuild(roots, collapsed, totals, available, missingOnly, canvasWidth(), canvasHeight(), font);
    }

    private void updateRows() {
        Comparator<Row> comparator = switch (sort) {
            case 1 -> Comparator.comparingLong(row -> row.part().count());
            case 2 -> Comparator.comparingLong(Row::missing);
            case 3 -> Comparator.comparingLong(Row::available);
            default -> Comparator.comparing(Row::name, String.CASE_INSENSITIVE_ORDER);
        };
        if (descending) comparator = comparator.reversed();
        String needle = query.strip().toLowerCase(Locale.ROOT);
        rows = totals.entrySet().stream()
                .map(e -> new Row(e.getValue(), e.getValue().item().getHoverName().getString(), available.get(e.getKey())))
                .filter(row -> !missingOnly || row.missing() > 0)
                .filter(row -> row.name().toLowerCase(Locale.ROOT).contains(needle))
                .sorted(comparator.thenComparing(Row::name))
                .toList();
        scrollbar.setMaxValue(Math.max(0, rows.size() - visibleRows()));
        scrollbar.setValue(Math.min(scrollbar.getValue(), scrollbar.getMaxValue()));
    }

    @Override public void tick() {
        super.tick();
        if (resourceGeneration != ResourceAccounting.generation()) updateAvailability(false);
    }

    @Override public void initGui() {
        super.initGui();
        headers.clear();
        var switchView = control(12, 25, tree ? "raw.flat" : "raw.tree", () -> {
            tree = !tree;
            initGui();
        });
        int x = 16 + switchView.getWidth();
        if (tree) {
            x = addToolbarControl(x, "raw.collapse", () -> {
                roots.forEach(this::collapse);
                updateTotals();
            });
            x = addToolbarControl(x, "raw.reset", () -> {
                collapsed.clear();
                updateTotals();
            });
        }
        String filterKey = "storage.filter." + missingOnly;
        boolean wrap = x + buttonWidth(filterKey) > width - 12;
        control(wrap ? 12 : x, wrap ? 47 : 25, filterKey, () -> {
            missingOnly = !missingOnly;
            initGui();
        });
        int nextY = wrap ? 72 : 50;
        if (!tree) {
            var search = new GuiTextFieldGeneric(12, nextY, width - 24, 16, font);
            search.setHint(Component.translatable("storage.search"));
            search.setValueWrapper(query);
            addTextField(search, field -> {
                query = field.getValueWrapper();
                scrollbar.setValue(0);
                updateRows();
                return true;
            });
            nextY += 20;
        }
        if (limited) {
            addLabel(12, nextY, width - 24, 12, 0xFFFFCC77, tr("raw.limited"));
            nextY += 14;
        }
        contentY = nextY;
        if (!tree) {
            for (int column = 0; column < COLUMNS.length; column++) {
                final int selected = column;
                var header = new StorageMaterialScreen.ColumnButton(columnX(column), contentY,
                        columnX(column + 1) - columnX(column) - 2);
                addButton(header, (button, mouse) -> {
                    descending = sort == selected ? !descending : selected != 0;
                    sort = selected;
                    scrollbar.setValue(0);
                    updateRows();
                    updateHeaders();
                });
                headers.add(header);
            }
            updateHeaders();
        }
        String done = "gui.done";
        int doneX = width - buttonWidth(done) - 12;
        control(doneX, height - 25, done, this::onClose);
        if (tree) {
            addLabel(12, height - 20, doneX - 20, 12, 0xFFBBBBBB,
                    font.plainSubstrByWidth(tr("raw.graph_hint"), doneX - 20));
        }
        updateTotals();
    }

    private void collapse(Node node) {
        if (!node.children().isEmpty()) {
            collapsed.add(node);
            node.children().forEach(this::collapse);
        }
    }

    private int addToolbarControl(int x, String key, Runnable action) {
        return x + control(x, 25, key, action).getWidth() + 4;
    }

    private int buttonWidth(String key) { return font.width(tr(key)) + 14; }

    private ButtonGeneric control(int x, int y, String key, Runnable action) {
        var button = new ButtonGeneric(x, y, buttonWidth(key), 20, tr(key));
        addButton(button, (b, mouse) -> action.run());
        return button;
    }

    private void updateHeaders() {
        for (int i = 0; i < headers.size(); i++) {
            headers.get(i).setDisplayString("§l" + columnLabel(i) + (sort == i ? descending ? " ▾" : " ▴" : ""));
        }
    }

    private int columnX(int column) {
        if (column == 0) return 12;
        int numberWidth = Math.clamp((width - 130) / 3, 42, 100);
        int nameWidth = Math.clamp(width - 38 - 3 * numberWidth, 74, 250);
        return 12 + nameWidth + (column - 1) * numberWidth;
    }

    private int rowsY() { return contentY + ROW_HEIGHT; }
    private int visibleRows() { return Math.max(1, (height - 32 - rowsY()) / ROW_HEIGHT); }
    private int canvasWidth() { return width - 24; }
    private int canvasHeight() { return Math.max(1, height - 32 - contentY); }

    @Override protected void drawContents(GuiContext g, int mx, int my, float delta) {
        if (tree) {
            graph.render(g, font, 12, contentY, canvasWidth(), canvasHeight(), mx, my);
            return;
        }
        scrollbar.render(g, mx, my, delta, width - 18, rowsY(), 7,
                visibleRows() * ROW_HEIGHT, rows.size() * ROW_HEIGHT);
        int start = scrollbar.getValue();
        for (int i = 0; i < visibleRows() && start + i < rows.size(); i++) {
            int y = rowsY() + i * ROW_HEIGHT;
            var row = rows.get(start + i);
            boolean hovered = mx >= 12 && mx < width - 20 && my >= y && my < y + ROW_HEIGHT;
            g.fill(12, y, width - 20, y + ROW_HEIGHT,
                    InterfaceTheme.tone(hovered ? 0xB0595959 : i % 2 == 0 ? 0xA0272727 : 0xA0101010));
            g.item(row.part().item(), 15, y + 3);
            g.text(font, font.plainSubstrByWidth(row.name(), columnX(1) - 37), 35, y + 7, 0xFFFFFFFF);
            drawCount(g, 1, y, row.part().count(), 0xFFFFFFFF);
            drawCount(g, 2, y, row.missing(), row.missing() > 0 ? 0xFFFF6666 : 0xFF77DD77);
            drawCount(g, 3, y, row.available(), 0xFFFFFFFF);
            if (hovered) {
                g.getGuiGraphics().setTooltipForNextFrame(font, List.of(row.part().item().getHoverName(),
                        Component.translatable("raw.amount", columnLabel(1), row.part().count()),
                        Component.translatable("raw.amount", columnLabel(2), row.missing()),
                        Component.translatable("raw.amount", columnLabel(3), row.available())), Optional.empty(), mx, my);
            }
        }
    }

    private void drawCount(GuiContext g, int column, int y, long count, int color) {
        String number = font.plainSubstrByWidth(Long.toString(count), columnX(column + 1) - columnX(column) - 6);
        g.text(font, number, columnX(column) + 3, y + 7, color);
    }

    private boolean onCanvas(double x, double y) {
        return x >= 12 && x < width - 12 && y >= contentY && y < height - 32;
    }

    @Override public boolean onMouseScrolled(double x, double y, double h, double v) {
        if (v != 0 && onCanvas(x, y)) {
            if (tree) graph.zoom(x - 12, y - contentY, v);
            else scrollbar.offsetValue(v > 0 ? -3 : 3);
            return true;
        }
        return super.onMouseScrolled(x, y, h, v);
    }

    @Override public boolean onMouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (tree && onCanvas(event.x(), event.y())) {
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
                graph.press();
                return true;
            }
            if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
                var node = graph.branchAt(event.x() - 12, event.y() - contentY);
                if (node != null && collapsed.add(node)) updateTotals();
                return true;
            }
        }
        if (!tree && event.button() == InputConstants.MOUSE_BUTTON_LEFT
                && scrollbar.getMaxValue() > 0 && scrollbar.wasMouseOver()) {
            scrollbar.setIsDragging(true);
            return true;
        }
        return super.onMouseClicked(event, doubleClick);
    }

    @Override public boolean onMouseDragged(MouseButtonEvent event, double dx, double dy) {
        return tree && event.button() == InputConstants.MOUSE_BUTTON_LEFT && graph.drag(dx, dy)
                || super.onMouseDragged(event, dx, dy);
    }

    @Override public boolean onMouseReleased(MouseButtonEvent event) {
        scrollbar.setIsDragging(false);
        if (tree && event.button() == InputConstants.MOUSE_BUTTON_LEFT && graph.pressed()) {
            var node = graph.release(event.x() - 12, event.y() - contentY, onCanvas(event.x(), event.y()));
            if (node != null && collapsed.remove(node)) updateTotals();
            return true;
        }
        return super.onMouseReleased(event);
    }

    @Override public boolean isPauseScreen() { return false; }

    private static String tr(String key) { return Component.translatable(key).getString(); }
}
