package dev.asaul.litematicainventories;

import net.minecraft.nbt.*;

import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

final class SafeNbt {
    private static final java.util.concurrent.atomic.AtomicBoolean warning =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static long nextMessage;

    static void reportFailure() {
        warning.set(true);
    }

    static void showFailure(net.minecraft.client.Minecraft client) {
        long now = System.currentTimeMillis();
        if (client.player != null && now >= nextMessage && warning.getAndSet(false)) {
            client.player.sendOverlayMessage(
                    net.minecraft.network.chat.Component.translatable("storage.write_error"));
            nextMessage = now + 60000;
        }
    }

    static boolean retryable(Exception error) {
        reportFailure();
        return !(error instanceof InvalidSave);
    }

    private static final class InvalidSave extends IOException {
        InvalidSave(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static final Set<Path> blocked = ConcurrentHashMap.newKeySet();
    private static final Set<Path> recovered = ConcurrentHashMap.newKeySet();

    static boolean recovered(Path file) {
        return recovered.contains(file);
    }

    private static <T> T checked(Path file, long budget, Function<CompoundTag, T> decode)
            throws IOException {
        try {
            CompoundTag root = InventoryFrames.read(file, budget);
            if (!(root.get("Entries") instanceof ListTag))
                throw new IOException("Missing Entries list");
            return java.util.Objects.requireNonNull(decode.apply(root));
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid inventory database " + file, invalid);
        }
    }

    static <T> T read(Path file, long budget, Function<CompoundTag, T> decode) throws IOException {
        Path backup = file.resolveSibling(file.getFileName() + ".bak");
        IOException failure = null;
        for (Path path : java.util.List.of(file, backup)) {
            if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) continue;
            try {
                T value = checked(path, budget, decode);
                if (path.equals(backup)) {
                    recovered.add(file);
                    LoggerFactory.getLogger("StoragePreview")
                            .warn("Recovered inventory from {}", backup, failure);
                } else recovered.remove(file);
                blocked.remove(file);
                return value;
            } catch (IOException error) {
                if (failure == null) failure = error;
                else failure.addSuppressed(error);
            }
        }
        if (failure != null) {
            reportFailure();
            blocked.add(file);
            throw failure;
        }
        blocked.remove(file);
        recovered.remove(file);
        return null;
    }

    static <T> void write(Path file, CompoundTag root, long budget, Function<CompoundTag, T> decode)
            throws IOException {
        if (blocked.contains(file))
            throw new InvalidSave("Not overwriting unreadable database " + file, null);
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Path backup = file.resolveSibling(file.getFileName() + ".bak");
        Path mirror = backup.resolveSibling(backup.getFileName() + ".tmp");
        if (Files.isSymbolicLink(tmp) || Files.isSymbolicLink(mirror))
            throw new IOException("Unexpected temporary link");
        NbtIo.writeCompressed(root, tmp);
        try {
            checked(tmp, budget, decode);
        } catch (IOException invalid) {
            Throwable cause = invalid;
            while (cause != null && !(cause instanceof NbtAccounterException))
                cause = cause.getCause();
            if (cause == null || root.getListOrEmpty("Entries").size() < 2)
                throw new InvalidSave("Snapshot validation failed: " + file, invalid);
            try {
                InventoryFrames.split(tmp, root);
                checked(tmp, budget, decode);
            } catch (IOException rejected) {
                invalid.addSuppressed(rejected);
                throw new InvalidSave(
                        "Snapshot exceeds limits or failed validation: " + file, invalid);
            }
        }
        sync(tmp);
        if (recovered.contains(file) && Files.exists(file)) {
            Files.copy(
                    file,
                    file.resolveSibling(file.getFileName() + ".unreadable-" + UUID.randomUUID()));
        }
        Files.copy(tmp, mirror, StandardCopyOption.REPLACE_EXISTING);
        sync(mirror);
        PersistentInventoryStore.replace(tmp, file);
        recovered.remove(file);
        PersistentInventoryStore.replace(mirror, backup);
    }

    static void sync(Path path) throws IOException {
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.WRITE)) {
            channel.force(true);
        }
    }

    private SafeNbt() {}
}
