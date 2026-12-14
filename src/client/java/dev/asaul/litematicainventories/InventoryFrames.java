package dev.asaul.litematicainventories;

import net.minecraft.nbt.*;

import java.io.*;
import java.nio.file.*;
import java.util.zip.*;

final class InventoryFrames {
    private static final String FORMAT = "storages-parts-1";
    private static final int MAX_PARTS = 256;

    static CompoundTag read(Path path, long limit) throws IOException {
        try (var file = Files.newInputStream(path);
                var in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(file)))) {
            var meter = NbtAccounter.create(limit);
            var root = NbtIo.read(in, meter);
            if (FORMAT.equals(root.getStringOr("Format", ""))) {
                int count = root.getIntOr("Parts", 0);
                int size = root.getIntOr("Records", 0);
                if (count < 2
                        || count > MAX_PARTS
                        || size < count
                        || size > 200000
                        || !(root.get("Header") instanceof CompoundTag header)
                        || header.contains("Entries"))
                    throw new IOException("Invalid snapshot header");
                long remaining = limit + Math.min(limit, 64L << 20) - meter.getUsage();
                ListTag all = new ListTag();
                for (int i = 0; i < count; i++) {
                    if (remaining <= 0) throw new IOException("Snapshot total exceeded");
                    meter = NbtAccounter.create(Math.min(remaining, limit));
                    var part = NbtIo.read(in, meter);
                    remaining -= meter.getUsage();
                    var entries = part.getListOrEmpty("Entries");
                    if (part.getIntOr("Part", -1) != i
                            || entries.isEmpty()
                            || all.size() + entries.size() > size)
                        throw new IOException("Invalid snapshot part");
                    all.addAll(entries);
                }
                if (all.size() != size) throw new IOException("Incomplete snapshot");
                header.put("Entries", all);
                root = header;
            }
            if (in.read() != -1) throw new IOException("Trailing snapshot data");
            return root;
        }
    }

    static void split(Path path, CompoundTag root) throws IOException {
        var entries = root.getListOrEmpty("Entries");
        int size = entries.size();
        if (size < 2 || size > 200000) throw new IOException("Cannot partition snapshot");
        int stride = Math.max((size + MAX_PARTS - 1) / MAX_PARTS, Math.min(1024, (size + 3) / 4));
        var metadata = new CompoundTag();
        for (String key : root.keySet())
            if (!key.equals("Entries")) metadata.put(key, root.get(key));
        var header = new CompoundTag();
        header.putString("Format", FORMAT);
        header.putInt("Parts", (size + stride - 1) / stride);
        header.putInt("Records", size);
        header.put("Header", metadata);
        try (var file = Files.newOutputStream(path);
                var out =
                        new DataOutputStream(
                                new BufferedOutputStream(new GZIPOutputStream(file)))) {
            NbtIo.write(header, out);
            for (int start = 0; start < size; start += stride) {
                var part = new CompoundTag();
                part.putInt("Part", start / stride);
                var slice = new ListTag();
                for (int i = start; i < Math.min(size, start + stride); i++)
                    slice.add(entries.get(i));
                part.put("Entries", slice);
                NbtIo.write(part, out);
            }
        }
    }

    private InventoryFrames() {}
}
