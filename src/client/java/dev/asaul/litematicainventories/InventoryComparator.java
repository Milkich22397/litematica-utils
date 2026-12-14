package dev.asaul.litematicainventories;

import net.minecraft.world.item.ItemStack;

public final class InventoryComparator {
    public static final class Key {
        private final ItemStack stack;

        public Key(ItemStack item) {
            stack = item.copyWithCount(1);
        }

        public ItemStack stack() {
            return stack.copy();
        }

        @Override
        public int hashCode() {
            return ItemStack.hashItemAndComponents(stack);
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key k && ItemStack.isSameItemSameComponents(stack, k.stack);
        }
    }

    public static ComparisonEngine.Amount<Key> amount(ItemStack item) {
        return new ComparisonEngine.Amount<>(
                item.isEmpty() ? null : new Key(item), item.getCount());
    }

    public static ComparisonEngine.Status strict(ItemStack expected, ItemStack actual) {
        if (expected.isEmpty())
            return actual.isEmpty() ? ComparisonEngine.Status.MATCH : ComparisonEngine.Status.EXTRA;
        if (actual.isEmpty()) return ComparisonEngine.Status.MISSING;
        if (!ItemStack.isSameItemSameComponents(expected, actual))
            return ComparisonEngine.Status.WRONG;
        if (expected.getCount() == actual.getCount()) return ComparisonEngine.Status.MATCH;
        return expected.getCount() > actual.getCount()
                ? ComparisonEngine.Status.UNDER
                : ComparisonEngine.Status.OVER;
    }
}
