package dev.asaul.litematicainventories;

import dev.asaul.litematicainventories.RawMaterialsScreen.Node;
import dev.asaul.litematicainventories.RawMaterialsScreen.Part;

import fi.dy.masa.malilib.render.GuiContext;

import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

final class RecipeGraph {
    private static final int CARD_HEIGHT = 22;
    private static final int ROW_STEP = 29;
    private static final int COLUMN_GAP = 36;
    private static final int PADDING = 12;
    private static final int LAYOUT_SWEEPS = 6;
    private static final int MAX_SCORED_LINKS = 512;
    private static final int[] LINK_COLORS = {
        0xC09DADB9, 0xC0ABB6A2, 0xC0B9AA96, 0xC0B3A3B5, 0xC098B4B1
    };

    private static final class Card {
        final Node node;
        Part part;
        final boolean folded;
        String quantity;
        final int column;
        final List<Card> inputs = new ArrayList<>();
        final List<Card> outputs = new ArrayList<>();
        int linkColor;
        double preferredY;
        int x;
        int y;

        Card(Node node, Part part, boolean folded, int column) {
            this.node = node;
            this.part = part;
            this.folded = folded;
            this.column = column;
            this.quantity = "×" + part.count();
        }

        boolean covered;
    }

    private record Link(Card ingredient, Card output) {}

    private final List<List<Card>> columns = new ArrayList<>();
    private final List<Link> links = new ArrayList<>();
    private int cardWidth;
    private double offsetX;
    private double offsetY;
    private double zoom = 1;
    private int previousWidth;
    private int previousHeight;
    private boolean pressed;
    private boolean dragged;
    private double dragX;
    private double dragY;

    private long rebuilds;

    long rebuildCount() {
        return rebuilds;
    }

    void rebuild(
            List<Node> roots,
            Set<Node> collapsed,
            Map<InventoryComparator.Key, Part> totals,
            Map<InventoryComparator.Key, Long> available,
            boolean missingOnly,
            int width,
            int height,
            Font font) {
        rebuilds++;
        columns.clear();
        links.clear();
        var leaves = new LinkedHashMap<InventoryComparator.Key, Card>();
        int depth = 0;
        for (var root : roots) depth = Math.max(depth, depth(root));
        for (int i = 0; i <= depth; i++) columns.add(new ArrayList<>());
        for (var root : roots) {
            add(root, depth, collapsed, totals, available, missingOnly, leaves);
        }
        cardWidth = 60;
        int maxRows = 1;
        for (var column : columns) {
            maxRows = Math.max(maxRows, column.size());
            for (var card : column) cardWidth = Math.max(cardWidth, 26 + font.width(card.quantity));
        }
        int graphWidth = columns.size() * (cardWidth + COLUMN_GAP) - COLUMN_GAP;
        int graphHeight = (maxRows - 1) * ROW_STEP + CARD_HEIGHT;
        arrangeCards(maxRows);
        if (previousWidth == 0) {
            zoom =
                    Math.clamp(
                            Math.min(
                                    (double) (width - 2 * PADDING) / graphWidth,
                                    (double) (height - 2 * PADDING) / graphHeight),
                            .55,
                            1.15);
            offsetX = Math.max(PADDING, (width - graphWidth * zoom) / 2);
            offsetY = Math.max(PADDING, (height - graphHeight * zoom) / 2);
        } else {
            offsetX += (width - previousWidth) / 2.0;
            offsetY += (height - previousHeight) / 2.0;
        }
        previousWidth = width;
        previousHeight = height;
    }

    private void arrangeCards(int maxRows) {
        columns.getFirst().sort(Comparator.comparing(card -> card.outputs.isEmpty()));
        for (var column : columns) {
            for (int row = 0; row < column.size(); row++) {
                var card = column.get(row);
                card.x = card.column * (cardWidth + COLUMN_GAP);
                card.linkColor = LINK_COLORS[(row + card.column) % LINK_COLORS.length];
            }
            positionRows(column, maxRows);
        }

        if (links.size() < 2) return;
        int sampleSize = Math.min(links.size(), MAX_SCORED_LINKS);
        var sample = new ArrayList<Link>(sampleSize);
        for (int i = 0; i < sampleSize; i++)
            sample.add(links.get((int) ((long) i * links.size() / sampleSize)));
        var best = columns.stream().map(List::copyOf).toList();
        int bestCrossings = countCrossings(sample);
        for (int pass = 0; pass < LAYOUT_SWEEPS && bestCrossings > 0; pass++) {
            boolean towardRaw = pass % 2 == 0;
            for (int step = 0; step < columns.size(); step++) {
                int col = towardRaw ? columns.size() - 1 - step : step;
                var column = columns.get(col);
                for (var card : column) {
                    var neighbors = towardRaw ? card.outputs : card.inputs;
                    if (neighbors.isEmpty()) neighbors = towardRaw ? card.inputs : card.outputs;
                    card.preferredY = averageY(card, neighbors);
                }
                column.sort(Comparator.comparingDouble(card -> card.preferredY));
                positionRows(column, maxRows);
            }
            int crossings = countCrossings(sample);
            if (crossings < bestCrossings) {
                bestCrossings = crossings;
                best = columns.stream().map(List::copyOf).toList();
            }
        }
        columns.clear();
        columns.addAll(best);
        for (var column : columns) positionRows(column, maxRows);
    }

    private static double averageY(Card card, List<Card> neighbors) {
        if (neighbors.isEmpty()) return card.column == 0 ? Double.POSITIVE_INFINITY : card.y;
        double total = 0;
        for (var neighbor : neighbors) total += neighbor.y;
        return total / neighbors.size();
    }

    private static void positionRows(List<Card> column, int maxRows) {
        int top = (maxRows - column.size()) * ROW_STEP / 2;
        for (int row = 0; row < column.size(); row++) column.get(row).y = top + row * ROW_STEP;
    }

    private int countCrossings(List<Link> sample) {
        int crossings = 0;
        for (int i = 0; i < sample.size(); i++) {
            var first = sample.get(i);
            int start = first.ingredient().x + cardWidth;
            int end = first.output().x;
            for (int j = 0; j < i; j++) {
                var second = sample.get(j);
                if (first.ingredient() == second.ingredient() || first.output() == second.output())
                    continue;
                int overlapStart = Math.max(start, second.ingredient().x + cardWidth);
                int overlapEnd = Math.min(end, second.output().x);
                if (overlapStart >= overlapEnd) continue;
                double left = linkY(first, overlapStart) - linkY(second, overlapStart);
                double right = linkY(first, overlapEnd) - linkY(second, overlapEnd);
                if (left * right < 0) crossings++;
            }
        }
        return crossings;
    }

    private double linkY(Link link, int x) {
        var input = link.ingredient();
        var output = link.output();
        int start = input.x + cardWidth;
        return input.y + (output.y - input.y) * ((double) (x - start) / (output.x - start));
    }

    private static int depth(Node node) {
        int depth = 0;
        for (var child : node.children()) depth = Math.max(depth, 1 + depth(child));
        return depth;
    }

    private Card add(
            Node node,
            int column,
            Set<Node> collapsed,
            Map<InventoryComparator.Key, Part> totals,
            Map<InventoryComparator.Key, Long> available,
            boolean missingOnly,
            Map<InventoryComparator.Key, Card> leaves) {
        if (node.part().count() == 0) return null;
        boolean leaf = node.children().isEmpty();
        boolean folded = collapsed.contains(node);
        Part part = node.part();
        if (leaf || folded) {
            var key = new InventoryComparator.Key(part.item());
            Part total = totals.get(key);
            long stock = available.getOrDefault(key, 0L);
            if (missingOnly && stock >= total.count()) return null;
            if (leaf) {
                var card = leaves.get(key);
                if (card == null) {
                    card = new Card(null, part, false, 0);
                    card.covered = stock >= total.count();
                    leaves.put(key, card);
                    columns.getFirst().add(card);
                } else {
                    card.part = card.part.plus(part);
                    card.quantity = "×" + card.part.count();
                }
                return card;
            }
            var card = new Card(node, part, true, column);
            card.covered = stock >= total.count();
            columns.get(column).add(card);
            return card;
        }
        var card = new Card(node, part, false, column);
        columns.get(column).add(card);
        for (var child : node.children()) {
            var input = add(child, column - 1, collapsed, totals, available, missingOnly, leaves);
            if (input != null) {
                links.add(new Link(input, card));
                input.outputs.add(card);
                card.inputs.add(input);
            }
        }
        return card;
    }

    void updateCoverage(
            Map<InventoryComparator.Key, Part> totals,
            Map<InventoryComparator.Key, Long> available) {
        for (var column : columns)
            for (var card : column) {
                if (card.node != null && !card.folded) continue;
                var key = new InventoryComparator.Key(card.part.item());
                card.covered = available.getOrDefault(key, 0L) >= totals.get(key).count();
            }
    }

    void render(
            GuiContext g,
            Font font,
            int left,
            int top,
            int width,
            int height,
            int mouseX,
            int mouseY) {
        g.fill(left, top, left + width, top + height, InterfaceTheme.tone(0x8C0C0C0C));
        boolean inside =
                mouseX >= left && mouseX < left + width && mouseY >= top && mouseY < top + height;
        Card hovered = inside && !dragged ? cardAt(mouseX - left, mouseY - top) : null;
        double minX = -offsetX / zoom;
        double maxX = (width - offsetX) / zoom;
        double minY = -offsetY / zoom;
        double maxY = (height - offsetY) / zoom;
        g.enableScissor(left, top, left + width, top + height);
        var pose = g.pose();
        pose.pushMatrix()
                .translate((float) (left + offsetX), (float) (top + offsetY))
                .scale((float) zoom);
        try {
            for (var link : links) {
                var input = link.ingredient();
                var output = link.output();
                int x1 = input.x + cardWidth;
                int x2 = output.x;
                int y1 = input.y + CARD_HEIGHT / 2;
                int y2 = output.y + CARD_HEIGHT / 2;
                if (x2 < minX || x1 > maxX || Math.max(y1, y2) < minY || Math.min(y1, y2) > maxY)
                    continue;
                pose.pushMatrix().translate(x1, y1).rotate((float) Math.atan2(y2 - y1, x2 - x1));
                int color = input.linkColor;
                if (input == hovered || output == hovered) color |= 0xFF000000;
                else if (hovered != null) color = (color & 0x00FFFFFF) | 0x56000000;
                g.fill(0, 0, (int) Math.ceil(Math.hypot(x2 - x1, y2 - y1)), 1, color);
                pose.popMatrix();
            }
            g.nextStratum();
            for (var column : columns) {
                if (column.isEmpty()) continue;
                int x = column.getFirst().x;
                if (x + cardWidth < minX || x > maxX) continue;
                for (var card : column) {
                    int y = card.y;
                    if (y + CARD_HEIGHT < minY) continue;
                    if (y > maxY) break;
                    g.fill(
                            x,
                            y,
                            x + cardWidth,
                            y + CARD_HEIGHT,
                            InterfaceTheme.tone(card == hovered ? 0xFF404040 : 0xF8202020));
                    int border =
                            card.covered
                                    ? 0xFF68A76B
                                    : card.folded
                                            ? 0xFFD1AB64
                                            : card.node == null
                                                    ? 0xFF666666
                                                    : InterfaceTheme.tone(0xFF999999);
                    g.outline(x, y, cardWidth, CARD_HEIGHT, border);
                    g.item(card.part.item(), x + 3, y + 3);
                    g.text(
                            font,
                            card.quantity,
                            x + 22,
                            y + 7,
                            card.covered ? 0xFF8EDF93 : 0xFFF2F2F2);
                }
            }
        } finally {
            pose.popMatrix();
            g.disableScissor();
        }
        if (hovered != null) {
            var lines = new ArrayList<Component>();
            lines.add(
                    Component.literal(
                            hovered.part.item().getHoverName().getString()
                                    + " "
                                    + hovered.quantity));
            if (hovered.node != null)
                lines.add(
                        Component.translatable(
                                hovered.folded ? "raw.expand_hint" : "raw.fold_hint"));
            g.getGuiGraphics()
                    .setTooltipForNextFrame(font, lines, Optional.empty(), mouseX, mouseY);
        }
    }

    private Card cardAt(double x, double y) {
        double gx = (x - offsetX) / zoom;
        double gy = (y - offsetY) / zoom;
        int col = (int) Math.floor(gx / (cardWidth + COLUMN_GAP));
        if (col < 0 || col >= columns.size()) return null;
        var column = columns.get(col);
        if (column.isEmpty()) return null;
        int row = (int) Math.floor((gy - column.getFirst().y) / ROW_STEP);
        if (row < 0 || row >= column.size()) return null;
        var card = column.get(row);
        return gx < card.x + cardWidth && gy < card.y + CARD_HEIGHT ? card : null;
    }

    Node branchAt(double x, double y) {
        var card = cardAt(x, y);
        return card == null ? null : card.node;
    }

    void zoom(double x, double y, double scroll) {
        double next = Math.clamp(zoom * Math.pow(1.18, scroll), .25, 3);
        offsetX = x - (x - offsetX) * next / zoom;
        offsetY = y - (y - offsetY) * next / zoom;
        zoom = next;
    }

    boolean pressed() {
        return pressed;
    }

    void press() {
        pressed = true;
        dragged = false;
        dragX = 0;
        dragY = 0;
    }

    boolean drag(double dx, double dy) {
        if (!pressed) return false;
        dragX += dx;
        dragY += dy;
        if (dragged || Math.hypot(dragX, dragY) >= 3) {
            offsetX += dragX;
            offsetY += dragY;
            dragX = 0;
            dragY = 0;
            dragged = true;
        }
        return true;
    }

    Node release(double x, double y, boolean inside) {
        boolean click = inside && !dragged;
        pressed = false;
        dragged = false;
        return click ? branchAt(x, y) : null;
    }
}
