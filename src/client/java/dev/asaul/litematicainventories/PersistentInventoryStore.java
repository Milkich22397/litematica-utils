package dev.asaul.litematicainventories;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;

import org.slf4j.LoggerFactory;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public final class PersistentInventoryStore {
    private static final ScheduledExecutorService IO =
            Executors.newSingleThreadScheduledExecutor(
                    r -> {
                        Thread t = new Thread(r, "StoragePreview-cache");
                        t.setDaemon(true);
                        return t;
                    });
    private static ScheduledFuture<?> pending;
    private static final Path FILE = StorageSettings.DIRECTORY.resolve("containers.nbt");
    public static volatile String error = "";
    private static final long LIMIT = 256L * 1024 * 1024;
    private static volatile List<Path> replayed = List.of();
    private static volatile String committed = "";

    static boolean hasPendingRecovery() {
        return !replayed.isEmpty();
    }

    private static final java.util.concurrent.atomic.AtomicBoolean writeFailed =
            new java.util.concurrent.atomic.AtomicBoolean();

    public static boolean takeWriteFailure() {
        return writeFailed.getAndSet(false);
    }

    public static java.util.concurrent.CompletableFuture<Map<CacheKey, ContainerSnapshot>>
            loadAsync() {
        return java.util.concurrent.CompletableFuture.supplyAsync(
                PersistentInventoryStore::load, IO);
    }

    public static Map<CacheKey, ContainerSnapshot> load() {
        try {
            String[] marker = {""};
            var cache =
                    SafeNbt.read(
                            FILE,
                            LIMIT,
                            root -> {
                                var result = decode(root);
                                marker[0] = root.getStringOr("AppliedDelta", "");
                                if (!marker[0].isEmpty()) deltaTime(marker[0]);
                                return result;
                            });
            committed = marker[0];
            replayed = List.of();
            if (cache == null) cache = new HashMap<>();
            if (SafeNbt.recovered(FILE)) error = "Recovered cache backup";
            if (Files.isDirectory(FILE.getParent())) {
                try (var files = Files.list(FILE.getParent())) {
                    var pendingFiles =
                            files.filter(
                                            p ->
                                                    p.getFileName()
                                                            .toString()
                                                            .matches(
                                                                    "containers-delta-[0-9]+-[a-f0-9-]+[.]nbt"))
                                    .sorted(
                                            Comparator.comparingLong(
                                                    p -> deltaTime(p.getFileName().toString())))
                                    .toList();
                    if (pendingFiles.size() > 256)
                        throw new IllegalArgumentException("Too many pending changes");
                    long latest = committed.isEmpty() ? -1 : deltaTime(committed);
                    for (var file : pendingFiles) {
                        String name = file.getFileName().toString();
                        long time = deltaTime(name);
                        if (time <= latest) {
                            if (!committed.isEmpty()
                                    && (time < deltaTime(committed) || name.equals(committed)))
                                continue;
                            throw new IllegalArgumentException("Ambiguous pending change order");
                        }
                        latest = time;
                        var delta = InventoryFrames.read(file, LIMIT);
                        if (!(delta.get("ClearAll") instanceof ByteTag)
                                || !(delta.get("Worlds") instanceof ListTag)
                                || !(delta.get("Removed") instanceof ListTag))
                            throw new IllegalArgumentException("Incomplete delta");
                        var updates = decode(delta);
                        if (delta.getBooleanOr("ClearAll", false)) cache.clear();
                        for (var world : delta.getListOrEmpty("Worlds")) {
                            String server = world.asString().orElseThrow();
                            cache.keySet().removeIf(k -> k.server().equals(server));
                        }
                        for (var raw : delta.getListOrEmpty("Removed"))
                            cache.remove(key((CompoundTag) raw));
                        cache.putAll(updates);
                        if (cache.size() > 200000)
                            throw new IllegalArgumentException("Oversized pending cache");
                    }
                    replayed = pendingFiles;
                }
            }
            return cache;
        } catch (Exception e) {
            error = "Cannot read cache: " + e.getMessage();
            SafeNbt.reportFailure();
            LoggerFactory.getLogger("StoragePreview").error(error, e);
            throw new CompletionException(e);
        }
    }

    static long deltaTime(String name) {
        if (!name.matches("containers-delta-[0-9]+-[a-f0-9-]+[.]nbt"))
            throw new IllegalArgumentException("Invalid delta name");
        return Long.parseLong(name.split("-")[2]);
    }

    private static CacheKey key(CompoundTag e) {
        String world = e.getStringOr("World", ""), dimension = e.getStringOr("Dimension", "");
        if (world.isBlank() || dimension.isBlank() || !(e.get("Pos") instanceof LongTag))
            throw new IllegalArgumentException("Invalid cache key");
        return new CacheKey(world, dimension, BlockPos.of(e.getLongOr("Pos", 0)));
    }

    static Map<CacheKey, ContainerSnapshot> decode(CompoundTag root) {
        return parse(root, true);
    }

    private static Map<CacheKey, ContainerSnapshot> parse(CompoundTag root, boolean materialize) {
        if (root.getIntOr("Schema", 0) != 1
                || !(root.get("Entries") instanceof ListTag list)
                || list.size() > 200000)
            throw new IllegalArgumentException("Invalid cache schema or entries");
        Map<CacheKey, ContainerSnapshot> result = new HashMap<>();
        for (Tag raw : list) {
            if (!(raw instanceof CompoundTag e))
                throw new IllegalArgumentException("Invalid cache entry");
            int slots = e.getIntOr("Size", 0);
            var data = e.getCompoundOrEmpty("Data");
            if (slots < 1
                    || slots > 54
                    || !(data.get("Items") instanceof ListTag)
                    || e.getStringOr("Block", "").isBlank()
                    || e.getStringOr("State", "").isBlank())
                throw new IllegalArgumentException("Invalid inventory");
            var key = key(e);
            if (result.containsKey(key)) throw new IllegalArgumentException("Duplicate cache key");
            result.put(key, materialize ? decodeSnapshot(e, slots, data) : null);
        }
        return result;
    }

    static void saveDelta(
            Map<CacheKey, ContainerSnapshot> updates,
            boolean clearAll,
            Set<String> worlds,
            Set<CacheKey> removed) {
        try {
            Files.createDirectories(FILE.getParent());
            long now = System.currentTimeMillis();
            if (!committed.isEmpty())
                now = Math.max(now, Math.incrementExact(deltaTime(committed)));
            try (var files = Files.list(FILE.getParent())) {
                var prior =
                        files.map(p -> p.getFileName().toString())
                                .filter(
                                        n ->
                                                n.startsWith("containers-delta-")
                                                        && n.endsWith(".nbt"))
                                .limit(256)
                                .toList();
                if (prior.size() >= 256)
                    throw new java.io.IOException("Pending cache limit reached");
                for (String name : prior) now = Math.max(now, Math.incrementExact(deltaTime(name)));
            }
            Path file =
                    FILE.resolveSibling(
                            "containers-delta-" + now + "-" + UUID.randomUUID() + ".nbt");
            var tag = encode(updates);
            tag.putBoolean("ClearAll", clearAll);
            var cleared = new ListTag();
            for (String server : worlds) cleared.add(StringTag.valueOf(server));
            tag.put("Worlds", cleared);
            var deleted = new ListTag();
            for (var key : removed) {
                var e = new CompoundTag();
                e.putString("World", key.server());
                e.putString("Dimension", key.dimension());
                e.putLong("Pos", key.pos().asLong());
                deleted.add(e);
            }
            tag.put("Removed", deleted);
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            NbtIo.writeCompressed(tag, temp);
            parse(InventoryFrames.read(temp, LIMIT), false);
            SafeNbt.sync(temp);
            replace(temp, file);
        } catch (Exception e) {
            error = "Cannot save pending cache changes: " + e.getMessage();
            LoggerFactory.getLogger("StoragePreview").error(error, e);
        }
    }

    static ContainerSnapshot decodeSnapshot(CompoundTag entry, int slots, CompoundTag data) {
        return new ContainerSnapshot(
                entry.getStringOr("Block", ""),
                entry.getStringOr("State", ""),
                slots,
                entry.getLongOr("Observed", 0),
                entry.getIntOr("DataVersion", 0),
                data);
    }

    public static CompoundTag encode(Map<CacheKey, ContainerSnapshot> cache) {
        CompoundTag root = new CompoundTag();
        root.putInt("Schema", 1);
        ListTag entries = new ListTag();
        cache.forEach(
                (k, s) -> {
                    CompoundTag e = new CompoundTag();
                    e.putString("World", k.server());
                    e.putString("Dimension", k.dimension());
                    e.putLong("Pos", k.pos().asLong());
                    e.putString("Block", s.blockId());
                    e.putString("State", s.state());
                    e.putInt("Size", s.slots());
                    e.putLong("Observed", s.observedAt());
                    e.putInt("DataVersion", s.dataVersion());
                    e.put("Data", s.blockEntityData());
                    entries.add(e);
                });
        root.put("Entries", entries);
        return root;
    }

    public static synchronized void schedule(CompoundTag detached, boolean immediate) {
        scheduleWrite(() -> detached, immediate);
    }

    static synchronized void scheduleSnapshot(Map<CacheKey, ContainerSnapshot> detached) {
        scheduleWrite(() -> encode(detached), true);
    }

    private static void scheduleWrite(
            java.util.function.Supplier<CompoundTag> generation, boolean immediate) {
        if (pending != null) pending.cancel(false);
        pending = IO.schedule(() -> write(generation), immediate ? 0 : 750, TimeUnit.MILLISECONDS);
    }

    private static void write(java.util.function.Supplier<CompoundTag> generation) {
        try {
            var root = generation.get();
            String marker = committed;
            for (var path : replayed) {
                String name = path.getFileName().toString();
                if (marker.isEmpty() || deltaTime(name) > deltaTime(marker)) marker = name;
            }
            if (!marker.isEmpty()) root.putString("AppliedDelta", marker);
            SafeNbt.write(FILE, root, LIMIT, tag -> parse(tag, false));
            committed = marker;
            for (var file : replayed) Files.deleteIfExists(file);
            replayed = List.of();
            error = "";
        } catch (Exception ex) {
            writeFailed.set(SafeNbt.retryable(ex));
            error = "Cache write failed: " + ex.getMessage();
            LoggerFactory.getLogger("StoragePreview").error(error, ex);
        }
    }

    public static void replace(Path from, Path to) throws java.io.IOException {
        try {
            Files.move(
                    from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static void awaitWrites() {
        try {
            ScheduledFuture<?> scheduled;
            synchronized (PersistentInventoryStore.class) {
                scheduled = pending;
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            if (scheduled != null && !scheduled.isCancelled()) scheduled.get(10, TimeUnit.SECONDS);
            IO.submit(() -> {})
                    .get(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (Exception e) {
            error = "Cache flush failed: " + e.getMessage();
            LoggerFactory.getLogger("StoragePreview").error(error, e);
        }
    }
}
