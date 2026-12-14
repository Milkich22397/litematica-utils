package dev.asaul.litematicainventories;

import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SubRegionPlacement;
import fi.dy.masa.litematica.util.PositionUtils;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;

final class PlacementPreviewScene {
    private static final int MAX_CELLS = 1_000_000;
    private static final int MARGIN = 24;
    private static final int CELLS_PER_TICK = 20_000;

    record Transform(BlockPos origin, Rotation rotation, Mirror mirror) {
        static Transform of(SchematicPlacement placement) {
            return new Transform(
                    placement.getOrigin(), placement.getRotation(), placement.getMirror());
        }
    }

    record Bounds(BlockPos min, BlockPos max) {
        Bounds surroundings(int margin) {
            return new Bounds(
                    min.offset(-margin, -margin, -margin),
                    max.offset(margin, Math.min(8, margin), margin));
        }

        boolean contains(Bounds other) {
            return min.getX() <= other.min.getX()
                    && min.getY() <= other.min.getY()
                    && min.getZ() <= other.min.getZ()
                    && max.getX() >= other.max.getX()
                    && max.getY() >= other.max.getY()
                    && max.getZ() >= other.max.getZ();
        }

        long volume() {
            long width = (long) max.getX() - min.getX() + 1,
                    height = (long) max.getY() - min.getY() + 1,
                    depth = (long) max.getZ() - min.getZ() + 1;
            return Math.min(width, MAX_CELLS + 1L)
                    * Math.min(height, MAX_CELLS + 1L)
                    * Math.min(depth, MAX_CELLS + 1L);
        }
    }

    static Bounds bounds(SchematicPlacement placement, Transform draft) {
        var regions = placement.getEnabledRelativeSubRegionPlacements();
        if (regions.isEmpty()) return null;
        var min =
                new BlockPos.MutableBlockPos(
                        Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE);
        var max =
                new BlockPos.MutableBlockPos(
                        Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE);
        for (var entry : regions.entrySet()) {
            var size = placement.getSchematic().getAreaSize(entry.getKey());
            if (size == null) continue;
            var sub = entry.getValue();
            var offset = offset(draft, sub);
            include(transform(BlockPos.ZERO, draft, sub).offset(offset), min, max);
            include(
                    transform(PositionUtils.getRelativeEndPositionFromAreaSize(size), draft, sub)
                            .offset(offset),
                    min,
                    max);
        }
        return min.getX() > max.getX() ? null : new Bounds(min.immutable(), max.immutable());
    }

    private static BlockPos offset(Transform draft, SubRegionPlacement sub) {
        return draft.origin()
                .offset(
                        PositionUtils.getTransformedBlockPos(
                                sub.getPos(), draft.mirror(), draft.rotation()));
    }

    private static BlockPos transform(BlockPos pos, Transform draft, SubRegionPlacement sub) {
        return PositionUtils.getTransformedBlockPos(
                PositionUtils.getTransformedBlockPos(pos, draft.mirror(), draft.rotation()),
                sub.getMirror(),
                sub.getRotation());
    }

    private static void include(
            BlockPos p, BlockPos.MutableBlockPos min, BlockPos.MutableBlockPos max) {
        min.set(
                Math.min(min.getX(), p.getX()),
                Math.min(min.getY(), p.getY()),
                Math.min(min.getZ(), p.getZ()));
        max.set(
                Math.max(max.getX(), p.getX()),
                Math.max(max.getY(), p.getY()),
                Math.max(max.getZ(), p.getZ()));
    }

    static final class Capture {
        final Bounds focus, area;
        final int margin;
        final Long2ObjectOpenHashMap<BlockState> world = new Long2ObjectOpenHashMap<>();
        private final BlockPos.MutableBlockPos cursor;
        private final int minY, maxY;
        boolean incomplete, done;

        Capture(Bounds focus, ClientLevel level) {
            this.focus = focus;
            int padding = MARGIN;
            while (padding > 0 && focus.surroundings(padding).volume() > MAX_CELLS) padding--;
            margin = padding;
            area = focus.surroundings(padding);
            minY = Math.max(level.getMinY(), area.min().getY());
            maxY = Math.min(level.getMinY() + level.getHeight() - 1, area.max().getY());
            cursor = area.min().mutable();
            cursor.setY(minY);
            done = minY > maxY || area.volume() > MAX_CELLS;
        }

        boolean tooLarge() {
            return area.volume() > MAX_CELLS;
        }

        void tick(ClientLevel level) {
            int remaining = CELLS_PER_TICK;
            while (!done && remaining > 0) {
                int x = cursor.getX(), z = cursor.getZ(), y = cursor.getY();
                var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                if (chunk == null) {
                    incomplete = true;
                    remaining--;
                } else {
                    while (y <= maxY && remaining > 0) {
                        if (chunk.getSection(chunk.getSectionIndex(y)).hasOnlyAir()) {
                            y = ((y >> 4) + 1) << 4;
                            remaining--;
                            continue;
                        }
                        cursor.setY(y++);
                        var state = chunk.getBlockState(cursor);
                        if (!state.isAir()) world.put(cursor.asLong(), state);
                        remaining--;
                    }
                    if (y <= maxY) {
                        cursor.setY(y);
                        return;
                    }
                }
                int nextX = x == area.max().getX() ? area.min().getX() : x + 1;
                int nextZ = x == area.max().getX() ? z + 1 : z;
                done = nextZ > area.max().getZ();
                cursor.set(nextX, minY, nextZ);
            }
        }
    }

    static Long2ObjectOpenHashMap<BlockState> composite(
            Capture capture, SchematicPlacement placement, Transform draft, boolean after) {
        return after ? composite(capture, snapshot(placement), draft, true) : capture.world;
    }

    record Region(
            BlockPos offset,
            Rotation rotation,
            Mirror mirror,
            BlockPos size,
            BlockState[] blocks) {}

    static java.util.List<Region> snapshot(SchematicPlacement placement) {
        var regions = new java.util.ArrayList<Region>();
        var schematic = placement.getSchematic();
        long remaining = MAX_CELLS;
        for (var entry : placement.getEnabledRelativeSubRegionPlacements().entrySet()) {
            var sub = entry.getValue();
            var size = schematic.getAreaSize(entry.getKey());
            var blocks = schematic.getSubRegionContainer(entry.getKey());
            if (size == null || blocks == null) continue;
            int sx = Math.abs(size.getX()), sy = Math.abs(size.getY()), sz = Math.abs(size.getZ());
            if (sx <= 0 || sy <= 0 || sz <= 0 || (long) sx * sz > remaining / sy) return null;
            int volume = sx * sy * sz;
            remaining -= volume;
            var states = new BlockState[volume];
            int i = 0;
            for (int y = 0; y < sy; y++)
                for (int z = 0; z < sz; z++)
                    for (int x = 0; x < sx; x++) states[i++] = blocks.get(x, y, z);
            regions.add(
                    new Region(
                            sub.getPos().immutable(),
                            sub.getRotation(),
                            sub.getMirror(),
                            size.immutable(),
                            states));
        }
        return java.util.List.copyOf(regions);
    }

    static Long2ObjectOpenHashMap<BlockState> composite(
            Capture capture, java.util.List<Region> regions, Transform draft, boolean after) {
        if (!after) return capture.world;
        if (regions == null) return null;
        var result = new Long2ObjectOpenHashMap<>(capture.world);
        for (var region : regions) {
            var size = region.size();
            int sx = Math.abs(size.getX()), sy = Math.abs(size.getY()), sz = Math.abs(size.getZ());
            var offset =
                    draft.origin()
                            .offset(
                                    PositionUtils.getTransformedBlockPos(
                                            region.offset(), draft.mirror(), draft.rotation()));
            var corner =
                    new BlockPos(
                            Math.min(0, size.getX() + 1),
                            Math.min(0, size.getY() + 1),
                            Math.min(0, size.getZ() + 1));
            var rotation = draft.rotation().getRotated(region.rotation());
            var stateMirror = region.mirror();
            if (draft.rotation() == Rotation.CLOCKWISE_90
                    || draft.rotation() == Rotation.COUNTERCLOCKWISE_90) {
                if (stateMirror == Mirror.LEFT_RIGHT) stateMirror = Mirror.FRONT_BACK;
                else if (stateMirror == Mirror.FRONT_BACK) stateMirror = Mirror.LEFT_RIGHT;
            }
            var stateCache = new java.util.IdentityHashMap<BlockState, BlockState>();
            int[] worldX = new int[sx * sz], worldZ = new int[sx * sz];
            for (int z = 0; z < sz; z++)
                for (int x = 0; x < sx; x++) {
                    var base =
                            PositionUtils.getTransformedBlockPos(
                                    corner.offset(x, 0, z), draft.mirror(), draft.rotation());
                    var pos =
                            PositionUtils.getTransformedBlockPos(
                                            base, region.mirror(), region.rotation())
                                    .offset(offset);
                    worldX[z * sx + x] = pos.getX();
                    worldZ[z * sx + x] = pos.getZ();
                }
            for (int y = 0; y < sy; y++)
                for (int z = 0; z < sz; z++)
                    for (int x = 0; x < sx; x++) {
                        var state = region.blocks()[(y * sz + z) * sx + x];
                        if (state.isAir()) continue;
                        var transformed = stateCache.get(state);
                        if (transformed == null) {
                            transformed =
                                    state.mirror(draft.mirror())
                                            .mirror(stateMirror)
                                            .rotate(rotation);
                            stateCache.put(state, transformed);
                        }
                        int column = z * sx + x;
                        result.put(
                                BlockPos.asLong(
                                        worldX[column],
                                        offset.getY() + corner.getY() + y,
                                        worldZ[column]),
                                transformed);
                    }
        }
        return result;
    }

    private PlacementPreviewScene() {}
}
