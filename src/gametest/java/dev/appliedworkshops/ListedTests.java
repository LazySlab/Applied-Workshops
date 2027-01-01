package dev.appliedworkshops;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.core.definitions.AEItems;
import java.util.function.IntSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import tv.soaryn.xycraft.core.content.blocks.CoreStateProperties;
import tv.soaryn.xycraft.core.content.capabilities.volumes.HydrationVolumeCache;

/** XyCraft keeps a list of the places in the level where a water block wets the ground, and a block gets onto it when it is placed. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class ListedTests {
    private static final Vec3i SIZE = new Vec3i(3, 4, 5);
    private static final BlockPos WATER = new BlockPos(1, 1, 1), ORE = new BlockPos(1, 1, 2), LAVA = new BlockPos(1, 1, 3), EXTRACTOR = new BlockPos(1, 2, 2), BARREL = new BlockPos(1, 3, 2),
            PUMP = new BlockPos(0, 2, 0), TANK = new BlockPos(0, 3, 0);

    private static BlockState facing(String id, Direction side) {
        return AutoRig.block(id).defaultBlockState().setValue(CoreStateProperties.StateDirection, side);
    }

    /** Whether the water is on the list there. */
    private static boolean known(ServerLevel level, BlockPos corner) {
        return HydrationVolumeCache.of(level).get(corner.offset(WATER)) != null;
    }

    /**
     * An extractor makes a cobblestone from water, lava and another one every 30 ticks, and a pump fills a tank. Outside, inside and home again they
     * go on right away, and the water is on the list of that place only: XyCraft complains about any that has left without a word.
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
        IntSupplier water = () -> Caps.at(t.level(), ForgeCapabilities.FLUID_HANDLER, t.corner().offset(TANK), Direction.UP).getFluidInTank(0).getAmount();
        int[] had = new int[2];
        Runnable now = () -> {
            had[0] = stones.getAsInt();
            had[1] = water.getAsInt();
        };
        // The list is only for what is there: the last place has to be off, and this one on.
        Runnable goesOn = () -> {
            h.assertTrue(known(t.level(), t.corner()), "Not on the list at " + t.corner());
            h.assertTrue(stones.getAsInt() > had[0] + 1 && water.getAsInt() > had[1], "Stands still with " + stones.getAsInt() + " stones after " + had[0] + ", and " + water.getAsInt() + " mB after " + had[1]);
        };
        BlockPos[] room = new BlockPos[1];
        h.startSequence().thenIdle(100).thenExecute(goesOn).thenExecute(() -> {
            now.run();
            t.goesIn(r.core, rig.w, t.origin.offset(EXTRACTOR));
            room[0] = t.stored.pos;
            h.assertTrue(!known(r.level, t.origin), "Still on the list outside");
        }).thenIdle(100).thenExecute(goesOn).thenExecute(() -> {
            now.run();
            t.leaves(rig.w, () -> AreaMover.putBack(r.core, rig.w, t.stored, r.owner));
            h.assertTrue(!known(r.storage, room[0]), "Still on the list of the rooms");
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
                .thenExecute(() -> h.assertTrue(rig.count(water) > 1000 && rig.count(water) < 100_000, rig.count(water) + " mB, but it brings 10 in a tick")).thenSucceed();
    }

    /** It only hands over to what stands behind it. That is us, where the box ends. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void whatItMakesIsOurs(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var at = rig.ground(SIZE);
        for (int x = 0; x < 3; x++) for (int z = 0; z < 5; z++) for (int y = 0; y < 2; y++) rig.put(at, x, y, z, Blocks.STONE.defaultBlockState());
        rig.put(at, ORE.getX(), ORE.getY(), ORE.getZ(), Blocks.COBBLESTONE.defaultBlockState());
        rig.put(at, LAVA.getX(), LAVA.getY(), LAVA.getZ(), Blocks.LAVA.defaultBlockState());
        rig.put(at, LAVA.getX(), LAVA.getY() + 1, LAVA.getZ(), Blocks.STONE.defaultBlockState()); // Or the water from above would make obsidian of it.
        rig.put(at, EXTRACTOR.getX(), EXTRACTOR.getY(), EXTRACTOR.getZ(), facing("xycraft_machines:extractor", Direction.DOWN).setValue(BlockStateProperties.WATERLOGGED, true));
        rig.install(at, new Vec3i(3, 3, 5), EXTRACTOR);
        MarkTests.out(h, rig.w, at.offset(EXTRACTOR));
        var stone = AEItemKey.of(Items.COBBLESTONE);
        h.startSequence().thenWaitUntil(() -> rig.online(stone)).thenWaitUntil(() -> h.assertTrue(rig.count(stone) > 3, "Only " + rig.count(stone) + " in the network")).thenSucceed();
    }
}
