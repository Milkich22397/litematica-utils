package dev.asaul.litematicainventories;

import java.util.*;

public final class ComparisonEngine {
    public record Amount<K>(K key, long count) {}

    public record Totals(long expected, long actual, long missing, long extra) {}

    public enum Status {
        MATCH,
        MISSING,
        EXTRA,
        WRONG,
        UNDER,
        OVER,
        UNKNOWN
    }

    public static <K> Status strict(Amount<K> expected, Amount<K> actual) {
        if (expected == null || actual == null) return Status.UNKNOWN;
        if (expected.count == 0 && actual.count == 0) return Status.MATCH;
        if (expected.count == 0) return Status.EXTRA;
        if (actual.count == 0) return Status.MISSING;
        if (!Objects.equals(expected.key, actual.key)) return Status.WRONG;
        if (expected.count == actual.count) return Status.MATCH;
        return expected.count > actual.count ? Status.UNDER : Status.OVER;
    }

    public static <K> Map<K, Long> counts(List<Amount<K>> slots) {
        Map<K, Long> result = new LinkedHashMap<>();
        for (var slot : slots) {
            if (slot != null && slot.count > 0) result.merge(slot.key, slot.count, Math::addExact);
        }
        return result;
    }

    public static <K> Map<K, Totals> aggregate(List<Amount<K>> expected, List<Amount<K>> actual) {
        var expectedCounts = counts(expected);
        var actualCounts = counts(actual);
        Set<K> keys = new LinkedHashSet<>(expectedCounts.keySet());
        keys.addAll(actualCounts.keySet());

        Map<K, Totals> result = new LinkedHashMap<>();
        for (K key : keys) {
            long required = expectedCounts.getOrDefault(key, 0L);
            long available = actualCounts.getOrDefault(key, 0L);
            long missing = Math.max(0, required - available);
            long extra = Math.max(0, available - required);
            result.put(key, new Totals(required, available, missing, extra));
        }
        return result;
    }
}
