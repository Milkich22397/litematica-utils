package dev.asaul.litematicainventories;

import dev.asaul.litematicainventories.mixin.SchematicThumbnailAccess;

import fi.dy.masa.litematica.schematic.SchematicMetadata;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

public final class SchematicCardQueue {
    private final Set<Path> checked = new HashSet<>();
    private final Set<Path> oversized = new HashSet<>();
    private final Map<Path, CompletableFuture<SchematicMetadata>> pending = new HashMap<>();

    public void update(Path visiblePath, SchematicThumbnailAccess browser) {
        var jobs = pending.entrySet().iterator();
        while (jobs.hasNext()) {
            var job = jobs.next();
            var result = job.getValue();
            if (!result.isDone()) continue;
            var path = job.getKey();
            jobs.remove();
            if (result.isCompletedExceptionally()) continue;
            var metadata = result.getNow(null);
            checked.add(path);
            if (metadata == null) continue;
            if (SchematicCardPreview.tooLarge(metadata)) {
                oversized.add(path);
            } else if (!browser.storages$previews().containsKey(path)) {
                browser.storages$createPreview(path, metadata);
            }
        }
        if (!checked.contains(visiblePath)) {
            pending.computeIfAbsent(visiblePath, SchematicCardPreview::request);
        }
    }

    public boolean tooLarge(Path path) {
        return oversized.contains(path);
    }

    public boolean loading(Path path) {
        return !checked.contains(path);
    }

    public void clear() {
        checked.clear();
        oversized.clear();
        pending.clear();
    }
}
