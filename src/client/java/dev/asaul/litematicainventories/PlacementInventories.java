package dev.asaul.litematicainventories;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public final class PlacementInventories {
    private static final long LIMIT = 64L * 1024 * 1024;
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("StoragesPlus");

    private record Scope(String world, String dimension, UUID placement) {}

    private record Recent(List<ItemStack> items, long time) {}

    private record Contents(Map<BlockPos, ContainerSnapshot> items, Path destination) {}

    private static final Map<ContainerRecorder.Opening, Recent> recent = new WeakHashMap<>();
    private static final Map<Scope, State> loaded = new HashMap<>();
    private static final ExecutorService IO =
            Executors.newSingleThreadExecutor(
                    r -> {
                        var t = new Thread(r, "StoragesPlus-verifier");
                        t.setDaemon(true);
                        return t;
                    });
    private static long revision;

    static long revision() {
        return revision;
    }

    private static Scope scope(SchematicPlacement p) {
        var c = Minecraft.getInstance();
        return new Scope(SessionContext.serverId(c), SessionContext.dimensionId(c), p.getHashId());
    }

    private static Path file(Scope s) {
        String world =
                UUID.nameUUIDFromBytes(
                                (s.world + "\n" + s.dimension)
                                        .getBytes(java.nio.charset.StandardCharsets.UTF_8))
                        .toString();
        return StorageSettings.DIRECTORY
                .resolve("placement-inventories")
                .resolve(world)
                .resolve(s.placement + ".nbt");
    }

    static Path file(SchematicPlacement p) {
        return file(scope(p));
    }

    private static Path pending(Path path) {
        return path.resolveSibling(path.getFileName() + ".pending");
    }

    private static Map<BlockPos, ContainerSnapshot> decode(CompoundTag root) {
        if (!(root.get("Schema") instanceof IntTag)
                || root.getIntOr("Schema", 0) != 1
                || !(root.get("Entries") instanceof ListTag entries)
                || entries.size() > 50000)
            throw new IllegalArgumentException("Invalid verifier data schema");
        var result = new HashMap<BlockPos, ContainerSnapshot>();
        for (var raw : entries) {
            if (!(raw instanceof CompoundTag e)
                    || !(e.get("Pos") instanceof LongTag)
                    || !(e.get("Size") instanceof IntTag)
                    || !(e.get("Observed") instanceof LongTag)
                    || !(e.get("DataVersion") instanceof IntTag)
                    || e.getStringOr("State", "").isEmpty()
                    || e.getStringOr("Block", "").isEmpty()
                    || !(e.get("Data") instanceof CompoundTag data)
                    || !(data.get("Items") instanceof ListTag stacks))
                throw new IllegalArgumentException("Invalid verifier entry");
            int slots = e.getIntOr("Size", 0);
            var pos = BlockPos.of(e.getLongOr("Pos", 0));
            if (slots < 1 || slots > 27 || stacks.size() > slots || result.containsKey(pos))
                throw new IllegalArgumentException("Invalid verifier inventory");
            var seen = new BitSet(slots);
            for (var stack : stacks) {
                if (!(stack instanceof CompoundTag item))
                    throw new IllegalArgumentException("Invalid verifier item");
                int slot = item.getIntOr("Slot", -1);
                if (slot < 0
                        || slot >= slots
                        || seen.get(slot)
                        || item.getStringOr("id", "").isEmpty())
                    throw new IllegalArgumentException("Invalid verifier slot");
                seen.set(slot);
            }
            result.put(pos, PersistentInventoryStore.decodeSnapshot(e, slots, data));
        }
        return result;
    }

    private static Contents read(Path path) {
        try {
            var items = SafeNbt.read(path, LIMIT, PlacementInventories::decode);
            return new Contents(items == null ? new HashMap<>() : items, path);
        } catch (Exception error) {
            LOG.error("Cannot read {}. Keeping new observations separately", path, error);
            Path recovery = pending(path);
            try {
                var items = SafeNbt.read(recovery, LIMIT, PlacementInventories::decode);
                return new Contents(items == null ? new HashMap<>() : items, recovery);
            } catch (Exception second) {
                LOG.error("Cannot read pending observations {}", recovery, second);
                return new Contents(new HashMap<>(), null);
            }
        }
    }

    private static final class State {
        CompletableFuture<Contents> loading;
        Map<BlockPos, ContainerSnapshot> items;
        final Map<BlockPos, BlockState> changed = new HashMap<>();
        Path destination;
        boolean dirty, detached;
        volatile boolean rejected;
        volatile boolean failed;
        volatile Future<?> writing;

        State(Scope key) {
            loading = CompletableFuture.supplyAsync(() -> read(file(key)), IO);
        }

        void finishRead() {
            if (loading == null) return;
            var content = loading.join();
            items = content.items;
            destination = content.destination;
            loading = null;
            changed.forEach(this::invalidate);
            changed.clear();
        }

        void invalidate(BlockPos pos, BlockState actual) {
            if (loading != null) {
                changed.merge(
                        pos.immutable(),
                        actual,
                        (a, b) ->
                                a == b || ContainerMenuAdapter.matchesSnapshotState(a.toString(), b)
                                        ? a
                                        : net.minecraft.world.level.block.Blocks.AIR
                                                .defaultBlockState());
                return;
            }
            var old = items.get(pos);
            if (old != null && !ContainerMenuAdapter.matchesSnapshotState(old.state(), actual)) {
                items.remove(pos);
                dirty = true;
                revision++;
            }
        }

        void save(Scope key) {
            if (loading != null || destination == null || (!dirty && (!failed || rejected))) return;
            if (writing != null && !writing.isDone() && !writing.cancel(false)) return;
            var copy = new HashMap<>(items);
            dirty = false;
            failed = false;
            rejected = false;
            writing =
                    IO.submit(
                            () -> {
                                try {
                                    var snapshots = new HashMap<CacheKey, ContainerSnapshot>();
                                    copy.forEach(
                                            (pos, snapshot) ->
                                                    snapshots.put(
                                                            new CacheKey(
                                                                    key.world, key.dimension, pos),
                                                            snapshot));
                                    SafeNbt.write(
                                            destination,
                                            PersistentInventoryStore.encode(snapshots),
                                            LIMIT,
                                            PlacementInventories::decode);
                                } catch (Exception e) {
                                    rejected = !SafeNbt.retryable(e);
                                    failed = true;
                                    LOG.error(
                                            "Cannot save placement observations {}",
                                            destination,
                                            e);
                                }
                            });
        }
    }

    private static State state(Scope key) {
        var state = loaded.computeIfAbsent(key, State::new);
        state.detached = false;
        state.finishRead();
        return state;
    }

    public static void observe(ContainerRecorder.Opening o, List<ItemStack> items) {
        if (!o.synchronizedMenu || TrackedStorageStore.personal(o)) return;
        var previous = recent.get(o);
        long now = System.currentTimeMillis();
        if (previous != null && previous.items == items && now - previous.time < 60000) return;
        recent.put(o, new Recent(items, now));
        for (var p : DataManager.getSchematicPlacementManager().getAllSchematicsPlacements()) {
            if (!p.isEnabled()) continue;
            State state = null;
            for (int n = 0; n < o.adapter.halves().size(); n++) {
                BlockPos pos = o.adapter.halves().get(n);
                var expected = SchematicInventoryResolver.at(p, pos);
                if (expected == null
                        || !SchematicInventoryResolver.compatible(
                                expected.state(), o.states.get(n))) continue;
                if (state == null) state = state(scope(p));
                if (state.items.size() >= 50000 && !state.items.containsKey(pos)) continue;
                int size = o.adapter.halfSize();
                var old = state.items.get(pos);
                var data =
                        InventoryData.encode(
                                items.subList(n * size, (n + 1) * size), o.world.registryAccess());
                if (old != null
                        && old.state().equals(o.states.get(n).toString())
                        && old.blockEntityData().equals(data)
                        && System.currentTimeMillis() - old.observedAt() < 60000) continue;
                state.items.put(
                        pos,
                        new ContainerSnapshot(
                                net.minecraft.core.registries.BuiltInRegistries.BLOCK
                                        .getKey(o.states.get(n).getBlock())
                                        .toString(),
                                o.states.get(n).toString(),
                                size,
                                System.currentTimeMillis(),
                                net.minecraft.SharedConstants.getCurrentVersion()
                                        .dataVersion()
                                        .version(),
                                data));
                state.dirty = true;
                revision++;
            }
        }
    }

    public record Result(BlockPos pos, String status, List<String> details) {}

    public static void blockChanged(BlockPos pos) {
        var client = Minecraft.getInstance();
        if (client.level == null || !ClientChunks.loaded(client.level, pos)) return;
        String world = SessionContext.serverId(client),
                dimension = SessionContext.dimensionId(client);
        var actual = client.level.getBlockState(pos);
        if (client.gui.screen() instanceof InventoryVerifierScreen verifier)
            verifier.blockChanged(pos);
        for (var placement :
                DataManager.getSchematicPlacementManager().getAllSchematicsPlacements()) {
            var key = new Scope(world, dimension, placement.getHashId());
            var state = loaded.computeIfAbsent(key, State::new);
            state.detached = false;
            if (state.loading != null && state.loading.isDone()) state.finishRead();
            state.invalidate(pos, actual);
        }
    }

    static long expiry(SchematicPlacement p) {
        long ttl = StorageSettings.INSTANCE.ttlHours * 3600000L;
        long now = System.currentTimeMillis(), next = Long.MAX_VALUE;
        if (ttl > 0)
            for (var item : state(scope(p)).items.values()) {
                long expiry = item.observedAt() + ttl + 1;
                if (expiry > now) next = Math.min(next, expiry);
            }
        return next;
    }

    public static List<Result> results(SchematicPlacement p) {
        var c = Minecraft.getInstance();
        var observations = state(scope(p)).items;
        var result = new ArrayList<Result>();
        var seen = new HashSet<BlockPos>();
        for (String region : p.getEnabledRelativeSubRegionPlacements().keySet()) {
            var entities = p.getSchematic().getBlockEntityMapForRegion(region);
            if (entities == null) continue;
            for (var local : entities.keySet()) {
                BlockPos pos = SchematicInventoryResolver.world(p, region, local);
                if (!seen.add(pos)) continue;
                var expected = SchematicInventoryResolver.at(p, pos);
                if (expected == null) continue;
                String status = "unknown";
                var details = new ArrayList<String>();
                var actual = observations.get(pos);
                var live = ClientChunks.loaded(c.level, pos) ? c.level.getBlockState(pos) : null;
                if (live != null && !SchematicInventoryResolver.compatible(expected.state(), live))
                    status = "block";
                else if (expected.known()
                        && !expected.conflict()
                        && actual != null
                        && actual.slots() == expected.items().size()
                        && actual.dataVersion()
                                == net.minecraft.SharedConstants.getCurrentVersion()
                                        .dataVersion()
                                        .version()
                        && !actual.stale()
                        && (live != null
                                ? ContainerMenuAdapter.matchesSnapshotState(actual.state(), live)
                                : StorageMaterialList.compatibleSnapshot(expected.state(), actual)))
                    try {
                        var items =
                                InventoryData.decode(
                                        actual.blockEntityData(),
                                        actual.slots(),
                                        c.level.registryAccess());
                        status = "match";
                        for (int i = 0; i < expected.items().size(); i++) {
                            var e = expected.items().get(i);
                            if (ItemStack.matches(e, items.get(i))) continue;
                            status = "different";
                            String need =
                                    e.isEmpty()
                                            ? net.minecraft.network.chat.Component.translatable(
                                                            "verify.empty")
                                                    .getString()
                                            : e.getHoverName().getString() + " ×" + e.getCount();
                            details.add((i + 1) + ": " + need);
                        }
                    } catch (RuntimeException ex) {
                        status = "unknown";
                    }
                result.add(new Result(pos, status, List.copyOf(details)));
            }
        }
        result.sort(
                Comparator.comparing((Result r) -> r.status().equals("match"))
                        .thenComparingLong(r -> r.pos().asLong()));
        return result;
    }

    public static void removed(SchematicPlacement p) {
        var key = scope(p);
        loaded.remove(key);
        revision++;
        IO.submit(
                () -> {
                    var path = file(key);
                    for (Path target : List.of(path, pending(path))) {
                        try {
                            Files.deleteIfExists(
                                    target.resolveSibling(target.getFileName() + ".bak"));
                            Files.deleteIfExists(target);
                        } catch (Exception e) {
                            LOG.error("Cannot delete placement observations {}", target, e);
                        }
                    }
                });
    }

    public static void flush() {
        loaded.forEach(
                (key, state) -> {
                    if (state.loading != null && state.loading.isDone()) state.finishRead();
                    state.save(key);
                });
    }

    static void disconnect() {
        recent.clear();
        loaded.values().forEach(state -> state.detached = true);
        flush();
        tick();
    }

    static void tick() {
        loaded.entrySet()
                .removeIf(
                        entry -> {
                            var state = entry.getValue();
                            if (state.loading != null) {
                                if (!state.loading.isDone()) return false;
                                state.finishRead();
                                if (state.detached) state.save(entry.getKey());
                            }
                            return state.detached
                                    && !state.dirty
                                    && (state.writing == null || state.writing.isDone())
                                    && !state.failed;
                        });
    }

    public static void shutdown() {
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            for (int attempt = 0; attempt < 3; attempt++) {
                flush();
                IO.submit(() -> {})
                        .get(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                tick();
                if (loaded.values().stream()
                        .noneMatch(
                                s ->
                                        s.dirty
                                                || s.failed
                                                || s.loading != null
                                                || (s.writing != null && !s.writing.isDone())))
                    return;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.error("Cannot flush placement observations", e);
        } catch (ExecutionException | TimeoutException e) {
            LOG.error("Cannot flush placement observations", e);
        }
    }

    private PlacementInventories() {}
}
