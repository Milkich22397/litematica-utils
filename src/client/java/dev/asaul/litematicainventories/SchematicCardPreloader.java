package dev.asaul.litematicainventories;

import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.data.DataManager;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;

final class SchematicCardPreloader {
    private static final boolean EXTERNAL_PREVIEWS =
            FabricLoader.getInstance().isModLoaded("schematicpreview");
    private static final int MAX_FILES = 128;
    private static final int MAX_DIRECTORIES = 128;
    private static final int RESCAN_TICKS = 20 * 90;
    private static final SchematicCardPreloader INSTANCE = new SchematicCardPreloader();
    private final ArrayDeque<Path> waiting = new ArrayDeque<>();
    private CompletableFuture<List<Path>> scan;
    private CompletableFuture<?> loading;
    private Path root;
    private int countdown = 20;

    static void tick(Minecraft client) {
        if (EXTERNAL_PREVIEWS || client.level == null) return;
        Path directory;
        try {
            directory =
                    Configs.Generic.CUSTOM_SCHEMATIC_BASE_DIRECTORY_ENABLED.getBooleanValue()
                            ? Path.of(
                                    Configs.Generic.CUSTOM_SCHEMATIC_BASE_DIRECTORY
                                            .getStringValue())
                            : client.gameDirectory.toPath().resolve("schematics");
        } catch (java.nio.file.InvalidPathException malformed) {
            return;
        }
        INSTANCE.warm(directory.toAbsolutePath().normalize(), DataManager.getDirectoryCache());
    }

    void warm(Path directory, fi.dy.masa.malilib.gui.interfaces.IDirectoryCache recentDirectories) {
        if (!directory.equals(root)) {
            root = directory;
            waiting.clear();
            scan = null;
            countdown = 20;
        }
        if (scan != null && scan.isDone()) {
            waiting.addAll(scan.getNow(List.of()));
            scan = null;
        }
        if (loading != null && loading.isDone()) loading = null;
        if (loading == null && !waiting.isEmpty()) {
            loading = SchematicCardPreview.request(waiting.peekFirst());
            if (loading != null) waiting.removeFirst();
        }
        if (countdown > 0) countdown--;
        if (countdown != 0 || scan != null || loading != null || !waiting.isEmpty()) return;
        var roots = new LinkedHashSet<Path>();
        roots.add(directory);
        if (recentDirectories != null) {
            for (String context : List.of("schematic_load", "schematic_manager")) {
                var recent = recentDirectories.getCurrentDirectoryForContext(context);
                if (recent != null) roots.add(recent.toAbsolutePath().normalize());
            }
        }
        scan =
                CompletableFuture.supplyAsync(() -> findSchematics(roots))
                        .exceptionally(error -> List.of());
        countdown = RESCAN_TICKS;
    }

    static List<Path> findSchematics(Iterable<Path> roots) {
        var directories = new LinkedHashSet<Path>();
        roots.forEach(directories::add);
        var browse = new ArrayDeque<>(directories);
        var files = new LinkedHashSet<Path>();
        while (!browse.isEmpty() && files.size() < MAX_FILES) {
            var directory = browse.removeFirst();
            if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) continue;
            try (var entries = Files.newDirectoryStream(directory)) {
                for (var entry : entries) {
                    if (directories.size() < MAX_DIRECTORIES
                            && Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
                        if (directories.add(entry)) browse.addLast(entry);
                    } else if (isLitematic(entry.getFileName().toString())
                            && Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                        files.add(entry);
                        if (files.size() == MAX_FILES) break;
                    }
                }
            } catch (IOException
                    | java.nio.file.DirectoryIteratorException
                    | SecurityException ignored) {
            }
        }
        return List.copyOf(files);
    }

    static boolean isLitematic(String name) {
        String extension = ".litematic";
        return name.regionMatches(
                true, name.length() - extension.length(), extension, 0, extension.length());
    }

    SchematicCardPreloader() {}
}
