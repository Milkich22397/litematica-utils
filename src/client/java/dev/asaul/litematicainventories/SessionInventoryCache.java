package dev.asaul.litematicainventories;

import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.selection.Box;
import fi.dy.masa.litematica.util.PositionUtils;
import fi.dy.masa.malilib.util.data.tag.CompoundData;
import fi.dy.masa.malilib.util.data.tag.converter.DataConverterNbt;
import fi.dy.masa.malilib.util.data.tag.util.DataTypeUtils;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.Map;

public final class SessionInventoryCache {
    private static final Map<CacheKey, ContainerSnapshot> CACHE = new HashMap<>();
    private static java.util.concurrent.CompletableFuture<Map<CacheKey, ContainerSnapshot>>
            LOADING = PersistentInventoryStore.loadAsync();
    private static final int EVICTION_BATCH = 128;

    private record Candidate(CacheKey key, long time) {}

    private static final java.util.Comparator<Candidate> BY_TIME =
            java.util.Comparator.comparingLong(Candidate::time);
    private static java.util.ArrayList<Candidate> oldest;

    private static void buildCandidates() {
        var heap = new java.util.PriorityQueue<Candidate>(EVICTION_BATCH, BY_TIME.reversed());
        for (var item : CACHE.entrySet()) {
            long time = item.getValue().observedAt();
            if (heap.size() == EVICTION_BATCH) {
                if (time >= heap.element().time()) continue;
                heap.remove();
            }
            heap.add(new Candidate(item.getKey(), time));
        }
        oldest = new java.util.ArrayList<>(heap);
        oldest.sort(BY_TIME);
    }

    private static void forget(CacheKey key) {
        if (oldest == null) return;
        oldest.removeIf(c -> c.key().equals(key));
        if (oldest.isEmpty()) oldest = null;
    }

    private static boolean loaded, clearedAll, loadFailed;
    private static final java.util.Set<String> clearedWorlds = new java.util.HashSet<>();
    private static final java.util.Set<CacheKey> removed = new java.util.HashSet<>();

    private static boolean loadReady(boolean wait) {
        if (loaded) return true;
        if (loadFailed) return false;
        if (!wait && (!LOADING.isDone() || LOADING.isCompletedExceptionally())) return false;
        try {
            var data =
                    wait ? LOADING.get(10, java.util.concurrent.TimeUnit.SECONDS) : LOADING.join();
            oldest = null;
            if (!clearedAll)
                data.forEach(
                        (k, v) -> {
                            if (!clearedWorlds.contains(k.server()) && !removed.contains(k))
                                CACHE.putIfAbsent(k, v);
                        });
            loaded = true;
            LOADING = null;
            removed.clear();
            clearedWorlds.clear();
            clearedAll = false;
            if (trim() || PersistentInventoryStore.hasPendingRecovery()) dirty(false);
            return true;
        } catch (Exception e) {
            if (LOADING != null && LOADING.isCompletedExceptionally()) loadFailed = true;
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            PersistentInventoryStore.error = "Cache load failed: " + e;
            return false;
        }
    }

    private SessionInventoryCache() {}

    public static boolean isRecording() {
        return StorageSettings.INSTANCE.recording;
    }

    public static void toggleRecording() {
        StorageSettings.INSTANCE.recording = !StorageSettings.INSTANCE.recording;
        StorageSettings.save();
        ContainerRecorder.recordingChanged();
        showActionBar(
                isRecording() ? "litematicainventories.enabled" : "litematicainventories.disabled");
    }

    public static void put(CacheKey key, ContainerSnapshot snapshot) {
        if (oldest != null && CACHE.containsKey(key)) forget(key);
        CACHE.put(key, snapshot);
        if (oldest != null && snapshot.observedAt() < oldest.getLast().time()) {
            var candidate = new Candidate(key, snapshot.observedAt());
            int at = java.util.Collections.binarySearch(oldest, candidate, BY_TIME);
            oldest.add(at < 0 ? -at - 1 : at, candidate);
            if (oldest.size() > EVICTION_BATCH) oldest.removeLast();
        }
        trim();
        dirty(false);
    }

    private static boolean trim() {
        int excess = CACHE.size() - StorageSettings.INSTANCE.maxEntries;
        if (excess <= 0) return false;
        var order =
                java.util.Comparator.<Map.Entry<CacheKey, ContainerSnapshot>>comparingLong(
                        e -> e.getValue().observedAt());
        if (excess > 1) {
            oldest = null;
            CACHE.entrySet().stream()
                    .sorted(order)
                    .limit(excess)
                    .map(Map.Entry::getKey)
                    .toList()
                    .forEach(CACHE::remove);
        } else if (CACHE.size() < 1024) {
            removeIndexed(CACHE.entrySet().stream().min(order).orElseThrow().getKey());
        } else {
            if (oldest == null) buildCandidates();
            CACHE.remove(oldest.removeFirst().key());
            if (oldest.isEmpty()) oldest = null;
        }
        return true;
    }

    private static ContainerSnapshot removeIndexed(CacheKey key) {
        if (oldest != null && CACHE.containsKey(key)) forget(key);
        return CACHE.remove(key);
    }

    public static void clear() {
        oldest = null;
        if (!loaded) clearedAll = true;
        CACHE.clear();
        dirty(true);
        showActionBar("litematicainventories.cleared");
    }

    private static boolean dirty;
    private static long nextWrite;

    private static void dirty(boolean immediate) {
        dirty = true;
        if (!loaded) return;
        if (immediate) {
            PersistentInventoryStore.scheduleSnapshot(new HashMap<>(CACHE));
            dirty = false;
        } else if (nextWrite == 0) nextWrite = System.currentTimeMillis() + 750;
    }

    public static void tick() {
        loadReady(false);
        if (PersistentInventoryStore.takeWriteFailure()) {
            dirty = true;
            nextWrite = System.currentTimeMillis() + 1000;
        }
        if (dirty && loaded && System.currentTimeMillis() >= nextWrite) {
            nextWrite = 0;
            dirty(true);
        }
    }

    public static void flush() {
        loadReady(false);
        if (dirty) dirty(true);
    }

    public static void shutdown() {
        if (!loadReady(true)) {
            if (dirty)
                PersistentInventoryStore.saveDelta(CACHE, clearedAll, clearedWorlds, removed);
            return;
        }
        if (dirty || PersistentInventoryStore.takeWriteFailure()) dirty(true);
        PersistentInventoryStore.awaitWrites();
    }

    public static Map<CacheKey, ContainerSnapshot> snapshot() {
        loadReady(false);
        return Map.copyOf(CACHE);
    }

    public static Map<CacheKey, ContainerSnapshot> snapshot(
            String server, String dimension, Map<String, Box> regions) {
        loadReady(false);
        record Bounds(BlockPos min, BlockPos max) {}
        var bounds =
                regions.values().stream()
                        .filter(b -> b.getPos1() != null && b.getPos2() != null)
                        .map(
                                b ->
                                        new Bounds(
                                                PositionUtils.getMinCorner(
                                                        b.getPos1(), b.getPos2()),
                                                PositionUtils.getMaxCorner(
                                                        b.getPos1(), b.getPos2())))
                        .toList();
        var result = new HashMap<CacheKey, ContainerSnapshot>();
        CACHE.forEach(
                (key, value) -> {
                    if (!key.server().equals(server) || !key.dimension().equals(dimension)) return;
                    for (var b : bounds)
                        if (inside(key.pos(), b.min(), b.max())) {
                            result.put(key, value);
                            break;
                        }
                });
        return result;
    }

    public static ContainerSnapshot get(CacheKey key) {
        loadReady(false);
        ContainerSnapshot s = CACHE.get(key);
        var c = Minecraft.getInstance();
        if (s != null
                && c.level != null
                && ClientChunks.loaded(c.level, key.pos())
                && key.server().equals(SessionContext.serverId(c))
                && key.dimension().equals(SessionContext.dimensionId(c))
                && !ContainerMenuAdapter.matchesSnapshotState(
                        s.state(), c.level.getBlockState(key.pos()))) {
            remove(key);
            return null;
        }
        return s;
    }

    public static void remove(CacheKey key) {
        if (!loaded) removed.add(key);
        if (removeIndexed(key) != null || !loaded) dirty(false);
    }

    public static void clearWorld() {
        var c = Minecraft.getInstance();
        String world = SessionContext.serverId(c);
        if (!loaded) clearedWorlds.add(world);
        oldest = null;
        CACHE.keySet().removeIf(k -> k.server().equals(world));
        dirty(true);
    }

    public static void clearContainer() {
        var o = ContainerRecorder.active();
        if (o != null)
            for (var p : o.adapter.halves()) remove(new CacheKey(o.server, o.dimension, p));
    }

    public static int removeOlderThan(long hours) {
        if (hours < 1 || hours > 876000) return 0;
        if (!loadReady(true)) return 0;
        long cutoff = System.currentTimeMillis() - hours * 3600000L;
        var keys =
                CACHE.entrySet().stream()
                        .filter(
                                e ->
                                        e.getValue().observedAt() > 0
                                                && e.getValue().observedAt() < cutoff)
                        .map(Map.Entry::getKey)
                        .toList();
        keys.forEach(SessionInventoryCache::remove);
        flush();
        return keys.size();
    }

    public static int size() {
        loadReady(false);
        return CACHE.size();
    }

    public static InjectionResult injectInto(
            LitematicaSchematic schematic,
            Map<String, Box> subRegions,
            String server,
            String dimension) {
        return injectInto(schematic, subRegions, server, dimension, snapshot());
    }

    public static InjectionResult injectInto(
            LitematicaSchematic schematic,
            Map<String, Box> subRegions,
            String server,
            String dimension,
            Map<CacheKey, ContainerSnapshot> source) {
        int candidates = 0;
        int injected = 0;

        for (Map.Entry<CacheKey, ContainerSnapshot> cacheEntry : source.entrySet()) {
            CacheKey key = cacheEntry.getKey();
            if (!key.server().equals(server) || !key.dimension().equals(dimension)) {
                continue;
            }

            for (Map.Entry<String, Box> regionEntry : subRegions.entrySet()) {
                Box box = regionEntry.getValue();
                if (box.getPos1() == null || box.getPos2() == null) continue;
                BlockPos min = PositionUtils.getMinCorner(box.getPos1(), box.getPos2());
                BlockPos max = PositionUtils.getMaxCorner(box.getPos1(), box.getPos2());
                if (!inside(key.pos(), min, max)) {
                    continue;
                }

                if (schematic.getSubRegionContainer(regionEntry.getKey()) == null) continue;
                candidates++;
                BlockPos relativePos = key.pos().subtract(min);
                BlockState savedState =
                        schematic
                                .getSubRegionContainer(regionEntry.getKey())
                                .get(relativePos.getX(), relativePos.getY(), relativePos.getZ());
                ContainerSnapshot snapshot = cacheEntry.getValue();
                if (!savedState.hasBlockEntity()
                        || !ContainerMenuAdapter.matchesSnapshotState(
                                snapshot.state(), savedState)) {
                    continue;
                }

                Map<BlockPos, CompoundData> blockEntities =
                        schematic.getBlockEntityMapForRegion(regionEntry.getKey());
                if (blockEntities == null) continue;
                CompoundData existingData = blockEntities.get(relativePos);
                if (snapshot.stale()
                        || snapshot.dataVersion() != LitematicaSchematic.MINECRAFT_DATA_VERSION)
                    continue;
                var detached = snapshot.blockEntityData();
                CompoundData cachedData = DataConverterNbt.fromVanillaCompound(detached);
                CompoundData data = existingData == null ? new CompoundData() : existingData.copy();
                if (existingData == null) data.putString("id", detached.getStringOr("id", ""));
                data.remove("LootTable");
                data.remove("LootTableSeed");
                CompoundData observation = new CompoundData();
                observation.putInt("Schema", 1);
                observation.putInt("Size", snapshot.slots());
                observation.putLong("Observed", snapshot.observedAt());
                observation.putInt("DataVersion", snapshot.dataVersion());
                observation.putBoolean("Complete", true);
                data.put(InventoryData.OBSERVATION, observation);
                cachedData.getData("Items").ifPresent(items -> data.put("Items", items.copy()));
                DataTypeUtils.writeBlockPosToTag(relativePos, data);
                blockEntities.put(relativePos, data);
                injected++;
            }
        }

        InjectionResult result = new InjectionResult(injected, candidates);
        showActionBar(
                Component.translatable("litematicainventories.injected", injected, candidates));
        return result;
    }

    private static boolean inside(BlockPos pos, BlockPos min, BlockPos max) {
        return pos.getX() >= min.getX()
                && pos.getX() <= max.getX()
                && pos.getY() >= min.getY()
                && pos.getY() <= max.getY()
                && pos.getZ() >= min.getZ()
                && pos.getZ() <= max.getZ();
    }

    private static void showActionBar(String translationKey) {
        showActionBar(Component.translatable(translationKey));
    }

    private static void showActionBar(Component message) {
        Minecraft client = Minecraft.getInstance();
        if (client.player != null) {
            client.player.sendOverlayMessage(message);
        }
    }

    public record InjectionResult(int injected, int candidates) {}
}
