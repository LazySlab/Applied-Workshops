package dev.appliedworkshops;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;

/**
 * An installation stored as one piece. {@link Machine#pos} is the lowest corner of its box in the rooms, and home the
 * same corner where the player took it from. Main is the block the player picked first, counted from that corner: it
 * names the installation, and is the first one to be served and to get soul surges. Ties is for {@link Ties#recall}.
 */
record Area(Vec3i size, int bays, GlobalPos home, BlockPos main, CompoundTag ties) {
    static final int MAX_EDGE = 18;

    Area(Vec3i size, int bays, GlobalPos home, BlockPos main) { this(size, bays, home, main, new CompoundTag()); }

    Area {
        for (var axis : net.minecraft.core.Direction.Axis.VALUES) {
            int edge = size.get(axis), at = main.get(axis);
            if (edge < 1 || edge > MAX_EDGE || at < 0 || at >= edge) throw new IllegalArgumentException("Invalid area " + size + ", " + main);
        }
        if (bays < 1) throw new IllegalArgumentException("Invalid bay count " + bays);
    }

    /** One number for a block in here, counted from the lowest corner. The screen uses it as well. */
    static int place(Vec3i spot) { return spot.getX() | spot.getZ() << 5 | spot.getY() << 10; }
    static BlockPos spot(int place) { return new BlockPos(place & 31, place >> 10, place >> 5 & 31); }
    boolean holds(int place) {
        var spot = spot(place);
        return place >= 0 && spot.getX() < size.getX() && spot.getY() < size.getY() && spot.getZ() < size.getZ();
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.putIntArray("Size", new int[] {size.getX(), size.getY(), size.getZ()});
        tag.putInt("Bays", bays);
        tag.put("Home", GlobalPos.CODEC.encodeStart(NbtOps.INSTANCE, home).getOrThrow());
        tag.putIntArray("Main", new int[] {main.getX(), main.getY(), main.getZ()});
        if (!ties.isEmpty()) tag.put("Ties", ties);
        return tag;
    }

    static Area load(CompoundTag tag) {
        int[] size = tag.getIntArray("Size"), main = tag.getIntArray("Main");
        if (size.length != 3 || main.length != 3) throw new IllegalArgumentException("Invalid area " + tag);
        return new Area(new Vec3i(size[0], size[1], size[2]), tag.getInt("Bays"),
                GlobalPos.CODEC.parse(NbtOps.INSTANCE, tag.get("Home")).getOrThrow(), new BlockPos(main[0], main[1], main[2]), tag.getCompound("Ties"));
    }
}
