package dev.asaul.litematicainventories;

import dev.asaul.litematicainventories.mixin.SchematicReadAccess;

import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.SchematicMetadata;
import fi.dy.masa.malilib.util.data.tag.converter.DataConverterNbt;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.visitors.CollectFields;
import net.minecraft.nbt.visitors.FieldSelector;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;

public final class SchematicCardPreview {
    private static final int SIZE = 192;
    private static final int MAX_CARD_BLOCKS = 200_000;
    private static final long MAX_CACHE_BYTES = 24L * 1024 * 1024;
    private static final int MAX_CACHE_ENTRIES = 256;
    private static final int MAX_PENDING = 32;

    private record FileStamp(FileTime modified, long size, Object key) {}

    private record CachedPreview(FileStamp stamp, SchematicMetadata metadata, long bytes) {}

    private static final LinkedHashMap<Path, CachedPreview> CACHE =
            new LinkedHashMap<>(32, 0.75f, true);
    private static final Map<Path, CompletableFuture<SchematicMetadata>> IN_FLIGHT =
            new HashMap<>();
    private static long cachedBytes;
    private static Object resourceModels;
    private static String diskProfile;
    private static final Executor LOOKUP = previewExecutor("lookup", 2);
    private static final Executor RASTER = previewExecutor("raster", 2);

    private static Executor previewExecutor(String name, int threads) {
        return new ThreadPoolExecutor(
                threads,
                threads,
                0,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(MAX_PENDING),
                task -> {
                    var thread = new Thread(task, "Litematica Utils previews " + name);
                    thread.setDaemon(true);
                    return thread;
                });
    }

    public static synchronized CompletableFuture<SchematicMetadata> request(Path file) {
        var client = Minecraft.getInstance();
        var models = client.getModelManager().getBlockStateModelSet();
        activateModels(client, models);
        Path key = file.toAbsolutePath().normalize();
        var existing = IN_FLIGHT.get(key);
        if (existing != null && !existing.isDone()) return existing;
        if (IN_FLIGHT.size() >= MAX_PENDING) return null;
        String profile = diskProfile;
        try {
            var job =
                    CompletableFuture.supplyAsync(() -> lookup(key, models, profile), LOOKUP)
                            .thenCompose(result -> result);
            IN_FLIGHT.put(key, job);
            job.whenComplete(
                    (result, error) -> {
                        synchronized (SchematicCardPreview.class) {
                            IN_FLIGHT.remove(key, job);
                        }
                    });
            return job;
        } catch (RejectedExecutionException full) {
            return null;
        }
    }

    private static CompletableFuture<SchematicMetadata> lookup(
            Path file, Object models, String diskProfile) {
        var stamp = readStamp(file);
        if (stamp == null) return CompletableFuture.completedFuture(null);
        try {
            var cached = cached(file, stamp, models);
            if (cached != null) return CompletableFuture.completedFuture(cached.metadata());

            var key =
                    diskProfile == null
                            ? null
                            : UUID.nameUUIDFromBytes(
                                    (diskProfile + "\n" + file + "\n" + stamp)
                                            .getBytes(StandardCharsets.UTF_8));
            int[] pixels = key == null ? null : readThumbnail(key);
            if (pixels != null) {
                var metadata = new SchematicMetadata();
                metadata.setPreviewImagePixelData(pixels);
                return CompletableFuture.completedFuture(remember(file, stamp, models, metadata));
            }

            if (stamp.size() > 16_000_000) {
                return CompletableFuture.completedFuture(
                        remember(file, stamp, models, oversizedMetadata(file)));
            }
            var metadata = readMetadata(file);
            if (metadata != null && hasCardResult(metadata)) {
                return CompletableFuture.completedFuture(remember(file, stamp, models, metadata));
            }
            return CompletableFuture.supplyAsync(
                    () -> generateCard(file, stamp, models, key), RASTER);
        } catch (RejectedExecutionException full) {
            return CompletableFuture.failedFuture(full);
        } catch (RuntimeException unreadable) {
            return CompletableFuture.completedFuture(null);
        }
    }

    private static SchematicMetadata readMetadata(Path file) {
        var fields = new CollectFields(new FieldSelector(CompoundTag.TYPE, "Metadata"));
        try {
            NbtIo.parseCompressed(file, fields, NbtAccounter.create(4 * 1024 * 1024));
            if (fields.getResult() instanceof CompoundTag root
                    && root.getCompound("Metadata").isPresent()) {
                var metadata = new SchematicMetadata();
                metadata.readData(
                        DataConverterNbt.fromVanillaCompound(root.getCompoundOrEmpty("Metadata")));
                return metadata;
            }
        } catch (IOException | RuntimeException unreadable) {
        }
        return null;
    }

    private static boolean hasCardResult(SchematicMetadata metadata) {
        if (tooLarge(metadata)) {
            metadata.setPreviewImagePixelData(null);
            return true;
        }
        var pixels = metadata.getPreviewImagePixelData();
        return pixels != null && pixels.length != 0;
    }

    private static SchematicMetadata generateCard(
            Path file, FileStamp stamp, Object models, UUID key) {
        SchematicMetadata metadata = null;
        int[] frame = null;
        try {
            var data = LitematicaSchematic.readDataFromFile(file);
            if (data != null) {
                metadata = new SchematicMetadata();
                metadata.readData(data.getCompound("Metadata"));
                if (hasCardResult(metadata)) return remember(file, stamp, models, metadata);
                var schematic = SchematicReadAccess.storages$create(file);
                if (((SchematicReadAccess) (Object) schematic).storages$read(data))
                    frame = OrbitSchematicModel.renderCard(schematic, models, SIZE);
            }
        } catch (RuntimeException unreadable) {
            return remember(file, stamp, models, null);
        }
        if (frame == null) return remember(file, stamp, models, null);
        metadata.setPreviewImagePixelData(frame);
        var ready = remember(file, stamp, models, metadata);
        if (ready != null && key != null) writeThumbnail(key, frame);
        return ready;
    }

    public static boolean tooLarge(SchematicMetadata metadata) {
        return metadata.getTotalBlocks() > MAX_CARD_BLOCKS
                || metadata.getTotalVolume() > OrbitSchematicModel.MAX_VOLUME;
    }

    private static SchematicMetadata oversizedMetadata(Path file) {
        var fields =
                new CollectFields(
                        new FieldSelector("Metadata", IntTag.TYPE, "TotalBlocks"),
                        new FieldSelector("Metadata", IntTag.TYPE, "TotalVolume"));
        try {
            NbtIo.parseCompressed(file, fields, NbtAccounter.create(1024 * 1024));
            if (fields.getResult() instanceof CompoundTag root) {
                var counts = root.getCompoundOrEmpty("Metadata");
                var metadata = new SchematicMetadata();
                metadata.setTotalBlocks(counts.getIntOr("TotalBlocks", 0));
                metadata.setTotalVolume(counts.getIntOr("TotalVolume", 0));
                if (tooLarge(metadata)) return metadata;
            }
        } catch (IOException | RuntimeException unreadable) {
            return null;
        }
        return null;
    }

    private static void activateModels(Minecraft client, Object models) {
        if (resourceModels == models) return;
        CACHE.clear();
        cachedBytes = 0;
        IN_FLIGHT.clear();
        resourceModels = models;
        var packs =
                client.getResourceManager().listPacks().map(pack -> pack.location().id()).toList();
        diskProfile =
                packs.stream()
                                .allMatch(
                                        id ->
                                                FabricLoader.getInstance().isModLoaded(id)
                                                        || id.equals("vanilla")
                                                        || id.equals("fabric")
                                                        || id.equals("programmer_art")
                                                        || id.equals("high_contrast")
                                                        || id.equals(
                                                                "litematicainventories:litematica_ru"))
                        ? BUILTIN_PROFILE + packs
                        : null;
    }

    private static synchronized CachedPreview cached(Path file, FileStamp stamp, Object models) {
        if (resourceModels != models) return null;
        var cached = CACHE.get(file);
        if (cached == null) return null;
        if (cached.stamp().equals(stamp)) return cached;
        CACHE.remove(file);
        cachedBytes -= cached.bytes();
        return null;
    }

    private static SchematicMetadata remember(
            Path file, FileStamp stamp, Object models, SchematicMetadata metadata) {
        if (!stamp.equals(readStamp(file))) return null;
        var pixels = metadata == null ? null : metadata.getPreviewImagePixelData();
        long bytes = pixels == null ? 0 : (long) Integer.BYTES * pixels.length;
        synchronized (SchematicCardPreview.class) {
            if (resourceModels != models) return null;
            if (bytes <= MAX_CACHE_BYTES) {
                var replaced = CACHE.remove(file);
                if (replaced != null) cachedBytes -= replaced.bytes();
                while (CACHE.size() >= MAX_CACHE_ENTRIES || cachedBytes + bytes > MAX_CACHE_BYTES)
                    cachedBytes -= CACHE.pollFirstEntry().getValue().bytes();
                CACHE.put(file, new CachedPreview(stamp, metadata, bytes));
                cachedBytes += bytes;
            }
        }
        return metadata;
    }

    private static FileStamp readStamp(Path file) {
        try {
            var attrs =
                    Files.readAttributes(
                            file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return attrs.isRegularFile()
                    ? new FileStamp(attrs.lastModifiedTime(), attrs.size(), attrs.fileKey())
                    : null;
        } catch (IOException | SecurityException ex) {
            return null;
        }
    }

    private static final String BUILTIN_PROFILE =
            "thumbnail-v3:"
                    + FabricLoader.getInstance().getAllMods().stream()
                            .map(
                                    mod ->
                                            mod.getMetadata().getId()
                                                    + "="
                                                    + mod.getMetadata()
                                                            .getVersion()
                                                            .getFriendlyString())
                            .sorted()
                            .toList();
    private static final int THUMBNAIL_BYTES = 2 * Long.BYTES + SIZE * SIZE * Integer.BYTES;

    private static Path thumbnailPath(UUID key) {
        return StorageSettings.DIRECTORY
                .resolve("preview-cache")
                .resolve(Math.floorMod(key.hashCode(), 512) + ".bin");
    }

    private static int[] readThumbnail(UUID key) {
        try {
            var path = thumbnailPath(key);
            if (Files.size(path) != THUMBNAIL_BYTES) return null;
            try (var input = Files.newInputStream(path)) {
                var bytes = input.readNBytes(THUMBNAIL_BYTES);
                if (bytes.length != THUMBNAIL_BYTES) return null;
                var data = ByteBuffer.wrap(bytes);
                if (data.getLong() != key.getMostSignificantBits()
                        || data.getLong() != key.getLeastSignificantBits()) return null;
                var pixels = new int[SIZE * SIZE];
                data.asIntBuffer().get(pixels);
                return pixels;
            }
        } catch (IOException | SecurityException ex) {
            return null;
        }
    }

    private static void writeThumbnail(UUID key, int[] pixels) {
        var path = thumbnailPath(key);
        Path temp = null;
        try {
            Files.createDirectories(path.getParent());
            temp = Files.createTempFile(path.getParent(), "thumb-", ".tmp");
            var data = ByteBuffer.allocate(THUMBNAIL_BYTES);
            data.putLong(key.getMostSignificantBits()).putLong(key.getLeastSignificantBits());
            data.asIntBuffer().put(pixels);
            Files.write(temp, data.array());
            Files.move(
                    temp,
                    path,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | SecurityException ignored) {
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException | SecurityException ignored) {
                }
            }
        }
    }

    public static int[] generate(Path file, int volume) {
        return renderThumbnail(OrbitSchematicModel.load(file, volume));
    }

    private static int[] renderThumbnail(OrbitSchematicModel model) {
        return model == null ? null : model.renderSmooth(SIZE, 0.69, 0.48, 1);
    }

    public record OrbitFrame(OrbitSchematicModel model, int[] pixels) {}

    private record OrbitKey(Path path, FileStamp stamp, Object models, int size) {}

    private static final LinkedHashMap<OrbitKey, OrbitFrame> ORBITS =
            new LinkedHashMap<>(4, 0.75f, true);
    private static final ThreadPoolExecutor SELECTED =
            new ThreadPoolExecutor(
                    1,
                    1,
                    0,
                    TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(1),
                    task -> {
                        var thread = new Thread(task, "Litematica Utils selected preview");
                        thread.setDaemon(true);
                        return thread;
                    });

    public static CompletableFuture<OrbitFrame> requestOrbit(Path path, int volume, int size) {
        var client = Minecraft.getInstance();
        var models = client.getModelManager().getBlockStateModelSet();
        var result = new CompletableFuture<OrbitFrame>();
        var dropped = SELECTED.getQueue().poll();
        if (dropped instanceof OrbitJob job) job.result().complete(null);
        SELECTED.execute(
                new OrbitJob(
                        result,
                        () -> {
                            if (result.isCancelled()) return;
                            try {
                                var stamp = readStamp(path);
                                if (stamp == null) {
                                    result.complete(null);
                                    return;
                                }
                                var key = new OrbitKey(path, stamp, models, size);
                                ORBITS.keySet()
                                        .removeIf(
                                                old ->
                                                        old.models() != models
                                                                || (old.path().equals(path)
                                                                        && !old.equals(key)));
                                var frame = ORBITS.get(key);
                                if (frame == null) {
                                    var model = OrbitSchematicModel.load(path, volume, models);
                                    if (model != null && stamp.equals(readStamp(path))) {
                                        frame =
                                                new OrbitFrame(
                                                        model, model.render(size, 0.69, 0.48, 1));
                                        ORBITS.put(key, frame);
                                        if (ORBITS.size() > 2) ORBITS.pollFirstEntry();
                                    }
                                }
                                result.complete(frame);
                            } catch (RuntimeException ex) {
                                result.complete(null);
                            }
                        }));
        return result;
    }

    private record OrbitJob(CompletableFuture<OrbitFrame> result, Runnable work)
            implements Runnable {
        @Override
        public void run() {
            work.run();
        }
    }

    private SchematicCardPreview() {}
}
