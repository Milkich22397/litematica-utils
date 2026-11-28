package dev.asaul.litematicainventories;

import dev.asaul.litematicainventories.RawMaterialsScreen.Node;
import dev.asaul.litematicainventories.RawMaterialsScreen.Part;
import fi.dy.masa.malilib.render.GuiContext;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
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

    private static final class Card {
        final Node node;
        Part part;
        final boolean folded;
        final boolean ingredient;
        String quantity;
        int x;
        int y;

        Card(Node node, Part part, boolean folded, boolean ingredient) {
            this.node = node;
            this.part = part;
            this.folded = folded;
            this.ingredient = ingredient;
            this.quantity = "×" + part.count();
        }

        boolean covered;
    }

    private record Link(Card ingredient, Card output) {}

    private final List<List<Card>> columns = new ArrayList<>();
    private final List<Card> cards = new ArrayList<>();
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

    void rebuild(List<Node> roots, Set<Node> collapsed, Map<InventoryComparator.Key, Part> totals,
                 Map<InventoryComparator.Key, Long> available, boolean missingOnly, int width, int height, Font font) {
        columns.clear();
        cards.clear();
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
        for (int col = 0; col < columns.size(); col++) {
            var column = columns.get(col);
            int top = (maxRows - column.size()) * ROW_STEP / 2;
            for (int row = 0; row < column.size(); row++) {
                var card = column.get(row);
                card.x = col * (cardWidth + COLUMN_GAP);
                card.y = top + row * ROW_STEP;
                cards.add(card);
            }
        }
        if (previousWidth == 0) {
            zoom = Math.clamp(Math.min((double)(width - 2 * PADDING) / graphWidth,
                    (double)(height - 2 * PADDING) / graphHeight), .55, 1.15);
            offsetX = Math.max(PADDING, (width - graphWidth * zoom) / 2);
            offsetY = Math.max(PADDING, (height - graphHeight * zoom) / 2);
        } else {
            offsetX += (width - previousWidth) / 2.0;
            offsetY += (height - previousHeight) / 2.0;
        }
        previousWidth = width;
        previousHeight = height;
    }

    private static int depth(Node node) {
        int depth = 0;
        for (var child : node.children()) depth = Math.max(depth, 1 + depth(child));
        return depth;
    }

    private Card add(Node node, int column, Set<Node> collapsed, Map<InventoryComparator.Key, Part> totals,
                     Map<InventoryComparator.Key, Long> available, boolean missingOnly,
                     Map<InventoryComparator.Key, Card> leaves) {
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
                    card = new Card(null, part, false, true);
                    card.covered = stock >= total.count();
                    leaves.put(key, card);
                    columns.getFirst().add(card);
                } else {
                    card.part = new Part(card.part.item(), Math.addExact(card.part.count(), part.count()));
                    card.quantity = "×" + card.part.count();
                }
                return card;
            }
            var card = new Card(node, part, true, true);
            card.covered = stock >= total.count();
            columns.get(column).add(card);
            return card;
        }
        var card = new Card(node, part, false, false);
        columns.get(column).add(card);
        for (var child : node.children()) {
            var input = add(child, column - 1, collapsed, totals, available, missingOnly, leaves);
            if (input != null) links.add(new Link(input, card));
        }
        return card;
    }

    void render(GuiContext g, Font font, int left, int top, int width, int height, int mouseX, int mouseY) {
        g.fill(left, top, left + width, top + height, InterfaceTheme.tone(0x8C0C0C0C));
        boolean inside = mouseX >= left && mouseX < left + width && mouseY >= top && mouseY < top + height;
        Card hovered = inside && !dragged ? cardAt(mouseX - left, mouseY - top) : null;
        double minX = -offsetX / zoom;
        double maxX = (width - offsetX) / zoom;
        double minY = -offsetY / zoom;
        double maxY = (height - offsetY) / zoom;
        g.enableScissor(left, top, left + width, top + height);
        var pose = g.pose();
        pose.pushMatrix().translate((float)(left + offsetX), (float)(top + offsetY)).scale((float)zoom);
        try {
            for (var link : links) {
                var input = link.ingredient();
                var output = link.output();
                int x1 = input.x + cardWidth;
                int x2 = output.x;
                int y1 = input.y + CARD_HEIGHT / 2;
                int y2 = output.y + CARD_HEIGHT / 2;
                if (x2 < minX || x1 > maxX || Math.max(y1, y2) < minY || Math.min(y1, y2) > maxY) continue;
                pose.pushMatrix().translate(x1, y1).rotate((float)Math.atan2(y2 - y1, x2 - x1));
                g.fill(0, 0, (int)Math.ceil(Math.hypot(x2 - x1, y2 - y1)), 1,
                        input == hovered || output == hovered ? 0xFFC7D4C8 : 0x90767676);
                pose.popMatrix();
            }
            g.nextStratum();
            for (var card : cards) {
                int x = card.x;
                int y = card.y;
                if (x + cardWidth < minX || x > maxX || y + CARD_HEIGHT < minY || y > maxY) continue;
                g.fill(x, y, x + cardWidth, y + CARD_HEIGHT, InterfaceTheme.tone(card == hovered ? 0xFF404040 : 0xF8202020));
                int border = card.covered ? 0xFF68A76B : card.folded ? 0xFFD1AB64
                        : card.ingredient ? 0xFF666666 : InterfaceTheme.tone(0xFF999999);
                g.outline(x, y, cardWidth, CARD_HEIGHT, border);
                g.item(card.part.item(), x + 3, y + 3);
                g.text(font, card.quantity, x + 22, y + 7, card.covered ? 0xFF8EDF93 : 0xFFF2F2F2);
            }
        } finally {
            pose.popMatrix();
            g.disableScissor();
        }
        if (hovered != null) {
            var lines = new ArrayList<Component>();
            lines.add(Component.literal(hovered.part.item().getHoverName().getString() + " " + hovered.quantity));
            if (hovered.node != null) lines.add(Component.translatable(hovered.folded ? "raw.expand_hint" : "raw.fold_hint"));
            g.getGuiGraphics().setTooltipForNextFrame(font, lines, Optional.empty(), mouseX, mouseY);
        }
    }

    private Card cardAt(double x, double y) {
        double gx = (x - offsetX) / zoom;
        double gy = (y - offsetY) / zoom;
        for (var card : cards) {
            if (gx >= card.x && gx < card.x + cardWidth && gy >= card.y && gy < card.y + CARD_HEIGHT) return card;
        }
        return null;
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

    boolean pressed() { return pressed; }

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
