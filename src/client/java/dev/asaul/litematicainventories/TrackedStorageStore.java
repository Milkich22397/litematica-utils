package dev.asaul.litematicainventories;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;

import org.slf4j.LoggerFactory;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public final class TrackedStorageStore {
    public record Key(String server, String dimension, String identity) {}

    public record Entry(
            Key key,
            List<BlockPos> positions,
            List<String> states,
            int size,
            int dataVersion,
            CompoundTag data,
            boolean valid,
            String label,
            String group,
            long observedAt) {
        public Entry(
                Key key,
                List<BlockPos> positions,
                List<String> states,
                int size,
                int dataVersion,
                CompoundTag data,
                boolean valid,
                String label,
                String group) {
            this(key, positions, states, size, dataVersion, data, valid, label, group, 0);
        }

        public Entry(
                Key key,
                List<BlockPos> positions,
                List<String> states,
                int size,
                int dataVersion,
                CompoundTag data,
                boolean valid) {
            this(key, positions, states, size, dataVersion, data, valid, "", "");
        }

        public Entry {
            positions = List.copyOf(positions);
            states = List.copyOf(states);
            data = data.copy();
            label = label == null ? "" : label;
            group = group == null ? "" : group;
        }

        @Override
        public CompoundTag data() {
            return data.copy();
        }

        private Entry withDetails(String name, String groupId) {
            return new Entry(
                    key,
                    positions,
                    states,
                    size,
                    dataVersion,
                    data,
                    valid,
                    name,
                    groupId,
                    observedAt);
        }

        public boolean personal() {
            return key.dimension().equals("player");
        }
    }

    private static final Map<Key, Entry> entries = new LinkedHashMap<>();
    private static final Map<CacheKey, Key> positions = new HashMap<>();
    private static final Path FILE = StorageSettings.DIRECTORY.resolve("tracked-storages.nbt");
    private static final ExecutorService IO =
            Executors.newSingleThreadExecutor(
                    r -> {
                        var t = new Thread(r, "StoragesPlus-ledger");
                        t.setDaemon(true);
                        return t;
                    });
    private static boolean loaded, dirty;
    private static final java.util.concurrent.atomic.AtomicBoolean writeFailed =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static long revision, countsRevision, due;
    private static final Set<Key> touched = new HashSet<>();
    private static long baseline = -1;

    static List<Key> consumeChanges(long previous) {
        var result = baseline == previous && previous >= 0 ? List.copyOf(touched) : null;
        touched.clear();
        baseline = countsRevision;
        return result;
    }

    private static void touch(Key key) {
        if (baseline < 0) return;
        touched.add(key);
        if (touched.size() > 4096) {
            baseline = -1;
            touched.clear();
        }
    }

    private static void changeOne(Key key) {
        touch(key);
        countsRevision++;
        metadataChanged();
    }

    private static int validationTicks;
    public static volatile String error = "";

    private static void failure(String message, Exception e) {
        error = message + ": " + e.getMessage();
        LoggerFactory.getLogger("StoragesPlus").error(message, e);
    }

    private static final long LIMIT = 256L * 1024 * 1024;

    private record Restored(Map<Key, Entry> entries, CompoundTag organization) {}

    private static CompletableFuture<Restored> loading;
    private static Path destination = FILE;

    private static Restored restore(CompoundTag root) {
        if (root.contains("Organization") && !(root.get("Organization") instanceof CompoundTag))
            throw new IllegalArgumentException("Invalid organization");
        var organization = root.getCompoundOrEmpty("Organization");
        StorageGroups.validate(organization);
        return new Restored(decode(root), organization);
    }

    private static boolean listening;

    private static void refreshVerifier(
            net.minecraft.client.multiplayer.ClientLevel world,
            net.minecraft.world.level.chunk.LevelChunk chunk) {
        var client = Minecraft.getInstance();
        if (client.level == world
                && client.gui.screen() instanceof InventoryVerifierScreen verifier)
            verifier.chunkChanged(
                    chunk.getPos().getMinBlockX() >> 4, chunk.getPos().getMinBlockZ() >> 4);
    }

    private static void prioritizeChunk(
            net.minecraft.client.multiplayer.ClientLevel level,
            net.minecraft.world.level.chunk.LevelChunk chunk) {
        var c = Minecraft.getInstance();
        if (!loaded || c.level != level || c.player == null) return;
        var map = chunks.get(new World(SessionContext.serverId(c), SessionContext.dimensionId(c)));
        if (map == null) return;
        var key = new Chunk(chunk.getPos().getMinBlockX() >> 4, chunk.getPos().getMinBlockZ() >> 4);
        var set = map.get(key);
        if (set != null) {
            map.putFirst(key, set);
            remainingInChunk = 0;
            validationTicks = 19;
        }
    }

    public static void preload() {
        if (!listening) {
            net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents.CHUNK_LOAD.register(
                    TrackedStorageStore::prioritizeChunk);
            net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents.CHUNK_LOAD.register(
                    TrackedStorageStore::refreshVerifier);
            net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents.CHUNK_UNLOAD
                    .register(TrackedStorageStore::refreshVerifier);
            listening = true;
        }
        if (loaded || loading != null) return;
        loading =
                CompletableFuture.supplyAsync(
                        () -> {
                            try {
                                return SafeNbt.read(FILE, LIMIT, TrackedStorageStore::restore);
                            } catch (Exception e) {
                                failure("Cannot load tracked storages " + FILE, e);
                                destination = FILE.resolveSibling(FILE.getFileName() + ".pending");
                                try {
                                    return SafeNbt.read(
                                            destination, LIMIT, TrackedStorageStore::restore);
                                } catch (Exception second) {
                                    failure("Cannot load pending tracked storages", second);
                                    return null;
                                }
                            }
                        },
                        IO);
    }

    public static void load() {
        if (loaded) return;
        preload();
        var restored = loading.join();
        loaded = true;
        loading = null;
        if (restored == null) return;
        StorageGroups.restore(restored.organization());
        entries.putAll(restored.entries());
        entries.values().forEach(TrackedStorageStore::index);
        if (SafeNbt.recovered(FILE)) error = "Recovered tracked storage backup";
        revision++;
        countsRevision++;
    }

    static boolean readyForCounts() {
        if (loaded) return true;
        preload();
        return loading.isDone();
    }

    public static long countsRevision() {
        load();
        return countsRevision;
    }

    public static long revision() {
        load();
        return revision;
    }

    public static List<Entry> snapshot() {
        load();
        return List.copyOf(entries.values());
    }

    public static boolean personal(ContainerRecorder.Opening o) {
        return o.states.getFirst().is(Blocks.ENDER_CHEST);
    }

    public static Key key(ContainerRecorder.Opening o) {
        return o.trackingKey;
    }

    static Key createKey(ContainerRecorder.Opening o) {
        if (personal(o)) return new Key(o.server, "player", o.playerId.toString());
        String id =
                o.adapter.halves().stream()
                        .map(BlockPos::asLong)
                        .sorted()
                        .map(String::valueOf)
                        .reduce((a, b) -> a + "," + b)
                        .orElseThrow();
        return new Key(o.server, o.dimension, id);
    }

    private record World(String server, String dimension) {}

    private record Chunk(int x, int z) {}

    private static final Map<World, LinkedHashMap<Chunk, LinkedHashSet<BlockPos>>> chunks =
            new HashMap<>();

    private static Chunk chunk(BlockPos p) {
        return new Chunk(p.getX() >> 4, p.getZ() >> 4);
    }

    private static void index(Entry e) {
        for (BlockPos p : e.positions) {
            positions.put(new CacheKey(e.key.server, e.key.dimension, p), e.key);
            chunks.computeIfAbsent(
                            new World(e.key.server, e.key.dimension), k -> new LinkedHashMap<>())
                    .computeIfAbsent(chunk(p), k -> new LinkedHashSet<>())
                    .add(p);
        }
    }

    private static void unindex(Entry e) {
        var world = new World(e.key.server, e.key.dimension);
        var map = chunks.get(world);
        for (BlockPos p : e.positions) {
            positions.remove(new CacheKey(e.key.server, e.key.dimension, p));
            if (map == null) continue;
            var set = map.get(chunk(p));
            if (set != null && set.remove(p) && set.isEmpty()) map.remove(chunk(p));
        }
        if (map != null && map.isEmpty()) chunks.remove(world);
    }

    private static Set<Key> matching(ContainerRecorder.Opening o) {
        var keys = new LinkedHashSet<Key>();
        var k = key(o);
        if (entries.containsKey(k)) keys.add(k);
        if (!personal(o))
            for (BlockPos p : o.adapter.halves()) {
                var found = positions.get(new CacheKey(o.server, o.dimension, p));
                if (found != null) keys.add(found);
            }
        return keys;
    }

    private static void removeMatching(ContainerRecorder.Opening o) {
        for (var k : matching(o)) {
            var old = entries.remove(k);
            if (old != null) {
                unindex(old);
                touch(k);
            }
        }
    }

    public static boolean tracked(ContainerRecorder.Opening o) {
        load();
        if (o == null) return false;
        if (entries.containsKey(key(o))) return true;
        if (!personal(o))
            for (var pos : o.adapter.halves())
                if (positions.containsKey(new CacheKey(o.server, o.dimension, pos))) return true;
        return false;
    }

    public static void toggle(ContainerRecorder.Opening o) {
        load();
        if (o == null || !o.synchronizedMenu) return;
        if (tracked(o)) {
            removeMatching(o);
            changeOne(key(o));
            flush();
            return;
        }
        if (entries.size() >= 50000) {
            error = "Tracked storage limit reached (50000)";
            return;
        }
        var items = o.adapter.copyItems();
        if (observeNew(o, items)) o.resourcePrevious = items;
        flush();
    }

    public static void observe(ContainerRecorder.Opening o, List<ItemStack> items) {
        load();
        if (!StorageSettings.INSTANCE.resourceTracking || !o.synchronizedMenu || !tracked(o))
            return;
        var old = entries.get(key(o));
        if (old != null
                && old.valid
                && old.dataVersion
                        == net.minecraft.SharedConstants.getCurrentVersion().dataVersion().version()
                && o.resourcePrevious != null
                && InventoryData.matches(o.resourcePrevious, items)) {
            refreshObservationTime(old);
            return;
        }
        if (observeNew(o, items)) o.resourcePrevious = items;
    }

    private static boolean observeNew(ContainerRecorder.Opening o, List<ItemStack> items) {
        try {
            var k = key(o);
            var data = InventoryData.encode(items, o.world.registryAccess());
            var states =
                    personal(o)
                            ? List.<String>of()
                            : o.states.stream().map(ContainerMenuAdapter::identityState).toList();
            var old = entries.get(k);
            int version = net.minecraft.SharedConstants.getCurrentVersion().dataVersion().version();
            if (old != null
                    && old.valid
                    && old.dataVersion == version
                    && old.states.equals(states)
                    && old.data.equals(data)) {
                refreshObservationTime(old);
                return true;
            }
            var details = old;
            if (details == null)
                for (var matched : matching(o)) {
                    details = entries.get(matched);
                    if (details != null) break;
                }
            removeMatching(o);
            var entry =
                    new Entry(
                            k,
                            personal(o) ? List.of() : o.adapter.halves(),
                            personal(o) ? List.of() : states,
                            items.size(),
                            version,
                            data,
                            true,
                            details == null ? "" : details.label(),
                            details == null ? "" : details.group(),
                            System.currentTimeMillis());
            entries.put(k, entry);
            index(entry);
            changeOne(k);
            return true;
        } catch (RuntimeException e) {
            error = "Cannot serialize tracked storage: " + e.getMessage();
            ContainerRecorder.serializationFailure(e);
            return false;
        }
    }

    public static Entry get(Key key) {
        load();
        return entries.get(key);
    }

    private static void refreshObservationTime(Entry entry) {
        long now = System.currentTimeMillis();
        if (entry.observedAt != 0 && now - entry.observedAt < 60_000) return;

        entries.put(
                entry.key,
                new Entry(
                        entry.key,
                        entry.positions,
                        entry.states,
                        entry.size,
                        entry.dataVersion,
                        entry.data,
                        true,
                        entry.label,
                        entry.group,
                        now));
        metadataChanged();
    }

    public static void edit(Key key, String label, String group) {
        load();
        var entry = entries.get(key);
        if (entry == null) return;
        String name = label.strip();
        if (name.length() > 80) name = name.substring(0, 80);
        if (!group.isEmpty() && !StorageGroups.groups(key.server()).containsKey(group)) return;
        if (entry.label.equals(name) && entry.group.equals(group)) return;
        entries.put(key, entry.withDetails(name, group));
        if (entry.group.equals(group)) metadataChanged();
        else changeOne(key);
        flush();
    }

    public static void remove(Key key) {
        load();
        var old = entries.remove(key);
        if (old == null) return;
        unindex(old);
        changeOne(key);
        flush();
    }

    public static void ungroup(String server, String group) {
        load();
        for (var item : entries.entrySet()) {
            var entry = item.getValue();
            if (entry.key.server.equals(server) && entry.group.equals(group))
                item.setValue(entry.withDetails(entry.label, ""));
        }
        changed();
    }

    public static int removeOlderThan(long hours) {
        if (hours < 1 || hours > 876000) return 0;
        load();
        long cutoff = System.currentTimeMillis() - hours * 3600000L;
        var keys =
                entries.values().stream()
                        .filter(e -> e.observedAt > 0 && e.observedAt < cutoff)
                        .map(Entry::key)
                        .toList();
        for (var key : keys) {
            var e = entries.remove(key);
            unindex(e);
        }
        if (!keys.isEmpty()) {
            changed();
            flush();
        }
        return keys.size();
    }

    public static void organizationChanged() {
        load();
        metadataChanged();
        flush();
    }

    private static void changed() {
        baseline = -1;
        touched.clear();
        countsRevision++;
        metadataChanged();
    }

    private static void metadataChanged() {
        revision++;
        if (!dirty) due = System.currentTimeMillis() + 500;
        dirty = true;
    }

    public static void clear() {
        load();
        entries.clear();
        positions.clear();
        chunks.clear();
        changed();
        flush();
    }

    public static void validateLoaded(Minecraft c) {
        load();
        if (c.level == null || c.player == null) return;
        String server = SessionContext.serverId(c), dim = SessionContext.dimensionId(c);
        for (var e : entries.values()) {
            if (!e.valid
                    || e.personal()
                    || !e.key.server().equals(server)
                    || !e.key.dimension().equals(dim)) continue;
            for (int n = 0; n < e.positions.size(); n++) {
                BlockPos pos = e.positions.get(n);
                if (ClientChunks.loaded(c.level, pos)
                        && !ContainerMenuAdapter.identityState(c.level.getBlockState(pos))
                                .equals(e.states.get(n))) {
                    invalidate(e);
                    break;
                }
            }
        }
    }

    private static void invalidate(Entry e) {
        entries.put(
                e.key,
                new Entry(
                        e.key,
                        e.positions,
                        e.states,
                        e.size,
                        e.dataVersion,
                        e.data,
                        false,
                        e.label,
                        e.group,
                        e.observedAt));
        changeOne(e.key);
    }

    public static void blockChanged(BlockPos pos) {
        var c = Minecraft.getInstance();
        if (c.level == null || !ClientChunks.loaded(c.level, pos)) return;
        String server = SessionContext.serverId(c), dim = SessionContext.dimensionId(c);
        validatePosition(c, server, dim, pos);
    }

    private static void validatePosition(Minecraft c, String server, String dim, BlockPos pos) {
        var key = positions.get(new CacheKey(server, dim, pos));
        var e = key == null ? null : entries.get(key);
        if (e != null && e.valid) {
            int n = e.positions.indexOf(pos);
            if (n >= 0
                    && !ContainerMenuAdapter.identityState(c.level.getBlockState(pos))
                            .equals(e.states.get(n))) invalidate(e);
        }
    }

    public static boolean current(Entry e, Minecraft c) {
        return c.level != null
                && c.player != null
                && current(e, SessionContext.serverId(c), c.player.getUUID().toString());
    }

    static boolean current(Entry e, String server, String player) {
        return e.valid
                && e.dataVersion
                        == net.minecraft.SharedConstants.getCurrentVersion().dataVersion().version()
                && e.key.server().equals(server)
                && (!e.personal() || e.key.identity().equals(player));
    }

    private static int remainingInChunk;

    private static void validateBatch(Minecraft c) {
        if (c.level == null || c.player == null) return;
        var world = new World(SessionContext.serverId(c), SessionContext.dimensionId(c));
        var map = chunks.get(world);
        if (map == null || map.isEmpty()) return;
        int budget = 512, count = map.size();
        while (count-- > 0 && budget > 0) {
            var first = map.firstEntry();
            var set = first.getValue();
            if (remainingInChunk <= 0) remainingInChunk = set.size();
            int n = Math.min(remainingInChunk, set.size());
            if (ClientChunks.loaded(c.level, set.getFirst())) {
                while (n > 0 && budget > 0) {
                    var pos = set.removeFirst();
                    set.add(pos);
                    validatePosition(c, world.server, world.dimension, pos);
                    budget--;
                    n--;
                }
            } else {
                budget--;
                n = 0;
            }
            remainingInChunk = n;
            if (n == 0) map.putLast(first.getKey(), set);
        }
        if (budget == 0) validationTicks = 19;
    }

    public static void tick(Minecraft c) {
        if (!loaded) {
            preload();
            if (!loading.isDone()) return;
            load();
        }
        if (writeFailed.getAndSet(false)) {
            dirty = true;
            due = System.currentTimeMillis() + 1000;
        }
        if (++validationTicks >= 20) {
            validationTicks = 0;
            validateBatch(c);
        }
        if (dirty && System.currentTimeMillis() >= due) flush();
    }

    private static Future<?> pending;

    public static void flush() {
        load();
        if (!dirty) return;
        var generation = List.copyOf(entries.values());
        var organization = StorageGroups.encode();
        dirty = false;
        if (pending != null) pending.cancel(false);
        pending =
                IO.submit(
                        () -> {
                            try {
                                SafeNbt.write(
                                        destination,
                                        encode(generation, organization),
                                        LIMIT,
                                        TrackedStorageStore::restore);
                                error = "";
                            } catch (Exception e) {
                                writeFailed.set(SafeNbt.retryable(e));
                                failure("Cannot save tracked storages", e);
                            }
                        });
    }

    public static void awaitWrites() {
        flush();
        try {
            IO.submit(() -> {}).get(15, TimeUnit.SECONDS);
        } catch (Exception e) {
            failure("Tracked storage flush failed", e);
        }
    }

    public static CompoundTag encode(Map<Key, Entry> source) {
        return encode(source.values(), StorageGroups.encode());
    }

    private static CompoundTag encode(Collection<Entry> source, CompoundTag organization) {
        var root = new CompoundTag();
        root.putInt("Schema", 1);
        var list = new ListTag();
        for (var e : source) {
            var n = new CompoundTag();
            n.putString("World", e.key.server());
            n.putString("Dimension", e.key.dimension());
            n.putString("Identity", e.key.identity());
            n.putInt("Size", e.size);
            n.putInt("DataVersion", e.dataVersion);
            n.putBoolean("Valid", e.valid);
            n.putString("Label", e.label);
            n.putString("Group", e.group);
            n.putLong("Observed", e.observedAt);
            n.put("Data", e.data());
            var positions = new ListTag();
            for (int i = 0; i < e.positions.size(); i++) {
                var p = new CompoundTag();
                p.putLong("Pos", e.positions.get(i).asLong());
                p.putString("State", e.states.get(i));
                positions.add(p);
            }
            n.put("Positions", positions);
            list.add(n);
        }
        root.put("Entries", list);
        root.put("Organization", organization);
        return root;
    }

    public static Map<Key, Entry> decode(CompoundTag root) {
        if (root.getIntOr("Schema", 0) != 1)
            throw new IllegalArgumentException("Unknown tracked storage schema");
        var restored = new LinkedHashMap<Key, Entry>();
        var occupied = new HashSet<CacheKey>();
        if (!(root.get("Entries") instanceof ListTag list))
            throw new IllegalArgumentException("Missing entries");
        for (var raw : list) {
            if (!(raw instanceof CompoundTag e))
                throw new IllegalArgumentException("Invalid tracked storage");
            var k =
                    new Key(
                            e.getStringOr("World", ""),
                            e.getStringOr("Dimension", ""),
                            e.getStringOr("Identity", ""));
            int size = e.getIntOr("Size", 0);
            var data = e.getCompoundOrEmpty("Data");
            if (k.server.isBlank()
                    || k.dimension.isBlank()
                    || k.identity.isBlank()
                    || size < 1
                    || size > 54
                    || !(data.get("Items") instanceof ListTag))
                throw new IllegalArgumentException("Invalid tracked inventory");
            var positions = new ArrayList<BlockPos>();
            var states = new ArrayList<String>();
            for (var p : e.getListOrEmpty("Positions")) {
                if (!(p instanceof CompoundTag n) || !(n.get("Pos") instanceof LongTag))
                    throw new IllegalArgumentException("Invalid position");
                positions.add(BlockPos.of(n.getLongOr("Pos", 0)));
                states.add(n.getStringOr("State", ""));
            }
            if (k.dimension.equals("player")
                    ? !positions.isEmpty()
                    : positions.size() < 1
                            || positions.size() > 2
                            || positions.size() != new HashSet<>(positions).size())
                throw new IllegalArgumentException("Invalid topology");
            if (k.dimension.equals("player")) {
                UUID.fromString(k.identity);
                if (size != 27) throw new IllegalArgumentException("Invalid ender inventory");
            } else {
                String canonical =
                        positions.stream()
                                .map(BlockPos::asLong)
                                .sorted()
                                .map(String::valueOf)
                                .reduce((a, b) -> a + "," + b)
                                .orElseThrow();
                if (!canonical.equals(k.identity)
                        || states.stream().anyMatch(String::isBlank)
                        || (positions.size() == 2
                                ? size != 54
                                : !Set.of(3, 5, 9, 27).contains(size)))
                    throw new IllegalArgumentException("Invalid container identity");
                for (BlockPos pos : positions)
                    if (!occupied.add(new CacheKey(k.server, k.dimension, pos)))
                        throw new IllegalArgumentException("Overlapping tracked storages");
            }
            var entry =
                    new Entry(
                            k,
                            positions,
                            states,
                            size,
                            e.getIntOr("DataVersion", 0),
                            data,
                            e.getBooleanOr("Valid", false),
                            e.getStringOr("Label", ""),
                            e.getStringOr("Group", ""),
                            Math.max(0, e.getLongOr("Observed", 0)));
            if (restored.put(k, entry) != null || restored.size() > 50000)
                throw new IllegalArgumentException("Duplicate/oversized ledger");
        }
        return restored;
    }

    private TrackedStorageStore() {}
}
