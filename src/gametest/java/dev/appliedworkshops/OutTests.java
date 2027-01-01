package dev.appliedworkshops;

import static dev.appliedworkshops.Cpu.of;
import static dev.appliedworkshops.InsideFirstTests.input;
import static dev.appliedworkshops.InsideFirstTests.machine;
import static dev.appliedworkshops.InsideFirstTests.sideBySide;

import appeng.api.config.Settings;
import appeng.api.config.YesNo;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.blockentity.misc.InscriberBlockEntity;
import appeng.core.definitions.AEItems;
import dev.appliedworkshops.LooseItemsTests.Inside;
import java.util.List;
import java.util.function.IntSupplier;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import java.util.stream.Stream;
import me.ramidzkh.mekae2.AMItems;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.inventory.IInventorySlot;
import mekanism.common.inventory.slot.OutputInventorySlot;
import mekanism.common.registries.MekanismChemicals;
import mekanism.common.tile.base.TileEntityMekanism;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.world.Container;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.ItemHandlerHelper;

/**
 * A side of an installation that the player has named for what comes out is as good as an ME Import Bus: all that it gives leaves at once, whatever that is, since whenever it lies there, and
 * whoever else could use it. Only our own ingredients stay. Everywhere else nobody touches anything.
 */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class OutTests {
    private static final int ITEMS = 0, FLUIDS = 1, CHEMICALS = 2, OUT = 2, BOTH = 3;
    private static final AEItemKey ORE = key(Items.IRON_ORE), RAW = key(Items.RAW_IRON), INGOT = key(Items.IRON_INGOT), DUST = key(AutoRig.item("mekanism:dust_iron")),
            COBBLE = key(Items.COBBLESTONE), STONE = key(Items.STONE), DIAMOND = key(Items.DIAMOND), SAND = key(Items.SAND);
    private static final AEFluidKey WATER = AEFluidKey.of(Fluids.WATER), LAVA = AEFluidKey.of(Fluids.LAVA);

    private static AEItemKey key(Item item) { return AEItemKey.of(item); }
    private static void mark(AutoRig rig, BlockPos block, Direction side, int kind, int mark) { rig.r.ok(MarkTests.mark(rig, rig.w.machines.getFirst(), block, side, kind, mark)); }
    private static List<Long> network(AutoRig rig, AEKey... keys) { return Stream.of(keys).map(rig::count).toList(); }
    private static Container box(Inside t, int x) { return (Container) t.level().getBlockEntity(t.at(x, 0, 0)); }

    /** It has to be gone again as soon as we have come by. */
    private static void atOnce(GameTestHelper h, IntSupplier lying) {
        int[] ticks = {0};
        h.onEachTick(() -> {
            ticks[0] = lying.getAsInt() > 0 ? ticks[0] + 1 : 0;
            h.assertTrue(ticks[0] < 4, lying.getAsInt() + " have been lying there for " + ticks[0] + " ticks");
        });
    }

    /** The smelter next to it waits for the dust, and the chamber would hand it over. But by then it is gone. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void beforeTheNextOne(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        line(rig, 8, 0).thenExecute(() -> atOnce(h, () -> output(rig, 0).getCount())).thenWaitUntil(() -> h.assertTrue(rig.count(DUST) == 16, "Only " + rig.count(DUST) + " of 16 dusts")).thenIdle(100)
                .thenExecute(() -> h.assertTrue(rig.count(INGOT) == 0, "The smelter has got some")).thenSucceed();
    }
    /** Nobody touches the dust, although nobody has said anything about the chamber. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void onlyTheLastOne(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        line(rig, 8, 1).thenExecute(() -> atOnce(h, () -> output(rig, 1).getCount())).thenWaitUntil(() -> {
            h.assertTrue(rig.count(DUST) == 0, "Took " + rig.count(DUST) + " dusts");
            h.assertTrue(rig.count(INGOT) == 16, "Only " + rig.count(INGOT) + " of 16 ingots");
        }).thenSucceed();
    }

    /** So much ore in a chamber, right next to a smelter. Some of the two are named on top. */
    private static GameTestSequence line(AutoRig rig, int ores, int... named) {
        var t = new Inside(rig.h, new Vec3i(2, 1, 1), rig.r.owner);
        input(machine(t, 0, 0, "mekanism:enrichment_chamber", 8, Direction.NORTH, true, Direction.EAST, Direction.UP)).setStack(ORE.toStack(ores));
        machine(t, 1, 0, "mekanism:energized_smelter", 8, Direction.WEST, false, Direction.EAST, Direction.UP);
        return rig.h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            t.goesIn(rig.r.core, rig.w);
            for (int x : named) mark(rig, t.at(x, 0, 0), Direction.UP, ITEMS, OUT);
            rig.h.onEachTick(rig::power);
        });
    }
    private static IInventorySlot output(AutoRig rig, int x) {
        return ((TileEntityMekanism) rig.r.storage.getBlockEntity(rig.w.machines.getFirst().pos.east(x))).getInventorySlots(null).stream().filter(OutputInventorySlot.class::isInstance).findFirst().orElseThrow();
    }

    /** Lava gathers in two of them. The one that is named never has any for long, and the other one keeps its own. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void whatFlows(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.FLUID_CELL_1K.stack());
        var tanks = tanks(rig, "minecraft:enchanting_table", "minecraft:enchanting_table");
        h.startSequence().thenWaitUntil(() -> rig.online(LAVA)).thenExecute(() -> {
            mark(rig, rig.w.machines.getFirst().pos, Direction.UP, FLUIDS, OUT);
            atOnce(h, () -> tanks.getFirst().amount(Tanks.OUT));
        }).thenExecuteFor(300, () -> { if (h.getTick() % 10 == 0) for (var tank : tanks) add(tank, Fluids.LAVA, 20); }).thenIdle(3)
                .thenExecute(() -> h.assertTrue(rig.count(LAVA) >= 580 && tanks.getLast().amount(Tanks.OUT) == rig.count(LAVA), "Got " + rig.count(LAVA) + " mB, left " + tanks.getLast().amount(Tanks.OUT)))
                .thenSucceed();
    }
    /** Those of the blocks that are enchanting tables have tanks. */
    private static List<Tanks> tanks(AutoRig rig, String... ids) {
        return sideBySide(rig, ids).stream().filter(tile -> tile.getBlockState().is(Blocks.ENCHANTING_TABLE)).map(tile -> {
            var tanks = new Tanks(n -> n % 2);
            tanks.connect(rig.r.storage, tile.getBlockPos());
            return tanks;
        }).toList();
    }
    private static void add(Tanks tanks, Fluid fluid, int amount) { tanks.set(Tanks.OUT, new FluidStack(fluid, tanks.amount(Tanks.OUT) + amount)); }

    /** What lay there from the start leaves as well. Those next to them keep theirs, and as long as nobody has named any for liquids, all of that stays, too. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void whatLayThereBefore(GameTestHelper h) {
        var oxygen = MekanismKey.of(MekanismChemicals.OXYGEN.asStack(1));
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack(), AMItems.CHEMICAL_CELL_1K.toStack());
        var t = new Inside(h, new Vec3i(8, 1, 1), rig.r.owner);
        for (int x = 0; x < 2; x++) {
            barrel(t, x);
            for (var color : DyeColor.values()) box(t, x).setItem(1 + color.getId(), new ItemStack(DyeItem.byColor(color)));
            t.set(2 + x, 0, 0, Blocks.DROPPER.defaultBlockState());
            box(t, 2 + x).setItem(4, SAND.toStack());
            tank(t, 4 + x, 5000);
            t.install(6 + x, 0, 0, "mekanism:basic_chemical_tank");
            ((TileEntityMekanism) t.level().getBlockEntity(t.at(6 + x, 0, 0))).getChemicalTanks(null).getFirst().setStack(MekanismChemicals.OXYGEN.asStack(500));
        }
        Runnable others = () -> h.assertTrue(t.count(1, 0, 0, Items.COBBLESTONE) == 64 && t.count(1, 0, 0, Items.DIAMOND) == 1 && t.count(3, 0, 0, Items.SAND) == 1 && water(t, 5) == 5000
                && ((TileEntityMekanism) t.level().getBlockEntity(t.at(7, 0, 0))).getChemicalTanks(null).getFirst().getStored() == 500, "Took some from the others");
        Supplier<List<Long>> found = () -> network(rig, COBBLE, DIAMOND, SAND, WATER, oxygen);
        h.startSequence().thenWaitUntil(() -> List.of(WATER, oxygen, SAND).forEach(rig::online)).thenExecute(() -> t.goesIn(rig.r.core, rig.w)).thenIdle(100).thenExecute(() -> {
            h.assertTrue(found.get().equals(List.of(0L, 0L, 0L, 0L, 0L)), "Nobody was named, but it took " + found.get());
            for (int x = 0; x < 3; x += 2) mark(rig, t.at(x, 0, 0), Direction.UP, ITEMS, OUT);
        }).thenIdle(3).thenExecute(() -> {
            h.assertTrue(found.get().equals(List.of(64L, 1L, 1L, 0L, 0L)) && box(t, 0).isEmpty(), "With the items named it took " + found.get() + " and left some");
            mark(rig, t.at(4, 0, 0), Direction.UP, FLUIDS, OUT);
        }).thenIdle(3).thenExecute(() -> {
            h.assertTrue(found.get().equals(List.of(64L, 1L, 1L, 5000L, 0L)), "With the liquids named it took " + found.get());
            mark(rig, t.at(6, 0, 0), Direction.NORTH, CHEMICALS, OUT); // Its front, where it lets go of what is in there.
        }).thenIdle(3).thenExecute(() -> h.assertTrue(found.get().equals(List.of(64L, 1L, 1L, 5000L, 500L)), "With the chemicals named it took " + found.get()))
                .thenIdle(300).thenExecute(others).thenSucceed();
    }
    private static void barrel(Inside t, int x) {
        t.set(x, 0, 0, Blocks.BARREL.defaultBlockState());
        box(t, x).setItem(0, COBBLE.toStack(64));
        box(t, x).setItem(20, DIAMOND.toStack());
    }
    private static void tank(Inside t, int x, int amount) {
        t.install(x, 0, 0, "mekanism:basic_fluid_tank");
        pour(t, x, amount);
    }
    private static void pour(Inside t, int x, int amount) {
        t.h.assertTrue(t.cap(Capabilities.FluidHandler.BLOCK, x, 0, 0, Direction.UP).fill(new FluidStack(Fluids.WATER, amount), FluidAction.EXECUTE) == amount, "No room for the water");
    }
    private static int water(Inside t, int x) { return t.cap(Capabilities.FluidHandler.BLOCK, x, 0, 0, Direction.UP).getFluidInTank(0).getAmount(); }

    /** A compacting drawer shows the same iron as nuggets, ingots and blocks. It leaves in whatever form is asked for first, and only once. */
    @GameTest(template = "empty", timeoutTicks = 500)
    public static void inWhateverForm(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var t = new Inside(h, new Vec3i(1, 1, 1), rig.r.owner);
        t.install(0, 0, 0, "functionalstorage:compacting_drawer");
        var rest = TiesTests.click(t, t.at(0, 0, 0), INGOT.toStack(40));
        h.assertTrue(ItemHandlerHelper.insertItem(t.cap(Capabilities.ItemHandler.BLOCK, 0, 0, 0, Direction.UP), rest, false).isEmpty(), "No room for " + rest);
        LongConsumer came = ingots -> {
            var n = network(rig, key(Items.IRON_NUGGET), INGOT, key(Items.IRON_BLOCK));
            h.assertTrue(n.get(0) + 9 * n.get(1) + 81 * n.get(2) == 9 * ingots, "In the network: " + n);
        };
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> t.goesIn(rig.r.core, rig.w)).thenIdle(100).thenExecute(() -> {
            came.accept(0);
            mark(rig, t.at(0, 0, 0), Direction.UP, ITEMS, OUT);
        }).thenIdle(3).thenExecute(() -> came.accept(40)).thenIdle(40).thenExecute(() -> came.accept(40)).thenSucceed();
    }

    /** Whatever else a side gives: ore that a hopper or the player has put there, a press, and what we need for an order. An ME Import Bus would not leave that there either. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void whatAMachineWorksWith(GameTestHelper h) {
        var presses = List.of(AEItemKey.of(AEItems.LOGIC_PROCESSOR_PRESS.stack()), AEItemKey.of(AEItems.ENGINEERING_PROCESSOR_PRESS.stack()));
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        rig.w.resize(1);
        rig.w.patterns.set(0, Cpu.pattern(of(INGOT, 1), of(RAW, 1)));
        rig.r.core.network().patternsChanged();
        var tiles = sideBySide(rig, "ae2:inscriber", "ae2:inscriber", "minecraft:furnace", "minecraft:furnace");
        for (int x = 0; x < 4; x++) if (tiles.get(x) instanceof InscriberBlockEntity inscriber) {
            inscriber.getConfigManager().putSetting(Settings.INSCRIBER_SEPARATE_SIDES, YesNo.YES);
            inscriber.getInternalInventory().setItemDirect(0, presses.get(x).toStack());
        } else ((Container) tiles.get(x)).setItem(0, RAW.toStack(5));
        Supplier<List<Long>> found = () -> network(rig, RAW, presses.getFirst(), presses.getLast());
        h.startSequence().thenWaitUntil(rig::online).thenIdle(40).thenExecute(() -> {
            h.assertTrue(found.get().equals(List.of(0L, 0L, 0L)), "Nobody has named them, but it took " + found.get());
            for (int x = 0; x < 3; x++) mark(rig, tiles.get(x).getBlockPos(), Direction.UP, ITEMS, OUT);
        }).thenIdle(3).thenExecute(() -> h.assertTrue(found.get().equals(List.of(5L, 1L, 1L)), "Got " + found.get())).thenIdle(300)
                .thenExecute(() -> h.assertTrue(found.get().equals(List.of(5L, 1L, 1L)), "Later on it has " + found.get())).thenSucceed();
    }

    /**
     * What goes in by the same side stays there until it is used up, however often we come by, and all that is made of it leaves. The first tank turns water into water, and nobody can say
     * beforehand which of the two a drop comes out of. If we took back our own we would bring it again in the same tick, so that only shows once nobody brings any more.
     */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void inAndOutOnOneSide(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        rig.feed(0, -1, RAW, 4);
        rig.feed(1, -1, WATER, 500);
        var tanks = tanks(rig, "minecraft:enchanting_table", "minecraft:enchanting_table", "minecraft:crafter");
        var set = rig.w.machines.getFirst();
        var crafter = (Container) rig.r.storage.getBlockEntity(set.pos.east(2));
        for (int x = 0; x < 3; x++) mark(rig, set.pos.east(x), Direction.UP, x < 2 ? FLUIDS : ITEMS, BOTH);
        h.startSequence().thenWaitUntil(() -> List.of(WATER, RAW).forEach(rig::online)).thenExecute(() -> {
            rig.stock(RAW, 200);
            rig.stock(WATER, 100_000);
            atOnce(h, () -> crafter.countItem(Items.IRON_INGOT));
            atOnce(h, () -> tanks.getLast().amount(Tanks.OUT));
        }).thenExecuteFor(300, () -> {
            h.assertTrue(rig.count(RAW) + crafter.countItem(Items.RAW_IRON) + rig.count(INGOT) + crafter.countItem(Items.IRON_INGOT) == 200, "Not 200 any more");
            h.assertTrue(rig.count(WATER) + rig.count(LAVA) + tanks.stream().mapToInt(tank -> tank.amount(Tanks.IN) + tank.amount(Tanks.OUT)).sum() == 100_000, "Not 100000 any more");
            if (h.getTick() % 5 > 0) return;
            for (int slot = 0; slot < 8; slot++) if (crafter.getItem(slot).is(Items.RAW_IRON)) {
                crafter.removeItem(slot, 1);
                crafter.setItem(8, INGOT.toStack(crafter.getItem(8).getCount() + 1));
                break;
            }
            for (var tank : tanks) if (tank.amount(Tanks.IN) >= 50) {
                tank.set(Tanks.IN, new FluidStack(Fluids.WATER, tank.amount(Tanks.IN) - 50));
                add(tank, tank == tanks.getFirst() ? Fluids.WATER : Fluids.LAVA, 50);
            }
        }).thenIdle(20).thenExecute(() -> {
            for (int slot = 0; slot < 2; slot++) rig.w.supplies.get(slot).key = null;
            rig.r.core.changed();
        }).thenIdle(20).thenExecute(() -> {
            h.assertTrue(crafter.countItem(Items.RAW_IRON) == 4 && tanks.stream().allMatch(tank -> tank.amount(Tanks.IN) == 500), "Took back what was not used up");
            h.assertTrue(rig.count(INGOT) >= 55 && rig.count(LAVA) >= 2700 && tanks.getFirst().amount(Tanks.OUT) < 50, "Only " + rig.count(INGOT) + " ingots and " + rig.count(LAVA) + " mB of lava in 60 rounds");
        }).thenSucceed();
    }
    /** A real one that gives back on every side whatever lies in it, also what it has not smelted yet. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void aFurnaceThatGivesEverything(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        rig.feed(0, -1, COBBLE, 8);
        sideBySide(rig, "industrialforegoing:resourceful_furnace");
        mark(rig, rig.w.machines.getFirst().pos, Direction.UP, ITEMS, BOTH);
        long[] left = {0};
        h.onEachTick(rig::power);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(COBBLE, 32)).thenWaitUntil(() -> h.assertTrue(rig.count(STONE) >= 6, "Only " + rig.count(STONE) + " stones")).thenIdle(20).thenExecute(() -> {
            left[0] = rig.count(COBBLE);
            rig.w.supplies.getFirst().key = null;
            rig.r.core.changed();
        }).thenWaitUntil(() -> {
            h.assertTrue(rig.count(COBBLE) == left[0], "Took back " + (rig.count(COBBLE) - left[0]) + " stones");
            h.assertTrue(rig.count(STONE) == 32 - left[0], "Only " + rig.count(STONE) + " stones of " + (32 - left[0]));
        }).thenSucceed();
    }

    /** A crusher has nothing on its front that anybody could take its dust from. It only throws it out there, where one of our ports catches it, but only if that is what the front is named for. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void whatIsThrownOut(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var t = new Inside(h, new Vec3i(5, 3, 3), rig.r.owner);
        var work = t.crusher(12, false);
        Supplier<Integer> refused = () -> t.level().getCapability(Capabilities.ItemHandler.BLOCK, t.at(2, 0, 3), Direction.NORTH).insertItem(0, DUST.toStack(9), true).getCount();
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> t.goesIn(rig.r.core, rig.w)).thenIdle(100).thenExecute(() -> {
            h.assertTrue(refused.get() == 9, "Nobody has named it, but it takes " + (9 - refused.get()));
            mark(rig, t.at(2, 2, 1), Direction.UP, ITEMS, OUT);
            h.assertTrue(refused.get() == 9, "That was the other side, but it takes " + (9 - refused.get()));
            mark(rig, t.at(2, 0, 2), Direction.SOUTH, ITEMS, OUT);
            h.assertTrue(refused.get() == 0, "It does not take " + refused.get() + " dusts");
        }).thenExecute(() -> h.onEachTick(() -> {
            work.feed().run();
            h.assertTrue(t.lying(any -> true) == 0, "Some of it has fallen down");
        })).thenWaitUntil(() -> h.assertTrue(rig.me().getAvailableStacks().keySet().stream().filter(key -> key instanceof AEItemKey item && item.toStack().is(RealSite.IRON_DUST)).mapToLong(rig::count).sum() == 12,
                "In the network: " + rig.me().getAvailableStacks().keySet())).thenSucceed();
    }
}
