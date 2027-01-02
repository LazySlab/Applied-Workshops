package dev.appliedworkshops;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import mekanism.api.math.FloatingLong;
import mekanism.common.tile.base.TileEntityMekanism;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.jetbrains.annotations.Nullable;

/** How far what is stored stands apart. Nothing that works at a distance may reach what belongs to somebody else. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class PlotTests {
    private static final BlockState PLANKS = Blocks.OAK_PLANKS.defaultBlockState();

    /** Ground that nobody else gets, so that two sets in a row are neighbours. */
    private static <T> T alone(ServerLevel rooms, int ring, Supplier<T> moves) {
        var own = new MachineSites();
        ObfuscationReflectionHelper.setPrivateValue(MachineSites.class, own, ring * ring, "nextPlot");
        return alone(rooms, own, moves);
    }
    private static <T> T alone(ServerLevel rooms, MachineSites own, Supplier<T> moves) {
        Map<String, SavedData> files = ObfuscationReflectionHelper.getPrivateValue(DimensionDataStorage.class, rooms.getDataStorage(), "cache");
        var sites = files.put("appliedworkshops_sites", own);
        try {
            return moves.get();
        } finally {
            if (sites == null) files.remove("appliedworkshops_sites");
            else files.put("appliedworkshops_sites", sites);
        }
    }

    private static @Nullable Component store(Stay t) { return AreaMover.store(t.r.core, t.r.shop, t.selection(), t.r.owner); }

    private static void fire(ServerLevel rooms, BlockPos at) {
        if (rooms.getBlockEntity(at) instanceof TileEntityMekanism laser) laser.getEnergyContainers(null).get(0).setEnergy(FloatingLong.create(1_000_000_000L));
    }

    /** Each is aimed at the other, out of the open side of its box. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void laserAndTheNextSet(GameTestHelper h) {
        var size = new Vec3i(5, 3, 5);
        var first = new Stay(h, size);
        var second = new Stay(first.r, first.home, first.origin.east(6), size);
        for (var t : List.of(first, second)) {
            for (BlockPos pos : BlockPos.betweenClosed(0, 0, 0, 4, 2, 4)) t.set(pos.getX(), pos.getY(), pos.getZ(), PLANKS);
            int x = t == first ? 0 : 4;
            t.install(x, 1, 2, "mekanism:laser");
            t.home.setBlockAndUpdate(t.at(x, 1, 2), t.home.getBlockState(t.at(x, 1, 2)).setValue(BlockStateProperties.FACING, t == first ? Direction.WEST : Direction.EAST));
        }
        alone(first.rooms, 1000, () -> {
            first.r.ok(store(first));
            first.r.ok(store(second));
            return null;
        });
        first.stored = first.r.shop.machines.get(0);
        second.stored = first.r.shop.machines.get(1);
        BlockPos gap = first.stored.pos.subtract(second.stored.pos);
        h.assertTrue(gap.getX() > 0 && gap.getY() == 0 && gap.getZ() == 0, "No neighbours: " + gap);
        h.onEachTick(() -> {
            fire(first.rooms, first.at(0, 1, 2));
            fire(first.rooms, second.at(4, 1, 2));
        });
        h.startSequence().thenIdle(200).thenExecute(() -> {
            for (var t : List.of(first, second)) for (BlockPos pos : BlockPos.betweenClosed(0, 0, 0, 4, 2, 4)) {
                h.assertTrue(!t.rooms.isEmptyBlock(t.corner().offset(pos)), (t == first ? "First" : "Second") + " has a hole at " + pos.toShortString() + ", " + gap.getX() + " apart");
            }
        }).thenSucceed();
    }

    /** In a bay there is no more than a port between it and the next machine. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void laserInABay(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var t = new Stay(r, r.level, r.top, new Vec3i(1, 1, 1));
        t.install(0, 0, 0, "mekanism:laser");
        r.level.setBlockAndUpdate(r.top, r.level.getBlockState(r.top).setValue(BlockStateProperties.FACING, Direction.EAST));
        r.ok(MachineMover.upload(r.core, r.shop, r.owner));
        r.level.setBlockAndUpdate(r.top, Blocks.BARREL.defaultBlockState());
        r.ok(MachineMover.upload(r.core, r.shop, r.owner));
        BlockPos laser = r.shop.machines.get(0).pos, barrel = r.shop.machines.get(1).pos;
        h.assertTrue(barrel.subtract(laser).equals(new Vec3i(4, 0, 0)), "No neighbours: " + laser + " and " + barrel);
        h.onEachTick(() -> fire(r.storage, laser));
        h.startSequence().thenIdle(200).thenExecute(() -> h.assertTrue(r.storage.getBlockState(barrel).is(Blocks.BARREL), "The barrel next to it is " + r.storage.getBlockState(barrel))).thenSucceed();
    }

    /** From a save with the old, narrow plots: what stands there stays, and whatever comes now keeps away from it just as from everything else. */
    @GameTest(template = "empty")
    public static void plotsAreFurtherApart(GameTestHelper h) {
        var r = new AssetTests.Rig(h);
        var size = new Vec3i(Area.MAX_EDGE, Area.MAX_EDGE, Area.MAX_EDGE);
        for (int before : new int[] {0, 1, 2, 4, 5, 9, 10, 17, 30, 100}) {
            var old = new ArrayList<BlockPos>();
            for (int n = 0; n < before; n++) {
                int ring = (int) Math.sqrt(n), edge = n - ring * ring;
                old.add(new ChunkPos(-4 - 4 * Math.min(edge, ring), -4 - 4 * Math.min(2 * ring - edge, ring)).getBlockAt(1, 64, 1));
            }
            var tag = new CompoundTag();
            tag.putInt("NextPlot", before);
            if (before > 0) tag.putLongArray("EmptyPlots", new long[] {ChunkPos.asLong(old.get(0))});
            alone(r.storage, MachineSites.read(tag), () -> {
                var all = new ArrayList<>(old);
                for (int i = 0; i < 12; i++) {
                    if (i == 6 && before > 1) release(r, old.get(old.size() - 1), size); // Somebody takes one of those out.
                    BlockPos next = MachineSites.allocate(r.storage, size);
                    for (BlockPos other : all) {
                        int gap = Math.max(Math.abs(next.getX() - other.getX()), Math.abs(next.getZ() - other.getZ())) - Area.MAX_EDGE;
                        h.assertTrue(gap >= 110, "After " + before + " old ones, " + next.toShortString() + " is only " + gap + " from " + other.toShortString());
                    }
                    h.assertTrue(next.getX() + Area.MAX_EDGE < -110 && next.getZ() + Area.MAX_EDGE < -110, "Too close to the single machines: " + next.toShortString());
                    all.add(next);
                }
                BlockPos last = all.get(all.size() - 1);
                release(r, last, size);
                h.assertTrue(last.equals(MachineSites.allocate(r.storage, size)), "A new plot is not used again");
                return null;
            });
        }
        h.succeed();
    }

    private static void release(AssetTests.Rig r, BlockPos plot, Vec3i size) {
        MachineSites.release(r.storage, r.room, new Machine(UUID.randomUUID(), plot, Direction.NORTH, ItemStack.EMPTY, new Area(size, 1, GlobalPos.of(r.level.dimension(), plot), BlockPos.ZERO)));
    }
}
