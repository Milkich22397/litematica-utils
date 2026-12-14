package dev.asaul.litematicainventories;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.*;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import java.util.*;

public final class ContainerRecorder {
    private record Candidate(ClientLevel world, BlockPos pos, BlockState state, long time) {}

    public static final class Opening {
        public final ClientLevel world;
        public final AbstractContainerMenu menu;
        public final ContainerMenuAdapter adapter;
        public final String server, dimension;
        public final List<BlockState> states;
        public final long created = System.currentTimeMillis();
        public final UUID playerId;
        public final TrackedStorageStore.Key trackingKey;
        public boolean synchronizedMenu;
        private List<ItemStack> previous;
        private long lastRecorded;
        private List<ItemStack> observedItems;
        List<ItemStack> resourcePrevious;

        Opening(ClientLevel w, AbstractContainerMenu m, ContainerMenuAdapter a) {
            world = w;
            menu = m;
            adapter = a;
            var c = Minecraft.getInstance();
            playerId = c.player.getUUID();
            server = SessionContext.serverId(c);
            dimension = SessionContext.dimensionId(c);
            states = new ArrayList<>(a.halves().stream().map(w::getBlockState).toList());
            trackingKey = TrackedStorageStore.createKey(this);
        }
    }

    private static Candidate candidate;
    private static Opening active;

    public static Opening active() {
        return active;
    }

    private static void endOpening() {
        active = null;
        StorageOverlayRenderer.reset();
    }

    public static void disconnected() {
        endOpening();
        candidate = null;
        status = "";
    }

    public static String status = "";

    public static void initialize() {
        UseBlockCallback.EVENT.register(
                (p, w, h, hit) -> {
                    if (h == InteractionHand.MAIN_HAND && w instanceof ClientLevel cw)
                        candidate =
                                new Candidate(
                                        cw,
                                        hit.getBlockPos().immutable(),
                                        cw.getBlockState(hit.getBlockPos()),
                                        System.currentTimeMillis());
                    return InteractionResult.PASS;
                });
        ScreenEvents.AFTER_INIT.register(
                (c, s, w, h) -> {
                    if (!(s instanceof AbstractContainerScreen<?> screen)) return;
                    if (active != null && active.menu == screen.getMenu()) return;
                    Candidate hit = candidate;
                    candidate = null;
                    endOpening();
                    status = "";
                    if (hit == null
                            || hit.world != c.level
                            || System.currentTimeMillis() - hit.time > 2000
                            || c.player == null
                            || c.player.blockPosition().distSqr(hit.pos) > 100
                            || !c.level.getBlockState(hit.pos).equals(hit.state)) return;
                    ContainerMenuAdapter a =
                            ContainerMenuAdapter.create(screen.getMenu(), hit.pos, hit.state);
                    if (a == null) {
                        status = "unsupported";
                        ScreenEvents.remove(s).register(removed -> status = "");
                        return;
                    }
                    for (BlockPos pos : a.halves())
                        if (!ClientChunks.loaded(c.level, pos)
                                || c.level.getBlockEntity(pos) == null) return;
                    Opening opening = new Opening(c.level, screen.getMenu(), a);
                    active = opening;
                    StorageLocator.opened(opening);
                    ScreenEvents.remove(s)
                            .register(
                                    removed -> {
                                        if (active == opening) {
                                            snapshotMenu(opening);
                                            endOpening();
                                            PlacementInventories.flush();
                                            SessionInventoryCache.flush();
                                            TrackedStorageStore.flush();
                                        }
                                    });
                });
        ClientTickEvents.END_CLIENT_TICK.register(
                c -> {
                    if (candidate != null
                            && (candidate.world != c.level
                                    || System.currentTimeMillis() - candidate.time > 2000))
                        candidate = null;
                    if (active != null
                            && (active.world != c.level
                                    || c.player == null
                                    || c.player.containerMenu != active.menu
                                    || !SessionContext.serverId(c).equals(active.server))) {
                        endOpening();
                        candidate = null;
                        SessionInventoryCache.flush();
                    }
                    if (active != null) received(active.menu.containerId, false);
                });
    }

    private static boolean validate(Opening o) {
        for (int i = 0; i < o.adapter.halves().size(); i++) {
            if (!ClientChunks.loaded(o.world, o.adapter.halves().get(i))) {
                endOpening();
                return false;
            }
            var current = o.world.getBlockState(o.adapter.halves().get(i));
            if (!ContainerMenuAdapter.identityState(current)
                    .equals(ContainerMenuAdapter.identityState(o.states.get(i)))) {
                for (BlockPos p : o.adapter.halves())
                    SessionInventoryCache.remove(new CacheKey(o.server, o.dimension, p));
                endOpening();
                return false;
            }
            if (!current.equals(o.states.get(i))) {
                o.states.set(i, current);
                o.previous = null;
            }
        }
        return true;
    }

    public static void received(int id, boolean full) {
        Opening o = active;
        var c = Minecraft.getInstance();
        if (o == null
                || o.world != c.level
                || c.player == null
                || c.player.containerMenu != o.menu
                || id != o.menu.containerId) return;
        if (full) o.synchronizedMenu = true;
        snapshotMenu(o);
    }

    private static void snapshotMenu(Opening o) {
        if (!o.synchronizedMenu || Minecraft.getInstance().level != o.world || !validate(o)) return;
        boolean resources =
                StorageSettings.INSTANCE.resourceTracking && TrackedStorageStore.tracked(o);
        boolean schematic = SessionInventoryCache.isRecording() && !TrackedStorageStore.personal(o);

        if (!o.adapter.matchesItems(o.observedItems)) o.observedItems = o.adapter.copyItems();
        safelyRecord(() -> PlacementInventories.observe(o, o.observedItems));
        if (resources) safelyRecord(() -> TrackedStorageStore.observe(o, o.observedItems));
        if (schematic) safelyRecord(() -> writeMenu(o, o.observedItems));
    }

    private static long reportAfter;

    static boolean safelyRecord(Runnable action) {
        try {
            action.run();
            return true;
        } catch (RuntimeException error) {
            serializationFailure(error);
            return false;
        }
    }

    static void serializationFailure(RuntimeException error) {
        long now = System.currentTimeMillis();
        if (now < reportAfter) return;
        reportAfter = now + 10000;
        String message = "Inventory serialization failed: " + error.getMessage();
        org.slf4j.LoggerFactory.getLogger("StoragePreview").error(message, error);
        var player = Minecraft.getInstance().player;
        if (player != null)
            player.sendOverlayMessage(
                    net.minecraft.network.chat.Component.translatable(
                            "storage.serialization_error"));
    }

    private static void writeMenu(Opening o, List<ItemStack> items) {
        long now = System.currentTimeMillis();
        if (o.previous != null
                && InventoryData.matches(o.previous, items)
                && now - o.lastRecorded < 60_000) return;
        var snapshots = new LinkedHashMap<CacheKey, ContainerSnapshot>();
        for (int i = 0; i < o.adapter.halves().size(); i++) {
            BlockPos pos = o.adapter.halves().get(i);
            var be = o.world.getBlockEntity(pos);
            if (be == null) continue;
            int size = o.adapter.halfSize();
            CompoundTag tag =
                    InventoryData.encode(
                            items.subList(i * size, (i + 1) * size), o.world.registryAccess());
            tag.putString(
                    "id", BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType()).toString());
            snapshots.put(
                    new CacheKey(o.server, o.dimension, pos),
                    new ContainerSnapshot(
                            BuiltInRegistries.BLOCK.getKey(o.states.get(i).getBlock()).toString(),
                            o.states.get(i).toString(),
                            size,
                            System.currentTimeMillis(),
                            SharedConstants.getCurrentVersion().dataVersion().version(),
                            tag));
        }
        snapshots.forEach(SessionInventoryCache::put);
        o.previous = items;
        o.lastRecorded = now;
    }

    public static void recordingChanged() {
        if (active != null) active.previous = null;
    }
}
