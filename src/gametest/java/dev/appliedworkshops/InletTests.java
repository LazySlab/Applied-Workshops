package dev.appliedworkshops;
import static dev.appliedworkshops.Cpu.of;
import static dev.appliedworkshops.InsideFirstTests.sideBySide;
import static dev.appliedworkshops.MarkTests.in;
import static dev.appliedworkshops.MarkTests.out;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.core.definitions.AEItems;
import dev.appliedworkshops.LooseItemsTests.Inside;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** Things only go into an installation where the player lets them in, as if he had put an ME Export Bus or a pattern provider there. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class InletTests {
    private static final AEItemKey RAW = AEItemKey.of(Items.RAW_IRON), INGOT = AEItemKey.of(Items.IRON_INGOT), DIAMOND = AEItemKey.of(Items.DIAMOND);
    private static final AEFluidKey WATER = AEFluidKey.of(Fluids.WATER);
    private static final String FURNACE = "minecraft:furnace", BARREL = "minecraft:barrel";

    private static AutoRig ordered(GameTestHelper h, ItemStack... cells) {
        var rig = new AutoRig(h, cells);
        rig.w.resize(1);
        rig.w.patterns.set(0, Cpu.pattern(of(INGOT, 1), of(RAW, 1)));
        rig.r.core.network().patternsChanged();
        return rig;
    }
    private static int held(AutoRig rig, BlockPos block, AEItemKey key) { return ((Container) rig.r.storage.getBlockEntity(block)).countItem(key.getItem()); }

    /** The barrels would all take the ore, but only one is named for that. Without one an order has to wait as well. And no water runs in where only items may. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void onlyWhereItIsNamed(GameTestHelper h) {
        var rig = ordered(h, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        var tiles = sideBySide(rig, BARREL, BARREL, BARREL, "mekanism:basic_fluid_tank").stream().map(tile -> tile.getBlockPos()).toList();
        Runnable nowhere = () -> h.assertTrue(rig.count(WATER) == 9000 && tiles.subList(0, 3).stream().allMatch(barrel -> held(rig, barrel, RAW) == 0), "Something went in where nobody has said so");
        rig.feed(0, -1, WATER, 0);
        rig.feed(1, -1, RAW, 4);
        out(h, rig.w, tiles.get(0));
        var order = new Cpu(rig.r.core, INGOT, 1, 0, of(RAW, 1));
        h.startSequence().thenWaitUntil(() -> rig.online(WATER)).thenExecute(() -> {
            rig.stock(RAW, 64);
            rig.stock(WATER, 9000);
            h.onEachTick(order::tick);
        }).thenExecuteFor(60, () -> {
            nowhere.run();
            h.assertTrue(order.done == 0, "An order went in");
        }).thenExecute(() -> in(h, rig.w, tiles.get(1))).thenIdle(40).thenExecute(() -> h.assertTrue(order.done == 1 && held(rig, tiles.get(1), RAW) >= 4 && held(rig, tiles.get(0), RAW) + held(rig, tiles.get(2), RAW) == 0
                && rig.count(WATER) == 9000, "Now there are " + tiles.subList(0, 3).stream().map(barrel -> held(rig, barrel, RAW)).toList() + ", " + order.done + " orders and " + rig.count(WATER) + " mB outside"))
                .thenExecute(() -> in(h, rig.w, tiles.get(3))).thenWaitUntil(() -> h.assertTrue(rig.count(WATER) == 0, "The tank gets no water")).thenSucceed();
    }

    /** What an order or a supply puts into a barrel is for the hopper below it, which brings it to the furnace. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void ordersThroughAChest(GameTestHelper h) { chest(h, true); }
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void suppliesThroughAChest(GameTestHelper h) { chest(h, false); }
    private static void chest(GameTestHelper h, boolean orders) {
        var rig = orders ? ordered(h, AEItems.ITEM_CELL_1K.stack()) : new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var size = new Vec3i(1, 3, 1);
        var at = rig.ground(size);
        rig.put(at, 0, 0, 0, Blocks.FURNACE.defaultBlockState());
        rig.put(at, 0, 1, 0, Blocks.HOPPER.defaultBlockState());
        rig.put(at, 0, 2, 0, Blocks.BARREL.defaultBlockState());
        ((Container) rig.r.storage.getBlockEntity(at)).setItem(1, new ItemStack(Items.COAL, 8));
        rig.install(at, size, BlockPos.ZERO);
        in(h, rig.w, at.above(2));
        out(h, rig.w, Direction.DOWN, at);
        if (orders) h.onEachTick(new Cpu(rig.r.core, INGOT, 8, 0, of(RAW, 1))::tick);
        else rig.feed(0, -1, RAW, 0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> { if (!orders) rig.stock(RAW, 8); })
                .thenWaitUntil(() -> h.assertTrue(rig.count(INGOT) == 8, "Only " + rig.count(INGOT) + " of 8 ingots")).thenSucceed();
    }

    /** A barrel takes anything, and it gets its share like any machine that the player lets things into. If the ore is only for the furnace he writes it there. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void aBarrelGetsItsShare(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var tiles = sideBySide(rig, BARREL, FURNACE).stream().map(tile -> tile.getBlockPos()).toList();
        rig.feed(0, -1, RAW, 4);
        rig.feed(1, -1, DIAMOND, 4);
        in(h, rig.w, tiles.toArray(BlockPos[]::new));
        out(h, rig.w, Direction.DOWN, tiles.get(tiles.size() - 1));
        Consumer<List<Integer>> holds = wanted -> {
            var held = tiles.stream().flatMap(tile -> Stream.of(held(rig, tile, RAW), held(rig, tile, DIAMOND))).toList();
            h.assertTrue(held.equals(wanted), "Ore and diamonds in the barrel and in the furnace: " + held + ", not " + wanted);
        };
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(RAW, 64);
            rig.stock(DIAMOND, 64);
        }).thenIdle(100).thenExecute(() -> holds.accept(List.of(4, 4, 4, 0))).thenExecute(() -> {
            rig.r.ok(MarkTests.only(rig, rig.w.machines.get(0), tiles.get(tiles.size() - 1), Direction.UP, RAW));
            for (var tile : tiles) ((Container) rig.r.storage.getBlockEntity(tile)).clearContent();
        }).thenIdle(40).thenExecute(() -> holds.accept(List.of(0, 4, 4, 0))).thenSucceed();
    }

    /** One chest, and two of the four blocks that belong to it are named. Both of them show the same things, and all of it is there only once. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void aLargeChestIsOne(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var t = new Inside(h, new Vec3i(2, 1, 1), rig.r.owner);
        t.put(0, 0, 0, "minecraft:chest");
        t.put(1, 0, 0, "minecraft:chest");
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            h.assertTrue(t.cap(ForgeCapabilities.ITEM_HANDLER, 0, 0, 0, Direction.UP).getSlots() == 54, "These are two chests");
            t.goesIn(rig.r.core, rig.w);
            out(h, rig.w, t.at(0, 0, 0), t.at(1, 0, 0));
            t.cap(ForgeCapabilities.ITEM_HANDLER, 0, 0, 0, Direction.UP).insertItem(40, DIAMOND.toStack(3), false);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(DIAMOND) == 3, "There are " + rig.count(DIAMOND) + " diamonds")).thenSucceed();
    }
}
