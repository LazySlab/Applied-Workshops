package dev.appliedworkshops;

import java.util.LinkedHashMap;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import org.jetbrains.annotations.Nullable;

/** What an installation looks like: every block in it, and what a client standing next to it would have been told about each. */
final class SetModel {
    /** Some tell their clients about all they hold. A picture does without that. */
    private static final int ONE = 8192, ALL = 400_000, STANDS = 100_000;

    private SetModel() {}

    private static BlockPos cell(Vec3i size, int i) { return new BlockPos(i % size.getX(), i / size.getX() / size.getZ(), i / size.getX() % size.getZ()); }
    static int count(Vec3i size) { return size.getX() * size.getY() * size.getZ(); }
    static BlockPos[] cells(Vec3i size) { return IntStream.range(0, count(size)).mapToObj(i -> cell(size, i)).toArray(BlockPos[]::new); }

    /** Machines light up and go dark all the time. It is another picture only once there is another block. */
    static Block[] blocks(ServerLevel level, Machine set) {
        var size = set.area.size();
        var all = new Block[count(size)];
        for (int i = 0; i < all.length; i++) all[i] = level.getBlockState(set.pos.offset(cell(size, i))).getBlock();
        return all;
    }

    static CompoundTag of(ServerLevel level, Machine set) {
        var size = set.area.size();
        var palette = new LinkedHashMap<BlockState, Integer>();
        var cells = new int[count(size)];
        var tiles = new ListTag();
        int left = ALL;
        for (int i = 0; i < cells.length; i++) {
            var pos = set.pos.offset(cell(size, i));
            var state = level.getBlockState(pos);
            cells[i] = palette.computeIfAbsent(state, any -> palette.size());
            var tile = state.hasBlockEntity() ? level.getBlockEntity(pos) : null;
            var told = tile == null ? null : told(tile, left);
            if (told == null) continue;
            left -= told.sizeInBytes();
            var entry = new CompoundTag();
            entry.putInt("cell", i);
            entry.put("told", told);
            tiles.add(entry);
        }
        var tag = new CompoundTag();
        tag.putUUID("id", set.id);
        tag.putInt("main", Area.place(set.area.main()));
        tag.putLong("corner", set.pos.asLong());
        tag.putIntArray("size", new int[] {size.getX(), size.getY(), size.getZ()});
        var states = new ListTag();
        palette.keySet().forEach(state -> states.add(NbtUtils.writeBlockState(state)));
        tag.put("palette", states);
        tag.putIntArray("cells", cells);
        tag.put("tiles", tiles);
        return tag;
    }

    private static @Nullable CompoundTag told(BlockEntity tile, int left) {
        try {
            var told = tile.getUpdateTag(tile.getLevel().registryAccess());
            return told.isEmpty() || told.sizeInBytes() > Math.min(ONE, left) ? null : told;
        } catch (RuntimeException | LinkageError silent) {
            return null; // Then it is drawn without.
        }
    }

    private static boolean holds(ServerLevel level, BlockEntity tile) {
        try {
            return level.getCapability(Capabilities.ItemHandler.BLOCK, tile.getBlockPos(), tile.getBlockState(), tile, null) != null;
        } catch (RuntimeException | LinkageError sided) {
            return false; // It wants to know who is asking.
        }
    }

    /** What lies on stands and in feeders. It comes and goes while the model stays the same, so it is told once more next to that. */
    static ListTag stands(ServerLevel level, Machine set) {
        var list = new ListTag();
        int left = STANDS;
        for (BlockPos pos : set.holders) {
            var tile = MachineContents.tile(level, pos);
            if (tile == null || MachineContents.hive(tile) || !holds(level, tile)) continue;
            var told = told(tile, left);
            if (told == null) continue;
            left -= told.sizeInBytes();
            var entry = new CompoundTag();
            entry.putInt("at", Area.place(pos.subtract(set.pos)));
            entry.put("told", told);
            list.add(entry);
        }
        return list;
    }
}
