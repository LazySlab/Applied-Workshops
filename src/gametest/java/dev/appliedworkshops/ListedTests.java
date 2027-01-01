package dev.appliedworkshops;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.core.definitions.AEItems;
import java.util.List;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import tv.soaryn.xycraft.core.content.blocks.CoreStateProperties;
import tv.soaryn.xycraft.core.content.registries.CoreAttachments;
import tv.soaryn.xycraft.core.content.systems.ServerBlockTickSystem;
import tv.soaryn.xycraft.machines.content.registries.MachinesSystems;

/** XyCraft does not ask its blocks for a ticker. It goes through lists of places in the level, and a block gets onto them when it is placed. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class ListedTests {
    private static final Vec3i SIZE = new Vec3i(3, 4, 5);
    private static final BlockPos WATER = new BlockPos(1, 1, 1), ORE = new BlockPos(1, 1, 2), LAVA = new BlockPos(1, 1, 3), EXTRACTOR = new BlockPos(1, 2, 2), BARREL = new BlockPos(1, 3, 2),
            PUMP = new BlockPos(0, 2, 0), TANK = new BlockPos(0, 3, 0);

    private static BlockState facing(String id, Direction side) {
        return AutoRig.block(id).defaultBlockState().setValue(CoreStateProperties.StateDirection, side);
    }

    /** Whether each of these is on its list there. */
    private static List<Boolean> known(ServerLevel level, BlockPos corner) {
        return List.of(listed(level, corner.offset(EXTRACTOR), MachinesSystems.Extractor.get()), listed(level, corner.offset(PUMP), MachinesSystems.HydroPump.get()),
                level.getData(CoreAttachments.HydrationVolumeData).getCenterPositions().contains(corner.offset(WATER)));
    }
    private static boolean listed(ServerLevel level, BlockPos pos, ServerBlockTickSystem<?> system) {
        var chunk = system.getData(level).map().get(ChunkPos.asLong(pos));
        return chunk != null && chunk.contains(pos.asLong());
    }

    /**
     * An extractor makes a cobblestone from water, lava and another one every 30 ticks, and a pump fills a tank. Outside, inside and home again they
     * go on right away: by chance they would get onto the list again, but that takes a minute, and XyCraft complains about those that have left without a word.
     */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void extractorAndPump(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var r = rig.r;
        var t = new LooseItemsTests.Inside(h, SIZE, r.owner);
        for (int x = 0; x < 3; x++) for (int z = 0; z < 5; z++) for (int y = 0; y < 2; y++) t.set(x, y, z, Blocks.STONE.defaultBlockState());
        r.level.setBlockAndUpdate(t.origin.offset(WATER), AutoRig.block("xycraft_machines:water_block").defaultBlockState());
        r.level.setBlockAndUpdate(t.origin.offset(ORE), Blocks.COBBLESTONE.defaultBlockState());
        r.level.setBlockAndUpdate(t.origin.offset(LAVA), Blocks.LAVA.defaultBlockState());
        r.level.setBlockAndUpdate(t.origin.offset(BARREL), Blocks.BARREL.defaultBlockState());
        r.level.setBlockAndUpdate(t.origin.offset(EXTRACTOR), facing("xycraft_machines:extractor", Direction.DOWN));
        r.level.setBlockAndUpdate(t.origin.offset(TANK), AutoRig.block("mekanism:basic_fluid_tank").defaultBlockState());
        r.level.setBlockAndUpdate(t.origin.offset(PUMP), facing("xycraft_machines:hydro_pump", Direction.UP));
        IntSupplier stones = () -> ((Container) t.level().getBlockEntity(t.corner().offset(BARREL))).countItem(Items.COBBLESTONE);
        IntSupplier water = () -> t.level().getCapability(Capabilities.FluidHandler.BLOCK, t.corner().offset(TANK), Direction.UP).getFluidInTank(0).getAmount();
        int[] had = new int[2];
        List<Boolean> all = List.of(true, true, true), none = List.of(false, false, false);
        Runnable now = () -> {
            had[0] = stones.getAsInt();
            had[1] = water.getAsInt();
        };
        // The lists are only for what is there: the last place has to be off, and this one on.
        Runnable goesOn = () -> {
            h.assertTrue(known(t.level(), t.corner()).equals(all), "Not on the lists at " + t.corner() + ": " + known(t.level(), t.corner()));
            h.assertTrue(stones.getAsInt() > had[0] + 1 && water.getAsInt() > had[1], "Stands still with " + stones.getAsInt() + " stones after " + had[0] + ", and " + water.getAsInt() + " mB after " + had[1]);
        };
        BlockPos[] room = new BlockPos[1];
        h.startSequence().thenIdle(100).thenExecute(goesOn).thenExecute(() -> {
            now.run();
            Supplier<Component> alone = () -> {
                var pos = t.origin.offset(EXTRACTOR);
                return MachinePolicy.check(r.level, pos, r.level.getBlockState(pos), r.level.getBlockEntity(pos), r.owner);
            };
            h.assertTrue(AppliedWorkshops.message("multiblock").equals(alone.get()), "On its own it has nothing to extract: " + alone.get());
            t.goesIn(r.core, rig.w, t.origin.offset(EXTRACTOR));
            room[0] = t.stored.pos;
            h.assertTrue(known(r.level, t.origin).equals(none), "Still on the lists outside: " + known(r.level, t.origin));
        }).thenIdle(100).thenExecute(goesOn).thenExecute(() -> {
            now.run();
            t.leaves(rig.w, () -> AreaMover.putBack(r.core, rig.w, t.stored, r.owner));
            h.assertTrue(known(r.storage, room[0]).equals(none), "Still on the lists of the rooms: " + known(r.storage, room[0]));
        }).thenIdle(100).thenExecute(goesOn).thenSucceed();
    }

    /** A pump next to water shows as much of that as anybody asks for, without end, so it cannot be named. What we want is what it brings to the tank, and that takes its time. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void aPumpTakesItsTime(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.FLUID_CELL_64K.stack());
        var at = rig.ground(SIZE);
        for (int x = 0; x < 3; x++) for (int z = 0; z < 5; z++) for (int y = 0; y < 2; y++) rig.put(at, x, y, z, Blocks.STONE.defaultBlockState());
        rig.put(at, WATER.getX(), WATER.getY(), WATER.getZ(), AutoRig.block("xycraft_machines:water_block").defaultBlockState());
        rig.put(at, TANK.getX(), TANK.getY(), TANK.getZ(), AutoRig.block("mekanism:basic_fluid_tank").defaultBlockState());
        rig.put(at, PUMP.getX(), PUMP.getY(), PUMP.getZ(), facing("xycraft_machines:hydro_pump", Direction.UP));
        var set = rig.install(at, SIZE, PUMP);
        for (var side : Direction.values()) h.assertTrue(AppliedWorkshops.message("invalid").equals(MarkTests.mark(rig, set, at.offset(PUMP), side, 1, 2)), "It can be named " + side);
        MarkTests.out(h, rig.w, at.offset(TANK));
        var water = AEFluidKey.of(Fluids.WATER);
        h.startSequence().thenWaitUntil(() -> rig.online(water)).thenWaitUntil(() -> h.assertTrue(rig.count(water) > 0, "Nothing comes out")).thenIdle(200)
                .thenExecute(() -> h.assertTrue(rig.count(water) > 1000 && rig.count(water) < 100_000, rig.count(water) + " mB, but it brings 20 in a tick")).thenSucceed();
    }

    /** Without a chest behind it, what it extracts is for us. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void whatItMakesIsOurs(GameTestHelper h) { ours(h, false); }

    /** A full one is as good as none, and stays as it is. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void aFullChestBehindIt(GameTestHelper h) { ours(h, true); }

    private static void ours(GameTestHelper h, boolean chest) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var at = rig.ground(SIZE);
        for (int x = 0; x < 3; x++) for (int z = 0; z < 5; z++) for (int y = 0; y < 2; y++) rig.put(at, x, y, z, Blocks.STONE.defaultBlockState());
        rig.put(at, ORE.getX(), ORE.getY(), ORE.getZ(), Blocks.COBBLESTONE.defaultBlockState());
        rig.put(at, LAVA.getX(), LAVA.getY(), LAVA.getZ(), Blocks.LAVA.defaultBlockState());
        if (chest) rig.put(at, BARREL.getX(), BARREL.getY(), BARREL.getZ(), Blocks.BARREL.defaultBlockState());
        var barrel = (Container) rig.r.storage.getBlockEntity(at.offset(BARREL));
        for (int slot = 0; chest && slot < 27; slot++) barrel.setItem(slot, new ItemStack(slot % 2 == 0 ? Items.COBBLESTONE : Items.SAND, 64));
        rig.put(at, EXTRACTOR.getX(), EXTRACTOR.getY(), EXTRACTOR.getZ(), facing("xycraft_machines:extractor", Direction.DOWN).setValue(BlockStateProperties.WATERLOGGED, true));
        rig.install(at, SIZE, EXTRACTOR);
        MarkTests.out(h, rig.w, at.offset(EXTRACTOR));
        var stone = AEItemKey.of(Items.COBBLESTONE);
        h.startSequence().thenWaitUntil(() -> rig.online(stone)).thenWaitUntil(() -> h.assertTrue(rig.count(stone) > (chest ? 16 : 3), "Only " + rig.count(stone) + " in the network"))
                .thenExecute(() -> h.assertTrue(!chest || rig.count(AEItemKey.of(Items.SAND)) == 0 && barrel.countItem(Items.COBBLESTONE) == 14 * 64, "The barrel is not full any more")).thenSucceed();
    }
}
