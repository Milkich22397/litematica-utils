package dev.asaul.litematicainventories;

import dev.asaul.litematicainventories.mixin.SchematicThumbnailAccess;
import fi.dy.masa.litematica.schematic.SchematicMetadata;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

// Состояние одного браузера в клиентском потоке. Текстура загружается после завершения задачи
public final class SchematicCardQueue {
    private static final int MAX_PENDING = 8;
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
            // Если очередь заполнена, повторить попытку для видимой карточки позже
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
        if (pending.size() < MAX_PENDING && !checked.contains(visiblePath)) {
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
        // Задачи общие для браузеров и фоновой загрузки
        pending.clear();
    }
}
