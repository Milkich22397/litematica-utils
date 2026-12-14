package dev.asaul.litematicainventories;

import fi.dy.masa.litematica.materials.MaterialListBase;
import fi.dy.masa.malilib.gui.*;
import fi.dy.masa.malilib.gui.button.ButtonGeneric;
import fi.dy.masa.malilib.render.GuiContext;
import fi.dy.masa.malilib.render.RenderUtils;

import net.minecraft.client.gui.screens.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.*;

import java.util.*;

public class TrackedStoragesScreen extends StorageDashboard {
    private String filter = StorageGroups.ALL;
    private TrackedStorageStore.Key selectedStorage;
    private int tableY, scroll, totalHeight;
    private final Set<String> collapsed = new HashSet<>();

    private record Line(
            String group, TrackedStorageStore.Entry entry, int x, int y, int width, int height) {}

    private List<Line> lines = List.of();
    private List<Line> visible = List.of();
    private final Map<String, Integer> groupSizes = new HashMap<>();
    private TrackedStorageStore.Key pressedEntry;
    private boolean dragging;
    private double pressX, pressY, mouseX, mouseY;
    private long pressedAt;
    private List<TrackedStorageStore.Entry> rows = List.of();
    private long rowsRevision = -1, groupsRevision = -1;
    private String rowsServer = "", rowsPlayer = "", rowsQuery = "", rowsFilter = "";
    private List<TrackedStorageStore.Entry> layoutRows;
    private int layoutWidth;
    private boolean layoutTiles;

    private record Content(TrackedStorageStore.Entry entry, Map<String, Long> names) {}

    private final Map<TrackedStorageStore.Key, Content> contents = new HashMap<>();

    private Map<String, Long> contents(TrackedStorageStore.Entry e) {
        var cached = contents.get(e.key());
        if (cached != null && cached.entry() == e) return cached.names();
        var names = new TreeMap<String, Long>();
        if (mc.level != null)
            try {
                var items = InventoryData.decode(e.data(), e.size(), mc.level.registryAccess());
                var counts =
                        fi.dy.masa.litematica.materials.MaterialListUtils.getInventoryItemCounts(
                                new net.minecraft.world.SimpleContainer(
                                        items.toArray(ItemStack[]::new)));
                counts.object2IntEntrySet()
                        .forEach(
                                i ->
                                        names.merge(
                                                i.getKey().getStack().getHoverName().getString(),
                                                (long) i.getIntValue(),
                                                Long::sum));
            } catch (RuntimeException ignored) {
            }
        var result = Collections.unmodifiableMap(names);
        contents.put(e.key(), new Content(e, result));
        return result;
    }

    private String detail(TrackedStorageStore.Entry e) {
        String group = StorageGroups.name(e.key().server(), e.group()),
                q = query.toLowerCase(Locale.ROOT);
        if (!q.isBlank())
            for (var item : contents(e).entrySet())
                if (item.getKey().toLowerCase(Locale.ROOT).contains(q))
                    return group + " \u00b7 " + item.getKey() + " \u00d7" + item.getValue();
        return group;
    }

    public TrackedStoragesScreen(Screen parent, MaterialListBase list) {
        this(parent, list, 0, null);
    }

    protected TrackedStoragesScreen(
            Screen parent, MaterialListBase list, int initialTab, List<CacheKey> keys) {
        super(parent, list, initialTab, keys);
    }

    private int viewport() {
        return Math.max(38, height - tableY - 40);
    }

    private void layout() {
        boolean tiles = StorageSettings.INSTANCE.tileInterface;
        int listWidth = leftRight - 16;
        if (layoutRows == rows && layoutWidth == listWidth && layoutTiles == tiles) {
            updateVisible();
            return;
        }
        var result = new ArrayList<Line>();
        int y = 0;
        String server = StorageGroups.server();
        var grouped =
                rows.stream()
                        .collect(
                                java.util.stream.Collectors.groupingBy(
                                        TrackedStorageStore.Entry::group));
        groupSizes.clear();
        int gap = tiles ? 6 : 0;
        int columns = tiles ? Math.max(1, (listWidth + gap) / 120) : 1;
        int cardWidth = (listWidth - (columns - 1) * gap) / columns;
        int cardHeight = tiles ? 52 : 38;
        for (String id : StorageGroups.choices(server)) {
            if (id.equals(StorageGroups.ALL)
                    || !filter.equals(StorageGroups.ALL) && !filter.equals(id)) continue;
            var members = grouped.getOrDefault(id, List.of());
            groupSizes.put(id, members.size());
            result.add(new Line(id, null, 8, y, listWidth, 22));
            y += 22;
            if (collapsed.contains(id) || members.isEmpty()) continue;
            if (tiles) y += gap;
            for (int index = 0; index < members.size(); index++) {
                int column = index % columns;
                result.add(
                        new Line(
                                id,
                                members.get(index),
                                8 + column * (cardWidth + gap),
                                y + (index / columns) * (cardHeight + gap),
                                cardWidth,
                                cardHeight));
            }
            y += ((members.size() + columns - 1) / columns) * (cardHeight + gap);
        }
        lines = List.copyOf(result);
        layoutRows = rows;
        layoutWidth = listWidth;
        layoutTiles = tiles;
        totalHeight = y;
        updateVisible();
    }

    private void updateVisible() {
        scroll = Math.clamp(scroll, 0, Math.max(0, totalHeight - viewport()));
        int low = 0, high = lines.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (lines.get(mid).y() < scroll) low = mid + 1;
            else high = mid;
        }
        int end = low;
        while (end < lines.size()
                && lines.get(end).y() + lines.get(end).height() <= scroll + viewport()) end++;
        visible = lines.subList(low, end);
    }

    private List<Line> visibleLines() {
        return visible;
    }

    private Line hit(double x, double y) {
        if (x < 8 || x > leftRight - 8 || y < tableY || y >= tableY + viewport()) return null;
        for (var l : visibleLines())
            if (x >= l.x()
                    && x < l.x() + l.width()
                    && y >= tableY + l.y() - scroll
                    && y < tableY + l.y() - scroll + l.height()) return l;
        return null;
    }

    private void move(TrackedStorageStore.Key key, String group) {
        var e = TrackedStorageStore.get(key);
        if (e != null) {
            TrackedStorageStore.edit(key, e.label(), group);
            ResourceAccounting.tick(mc);
        }
    }

    private ButtonGeneric button(int x, int y, int w, String text, Runnable action) {
        var b = new ButtonGeneric(x, y, w, 20, font.plainSubstrByWidth(text, Math.max(10, w - 8)));
        addButton(b, (a, m) -> action.run());
        return b;
    }

    public static ItemStack icon(TrackedStorageStore.Entry e) {
        if (e.personal()) return new ItemStack(Items.ENDER_CHEST);
        String id =
                e.states().isEmpty() ? "minecraft:chest" : e.states().getFirst().split("/", 2)[0];
        var parsed = Identifier.tryParse(id);
        return parsed == null
                ? new ItemStack(Items.CHEST)
                : new ItemStack(BuiltInRegistries.BLOCK.getValue(parsed).asItem());
    }

    public static String name(TrackedStorageStore.Entry e) {
        return e.label().isBlank() ? icon(e).getHoverName().getString() : e.label();
    }

    public static String coordinates(TrackedStorageStore.Entry e) {
        if (e.personal()) return tr("storages.manager.personal");
        var coords =
                e.positions().stream()
                        .map(p -> p.getX() + ", " + p.getY() + ", " + p.getZ())
                        .reduce((a, b) -> a + " / " + b)
                        .orElse("");
        return coords + " \u00b7 " + e.key().dimension().replace("minecraft:", "");
    }

    private Object rowsLanguage, rowsRegistries;

    private void refresh() {
        String world = StorageGroups.server(), q = query.toLowerCase(Locale.ROOT);
        var player = mc.player;
        String playerId = player == null ? "" : player.getUUID().toString();
        long revision = TrackedStorageStore.revision(), organization = StorageGroups.revision();
        var language = net.minecraft.locale.Language.getInstance();
        var registries = mc.level == null ? null : mc.level.registryAccess();
        boolean context =
                rowsLanguage == language
                        && rowsRegistries == registries
                        && rowsServer.equals(world)
                        && rowsPlayer.equals(playerId);
        if (!context) contents.clear();
        rowsLanguage = language;
        rowsRegistries = registries;
        boolean same =
                context
                        && rowsRevision == revision
                        && groupsRevision == organization
                        && rowsFilter.equals(filter);
        if (same && rowsQuery.equals(q)) {
            layout();
            return;
        }
        boolean narrow = same && q.startsWith(rowsQuery);
        rowsRevision = revision;
        groupsRevision = organization;
        rowsServer = world;
        rowsPlayer = playerId;
        rowsQuery = q;
        rowsFilter = filter;
        layoutRows = null;
        var candidates = narrow ? rows : TrackedStorageStore.snapshot();
        if (!same && !contents.isEmpty()) {
            var retained = new HashSet<TrackedStorageStore.Key>();
            for (var entry : candidates) retained.add(entry.key());
            contents.keySet().retainAll(retained);
        }
        var result = candidates.stream();
        if (!narrow)
            result =
                    result.filter(
                                    e ->
                                            e.key().server().equals(world)
                                                    && (!e.personal()
                                                            || player != null
                                                                    && e.key()
                                                                            .identity()
                                                                            .equals(playerId)))
                            .filter(
                                    e ->
                                            filter.equals(StorageGroups.ALL)
                                                    || filter.equals(e.group()));
        if (!q.isEmpty())
            result =
                    result.filter(
                            e ->
                                    (name(e)
                                                            + " "
                                                            + coordinates(e)
                                                            + " "
                                                            + StorageGroups.name(world, e.group()))
                                                    .toLowerCase(Locale.ROOT)
                                                    .contains(q)
                                            || contents(e).keySet().stream()
                                                    .anyMatch(
                                                            n ->
                                                                    n.toLowerCase(Locale.ROOT)
                                                                            .contains(q)));
        if (!narrow)
            result =
                    result.sorted(
                            Comparator.comparing(TrackedStoragesScreen::name)
                                    .thenComparing(e -> e.key().identity()));
        rows = result.toList();
        layout();
    }

    private void selectStorage(TrackedStorageStore.Entry e) {
        selectedStorage = e.key();
        StringBuilder body =
                new StringBuilder(coordinates(e))
                        .append("\n")
                        .append(
                                tr(
                                        "storages.manager.filter",
                                        StorageGroups.name(e.key().server(), e.group())))
                        .append("\n")
                        .append(
                                tr(
                                        e.valid()
                                                ? "storages.manager.saved"
                                                : "storages.manager.invalid"));
        if (e.observedAt() > 0)
            body.append("\n")
                    .append(
                            tr(
                                    "dashboard.observed",
                                    Math.max(
                                            0,
                                            (System.currentTimeMillis() - e.observedAt())
                                                    / 3600000)));
        int count = 0;
        for (var item : contents(e).entrySet()) {
            if (count++ == 8) {
                body.append("\n...");
                break;
            }
            body.append("\n").append(item.getKey()).append(" x").append(item.getValue());
        }
        body.append("\n\n").append(tr("storages.groups.drag"));
        describe("storage:" + e.key().identity(), name(e), body.toString());
    }

    @Override
    protected void initStorages() {
        String server = StorageGroups.server();
        if (!StorageGroups.choices(server).contains(filter)) filter = StorageGroups.ALL;
        int w = leftRight - 16, col = (w - 4) / 2;
        String selection = StorageGroups.selection(server, null);
        button(
                "filter",
                8,
                34,
                col,
                tr("storages.manager.filter", StorageGroups.name(server, filter)),
                () -> {
                    var ids = StorageGroups.choices(server);
                    filter = ids.get((ids.indexOf(filter) + 1) % ids.size());
                    scroll = 0;
                    initGui();
                });
        button(
                        "count",
                        12 + col,
                        34,
                        col,
                        tr("storages.manager.count", StorageGroups.name(server, selection)),
                        () -> {
                            var ids = StorageGroups.choices(server);
                            String next =
                                    ids.get(
                                            (ids.indexOf(StorageGroups.selection(server, null)) + 1)
                                                    % ids.size());
                            StorageGroups.select(server, next);
                            initGui();
                        })
                .setHoverStrings(tr("storages.manager.count.help"));
        button(
                "storages.groups.manage",
                8,
                58,
                col,
                tr("storages.groups.manage"),
                () -> mc.setScreenAndShow(new StorageGroupsScreen(this)));
        button(
                "binding",
                12 + col,
                58,
                col,
                tr("storages.binding.title"),
                () ->
                        mc.setScreenAndShow(
                                new SchematicGroupsScreen(
                                        this, StorageGroups.schematicFor(materialList))));
        tableY = 84;
        refresh();
        var chosen =
                rows.stream()
                        .filter(e -> e.key().equals(selectedStorage))
                        .findFirst()
                        .orElse(rows.isEmpty() ? null : rows.getFirst());
        if (chosen != null) selectStorage(chosen);
        else {
            selectedStorage = null;
            describe("storage:none", tr("dashboard.info.title"), tr("dashboard.info.storage"));
        }
        int actionW = (railWidth - 16) / 3;
        var locate =
                button(
                        "storages.locate",
                        railX + 4,
                        34,
                        actionW,
                        tr("storages.locate"),
                        () -> {
                            var e = TrackedStorageStore.get(selectedStorage);
                            if (e != null && StorageLocator.show(e)) {
                                StorageSettings.save();
                                mc.setScreenAndShow(null);
                            }
                        });
        locate.setEnabled(chosen != null && StorageLocator.canShow(chosen));
        button(
                        "storages.edit",
                        railX + 8 + actionW,
                        34,
                        actionW,
                        tr("storages.edit"),
                        () -> {
                            if (selectedStorage != null)
                                mc.setScreenAndShow(new StorageEntryScreen(this, selectedStorage));
                        })
                .setEnabled(chosen != null);
        button(
                        "storages.remove",
                        railX + 12 + 2 * actionW,
                        34,
                        actionW,
                        tr("storages.remove"),
                        () -> {
                            var e = TrackedStorageStore.get(selectedStorage);
                            if (e != null)
                                mc.setScreenAndShow(
                                        new ConfirmScreen(
                                                yes -> {
                                                    if (yes) TrackedStorageStore.remove(e.key());
                                                    mc.setScreenAndShow(this);
                                                },
                                                Component.translatable("storages.remove"),
                                                Component.literal(
                                                        name(e) + " / " + coordinates(e))));
                        })
                .setEnabled(chosen != null);
        button(
                "scroll.up",
                8,
                height - 28,
                26,
                "<",
                () -> {
                    scroll = Math.max(0, scroll - viewport());
                    initGui();
                });
        button(
                "scroll.down",
                38,
                height - 28,
                26,
                ">",
                () -> {
                    scroll = Math.min(Math.max(0, totalHeight - viewport()), scroll + viewport());
                    initGui();
                });
        button(
                "storages.locate.clear",
                72,
                height - 28,
                Math.max(40, leftRight - 80),
                tr("storages.locate.clear"),
                StorageLocator::clear);
    }

    @Override
    protected void drawStorageBackground(GuiContext g, int mx, int my) {
        var over = hit(mx, my);
        for (var l : visibleLines()) {
            int y = tableY + l.y() - scroll;
            boolean drop = dragging && over != null && over.group().equals(l.group());
            boolean selected = l.entry() != null && l.entry().key().equals(selectedStorage);
            if (layoutTiles && l.entry() != null) {
                RenderUtils.drawOutlinedBox(
                        g,
                        l.x(),
                        y,
                        l.width(),
                        l.height(),
                        InterfaceTheme.tone(
                                selected ? 0xD0353535 : over == l ? 0xD02B2B2B : 0xC0191919),
                        InterfaceTheme.tone(
                                drop || selected
                                        ? 0xFFC0C0C0
                                        : over == l ? 0xFF808080 : 0xFF484848));
            } else {
                g.fill(
                        l.x(),
                        y,
                        l.x() + l.width(),
                        y + l.height() - 1,
                        InterfaceTheme.tone(
                                l.entry() == null
                                        ? 0xB0202020
                                        : selected ? 0xA0474747 : 0x80272727));
                if (drop)
                    g.fill(
                            l.x(),
                            y,
                            l.x() + l.width(),
                            y + l.height() - 1,
                            InterfaceTheme.tone(0x60656565));
            }
        }
    }

    @Override
    protected void drawStorages(GuiContext g, int mx, int my, float dt) {
        var hovered = hit(mx, my);
        for (var l : visibleLines()) {
            int y = tableY + l.y() - scroll;
            var e = l.entry();
            if (e == null) {
                String label =
                        (collapsed.contains(l.group()) ? "\u25B6 " : "\u25BC ")
                                + StorageGroups.name(StorageGroups.server(), l.group())
                                + " ("
                                + groupSizes.getOrDefault(l.group(), 0)
                                + ")";
                label = font.plainSubstrByWidth(label, leftRight - 28);
                g.text(font, label, 14, y + 6, 0xFFDDDDDD);
                int end = 20 + font.width(label);
                if (end < leftRight - 14)
                    g.fill(end, y + 11, leftRight - 14, y + 12, InterfaceTheme.tone(0xFF777777));
                continue;
            }
            int inset = layoutTiles ? 8 : 5;
            int x = l.x() + inset;
            int titleY = y + (layoutTiles ? 11 : 3);
            int titleWidth = l.width() - inset * 2 - 20;
            g.item(icon(e), x, layoutTiles ? y + 7 : titleY);
            g.text(
                    font,
                    font.plainSubstrByWidth(name(e), titleWidth),
                    x + 20,
                    titleY,
                    e.valid() ? 0xFFFFFFFF : 0xFF999999);
            g.text(
                    font,
                    font.plainSubstrByWidth(
                            detail(e), layoutTiles ? l.width() - inset * 2 : titleWidth),
                    layoutTiles ? x : x + 20,
                    y + (layoutTiles ? 27 : 14),
                    0xFFAAAAAA);
            g.text(
                    font,
                    font.plainSubstrByWidth(coordinates(e), l.width() - inset * 2),
                    x,
                    y + (layoutTiles ? 39 : 26),
                    0xFFCCCCCC);
            if (!dragging && mx < leftRight && hovered == l)
                g.getGuiGraphics()
                        .setTooltipForNextFrame(
                                font,
                                List.of(
                                        Component.literal(name(e)),
                                        Component.literal(coordinates(e)),
                                        Component.literal(
                                                StorageGroups.name(e.key().server(), e.group())),
                                        Component.translatable(
                                                e.valid()
                                                        ? "storages.manager.saved"
                                                        : "storages.manager.invalid"),
                                        Component.translatable("storages.groups.drag")),
                                Optional.empty(),
                                mx,
                                my);
        }
        if (dragging && pressedEntry != null && mx < leftRight - 20) {
            var e = TrackedStorageStore.get(pressedEntry);
            if (e != null) {
                g.fill(
                        mx + 8,
                        my + 8,
                        Math.min(leftRight, mx + font.width(name(e)) + 22),
                        my + 24,
                        InterfaceTheme.tone(0xDD101010));
                g.text(
                        font,
                        font.plainSubstrByWidth(name(e), Math.max(20, leftRight - mx - 18)),
                        mx + 12,
                        my + 12,
                        0xFFFFFFFF);
            }
        }
        if (rows.isEmpty() && !query.isBlank())
            g.text(font, tr("storages.manager.empty"), 12, tableY + 26, 0xFFAAAAAA);
    }

    @Override
    protected boolean storageClick(
            net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) {
            var l = hit(event.x(), event.y());
            if (l != null && l.entry() == null) {
                if (!collapsed.add(l.group())) collapsed.remove(l.group());
                layoutRows = null;
                initGui();
                return true;
            }
            if (l != null) {
                selectStorage(l.entry());
                pressedEntry = l.entry().key();
                pressX = mouseX = event.x();
                pressY = mouseY = event.y();
                pressedAt = System.nanoTime();
                dragging = false;
                return true;
            }
        }
        return false;
    }

    @Override
    protected boolean storageDrag(
            net.minecraft.client.input.MouseButtonEvent event, double dx, double dy) {
        if (pressedEntry == null) return false;
        mouseX = event.x();
        mouseY = event.y();
        if (Math.hypot(mouseX - pressX, mouseY - pressY) >= 4
                || System.nanoTime() - pressedAt >= 350_000_000L) dragging = true;
        return true;
    }

    @Override
    protected boolean storageRelease(net.minecraft.client.input.MouseButtonEvent event) {
        if (pressedEntry != null
                && event.button() == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) {
            var l = hit(event.x(), event.y());
            if (dragging && l != null) move(pressedEntry, l.group());
            pressedEntry = null;
            dragging = false;
            initGui();
            return true;
        }
        return false;
    }

    @Override
    protected boolean storageScroll(double x, double y, double v) {
        if (x < leftRight && y >= tableY && y < tableY + viewport() && v != 0) {
            int step = layoutTiles ? 58 : 38;
            scroll =
                    Math.clamp(
                            scroll + (v < 0 ? step : -step),
                            0,
                            Math.max(0, totalHeight - viewport()));
            initGui();
            return true;
        }
        return false;
    }

    @Override
    protected void storageTick() {
        if (rowsRevision != TrackedStorageStore.revision()
                || groupsRevision != StorageGroups.revision()) {
            initGui();
            return;
        }
        if (dragging && (mouseY < tableY + 14 || mouseY > tableY + viewport() - 14)) {
            int old = scroll;
            scroll =
                    Math.clamp(
                            scroll + (mouseY < tableY + 14 ? -8 : 8),
                            0,
                            Math.max(0, totalHeight - viewport()));
            if (old != scroll) initGui();
        }
    }

    @Override
    protected void cancelDrag() {
        pressedEntry = null;
        dragging = false;
    }
}
