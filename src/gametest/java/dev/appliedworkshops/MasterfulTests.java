package dev.appliedworkshops;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import me.ramidzkh.mekae2.AMItems;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.chemical.Chemical;
import mekanism.api.chemical.ChemicalStack;
import mekanism.common.registries.MekanismChemicals;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Machines that a pack makes itself with Masterful Machinery. These are in src/gametest: a kiln of bricks with a hatch of each kind, a still for chemicals, and an oven of one block. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public class MasterfulTests {
    private static final int ITEMS = 0, FLUIDS = 1, CHEMICALS = 2, IN = 1, OUT = 2;
    private static final Vec3i KILN = new Vec3i(3, 3, 3);
    /** The controller in front, and around it where things go in and come out, power last. */
    private static final BlockPos MAIN = new BlockPos(1, 0, 0), ITEMS_IN = BlockPos.ZERO, ITEMS_OUT = new BlockPos(2, 0, 0),
            FLUIDS_IN = new BlockPos(0, 0, 1), FLUIDS_OUT = new BlockPos(1, 0, 2), POWER_IN = new BlockPos(2, 0, 1);
    private static final List<BlockPos> HATCHES = List.of(ITEMS_IN, ITEMS_OUT, FLUIDS_IN, FLUIDS_OUT, POWER_IN);
    /** How long it takes for three emeralds. */
    private static final int LONG = 300;

    private static boolean missing(GameTestHelper h) {
        if (ModList.get().isLoaded("mm")) return false;
        h.succeed();
        return true;
    }

    private static void kiln(RealSite t) { kiln(t, 0); }
    private static void kiln(RealSite t, int x) {
        for (var at : BlockPos.betweenClosed(0, 0, 0, 2, 2, 2)) if (at.getX() != 1 || at.getZ() != 1 || at.getY() == 2) t.set(x + at.getX(), at.getY(), at.getZ(), Blocks.BRICKS.defaultBlockState());
        put(t, ITEMS_IN.east(x), "aw_crate_input");
        put(t, ITEMS_OUT.east(x), "aw_crate_output");
        put(t, FLUIDS_IN.east(x), "aw_tank_input");
        put(t, FLUIDS_OUT.east(x), "aw_tank_output");
        put(t, POWER_IN.east(x), "aw_battery_input");
        put(t, MAIN.east(x), "aw_kiln");
    }
    private static void put(RealSite t, BlockPos at, String id) { t.set(at.getX(), at.getY(), at.getZ(), AutoRig.block("mm:" + id).defaultBlockState()); }

    private static <T> T cap(RealSite t, BlockCapability<T, Direction> kind, BlockPos at) { return t.cap(kind, at.getX(), at.getY(), at.getZ(), Direction.UP); }
    private static int count(RealSite t, BlockPos at, Item item) { return t.count(at.getX(), at.getY(), at.getZ(), item); }
    private static void give(RealSite t, int slot, Item item, int count) {
        t.h.assertTrue(cap(t, Capabilities.ItemHandler.BLOCK, ITEMS_IN).insertItem(slot, new ItemStack(item, count), false).isEmpty(), "Would not take " + count + " " + item);
    }
    private static void fill(RealSite t) {
        t.h.assertTrue(cap(t, Capabilities.FluidHandler.BLOCK, FLUIDS_IN).fill(new FluidStack(Fluids.WATER, 8000), FluidAction.EXECUTE) == 8000, "Would not take the water");
        t.h.assertTrue(cap(t, Capabilities.EnergyStorage.BLOCK, POWER_IN).receiveEnergy(500_000, false) == 500_000, "Would not take the power");
    }

    private static CompoundTag controller(RealSite t) { return t.level().getBlockEntity(t.corner().offset(MAIN)).saveWithFullMetadata(t.level().registryAccess()); }
    /** How far it is with what takes long, -1 if it is not at that. */
    private static int progress(RealSite t) {
        return controller(t).getList("activeRuns", Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast).filter(run -> run.getString("id").equals("appliedworkshops:emerald"))
                .mapToInt(run -> run.getCompound("state").getInt("tickProgress")).findFirst().orElse(-1);
    }
    /** Each hatch shows what the controller is at. */
    private static void lit(RealSite t, String state) {
        BlockState main = t.level().getBlockState(t.corner().offset(MAIN));
        String shown = main.getValues().entrySet().stream().filter(e -> e.getKey().getName().equals("state")).map(e -> e.getValue().toString().toLowerCase(Locale.ROOT)).findFirst().orElse("nothing");
        t.h.assertTrue(shown.equals(state), "The controller shows " + shown);
        for (var at : HATCHES) {
            int light = t.level().getBlockEntity(t.corner().offset(at)).saveWithoutMetadata(t.level().registryAccess()).getByte("MMMachineState");
            t.h.assertTrue(List.of("unformed", "idle", "working").get(light).equals(state), at.toShortString() + " shows " + light + " instead of " + state);
        }
    }

    private static Stay burning(GameTestHelper h) {
        var t = new Stay(h, KILN);
        t.floor();
        kiln(t);
        fill(t);
        give(t, 0, Items.DIAMOND, 1);
        return t;
    }

    /** It goes on with what it is at, with all it has in it, here and there and here again. */
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void goesOnWithItsRecipe(GameTestHelper h) {
        if (missing(h)) return;
        var t = burning(h);
        long[] then = new long[2];
        h.startSequence().thenWaitUntil(() -> h.assertTrue(progress(t) >= LONG / 4, "At " + progress(t))).thenExecute(() -> {
            lit(t, "working");
            give(t, 1, Items.RAW_IRON, 300); // More than a stack.
            var whole = Structures.at(h.getLevel(), t.at(2, 2, 2));
            h.assertTrue(whole.equals(new Selection(h.getLevel().dimension(), t.box(), t.at(1, 0, 0))), "A click takes " + whole);
            then[0] = progress(t);
            then[1] = h.getTick();
            t.goesIn(1, whole);
            h.assertTrue(t.stored.icon.is(AutoRig.item("mm:aw_kiln")), "Shows as " + t.stored.icon);
        }).thenIdle(LONG / 4).thenExecute(() -> {
            lit(t, "working");
            h.assertTrue(progress(t) > then[0] + LONG / 8, "Stands still at " + progress(t) + " after " + then[0]);
            then[0] = progress(t);
            t.comesBack();
        }).thenIdle(25).thenExecute(() -> {
            lit(t, "working");
            h.assertTrue(progress(t) > then[0], "Stands still at " + progress(t) + " after " + then[0]);
        }).thenWaitUntil(() -> h.assertTrue(count(t, ITEMS_OUT, Items.IRON_INGOT) >= 10, "No iron yet")).thenExecute(() -> {
            h.assertTrue(count(t, ITEMS_OUT, Items.EMERALD) == 3 && count(t, ITEMS_IN, Items.DIAMOND) == 0, "Made " + count(t, ITEMS_OUT, Items.EMERALD) + " emeralds");
            int iron = count(t, ITEMS_IN, Items.RAW_IRON), made = count(t, ITEMS_OUT, Items.IRON_INGOT) / 2;
            h.assertTrue(iron + made == 299 || iron + made == 300, iron + " of the iron and " + made + " made of it");
        }).thenSucceed();
    }

    /** It goes on where it is put down next, and nothing is left behind of it. */
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void goesOnSomewhereElse(GameTestHelper h) {
        if (missing(h)) return;
        var t = burning(h);
        int[] then = new int[1];
        BlockPos corner = h.absolutePos(new BlockPos(3, 3, 3));
        var there = new Stay(t.r, h.getLevel(), corner, KILN);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(progress(t) >= LONG / 4, "At " + progress(t))).thenExecute(() -> t.goesIn(1)).thenIdle(5).thenExecute(() -> {
            then[0] = progress(t);
            t.r.ok(AreaMover.place(t.r.core, t.r.shop, t.stored, t.r.owner, corner));
            t.left();
        }).thenIdle(25).thenExecute(() -> {
            lit(there, "working");
            h.assertTrue(progress(there) > then[0], "Stands still at " + progress(there) + " after " + then[0]);
        }).thenWaitUntil(() -> h.assertTrue(count(there, ITEMS_OUT, Items.EMERALD) == 3, "No emeralds yet")).thenSucceed();
    }

    /** So many of them, with a gap in between. */
    private static SetInputsTests.Trial kilns(GameTestHelper h, int kilns) {
        var trial = new SetInputsTests.Trial(h, new GenericStack(AEItemKey.of(Items.IRON_INGOT), 2), new GenericStack(AEItemKey.of(Items.RAW_IRON), 1), new GenericStack(AEFluidKey.of(Fluids.WATER), 100));
        trial.t = new LooseItemsTests.Inside(h, new Vec3i(4 * kilns - 1, 3, 3), trial.rig.r.owner);
        trial.main = MAIN;
        for (int x = 0; x < 4 * kilns; x += 4) {
            kiln(trial.t, x);
            trial.mark(ITEMS_OUT.east(x), Direction.NORTH, ITEMS, OUT).mark(FLUIDS_OUT.east(x), Direction.SOUTH, FLUIDS, OUT);
        }
        return trial;
    }
    private static SetInputsTests.Trial works(SetInputsTests.Trial trial) {
        return trial.stored(8).ordered(8).supplied(12, 4).then(() -> {
            long lava = trial.rig.count(AEFluidKey.of(Fluids.LAVA));
            trial.h.assertTrue(lava >= 50 * 19, "Got " + lava + " of the lava");
        });
    }

    /** To order, and then from what is always kept in it. */
    @GameTest(template = "empty", timeoutTicks = 1600)
    public static void worksInside(GameTestHelper h) {
        if (!missing(h)) works(kilns(h, 1).mark(ITEMS_IN, Direction.NORTH, ITEMS, IN).mark(FLUIDS_IN, Direction.WEST, FLUIDS, IN)).done();
    }

    /** Two of them in one set are two machines: each gets its share and works on that. */
    @GameTest(template = "empty", timeoutTicks = 1600)
    public static void twoInOneSet(GameTestHelper h) {
        if (missing(h)) return;
        var trial = kilns(h, 2);
        for (int x = 0; x < 8; x += 4) trial.mark(ITEMS_IN.east(x), Direction.NORTH, ITEMS, IN).mark(FLUIDS_IN.east(x), Direction.DOWN, FLUIDS, IN);
        trial.stored(20).ordered(20).then(() -> {
            var makers = trial.t.stored.parts(trial.t.rooms).stream().map(part -> part.at.subtract(trial.t.corner())).collect(Collectors.toSet());
            h.assertTrue(made(trial, 0) && made(trial, 4), "One of them did not get anything");
            h.assertTrue(makers.equals(Set.of(MAIN, MAIN.east(4))) && trial.rig.r.room.used() == 3, "Takes " + trial.rig.r.room.used() + " bays and works at " + makers);
        }).done();
    }

    private static boolean made(SetInputsTests.Trial trial, int x) {
        return trial.t.level().getBlockEntity(trial.t.corner().offset(MAIN.east(x))).saveWithoutMetadata(trial.t.level().registryAccess()).getString("lastStartedRecipeId").equals("appliedworkshops:iron");
    }

    /** There is a block that leads to all of its hatches. */
    @GameTest(template = "empty", timeoutTicks = 1600)
    public static void throughItsGateway(GameTestHelper h) {
        if (missing(h)) return;
        var trial = kilns(h, 1);
        var gateway = new BlockPos(1, 1, 0);
        put(trial.t, gateway, "input_gateway");
        works(trial.mark(gateway, Direction.NORTH, ITEMS, IN).mark(gateway, Direction.NORTH, FLUIDS, IN)).then(() -> {
            give(trial.t, 0, Items.DIAMOND, 3);
            trial.t.stored.shownUntil = 0;
            var shown = MachineContents.of(trial.t.rooms, trial.t.stored).stored;
            h.assertTrue(shown.getOrDefault(AEItemKey.of(Items.DIAMOND), 0L) == 3, "Shows " + shown);
        }).done();
    }

    /** Hatches for chemicals, and no walls at all. */
    @GameTest(template = "empty", timeoutTicks = 1600)
    public static void chemicals(GameTestHelper h) {
        if (missing(h)) return;
        var trial = new SetInputsTests.Trial(h, chemical(MekanismChemicals.OXYGEN, 100), chemical(MekanismChemicals.HYDROGEN, 200));
        trial.t = new LooseItemsTests.Inside(h, new Vec3i(3, 1, 1), trial.rig.r.owner);
        trial.main = new BlockPos(1, 0, 0);
        put(trial.t, BlockPos.ZERO, "aw_pipe_input");
        put(trial.t, trial.main, "aw_still");
        put(trial.t, new BlockPos(2, 0, 0), "aw_pipe_output");
        trial.rig.drive.getInternalInventory().setItemDirect(5, AMItems.CHEMICAL_CELL_4K.toStack());
        trial.mark(BlockPos.ZERO, Direction.WEST, CHEMICALS, IN).mark(new BlockPos(2, 0, 0), Direction.EAST, CHEMICALS, OUT).stored(4).ordered(4).supplied(8, 4).done();
    }
    private static GenericStack chemical(Holder<Chemical> what, long amount) { return new GenericStack(MekanismKey.of(new ChemicalStack(what, 1)), amount); }

    /** Not half of it, and it says what is missing. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void onlyAsAWhole(GameTestHelper h) {
        if (missing(h)) return;
        var t = burning(h);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(progress(t) > 0, "At " + progress(t))).thenExecute(() -> {
            for (var part : List.of(new Vec3i(3, 2, 3), new Vec3i(3, 3, 2), new Vec3i(2, 3, 3), new Vec3i(1, 1, 3))) {
                var box = BoundingBox.fromCorners(t.origin, t.origin.offset(part).offset(-1, -1, -1));
                t.refused("incomplete", () -> AreaMover.store(t.r.core, t.r.shop, new Selection(h.getLevel().dimension(), box, t.origin), t.r.owner));
            }
        }).thenSucceed();
    }

    /** No block of it is a machine, neither for the page nor for whoever stores them one by one. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void noneOfItsBlocks(GameTestHelper h) {
        if (missing(h)) return;
        var t = burning(h);
        var level = h.getLevel();
        h.startSequence().thenWaitUntil(() -> h.assertTrue(progress(t) > 0, "At " + progress(t))).thenExecute(() -> {
            var verdict = AreaRules.check(level, t.selection(), t.r.owner);
            h.assertTrue(verdict.reason() == null && verdict.bays() == 1 && verdict.machines().isEmpty(), "Counts as " + verdict);
            for (var part : List.of(ITEMS_IN, ITEMS_OUT, FLUIDS_IN, POWER_IN, MAIN)) {
                var at = t.corner().offset(part);
                t.expect("multiblock", MachinePolicy.check(level, at, level.getBlockState(at), level.getBlockEntity(at), t.r.owner));
            }
            t.expect("none_to_store", AreaMover.storeEach(t.r.core, t.r.shop, t.selection(), t.r.owner));
            h.assertTrue(progress(t) > 0 && count(t, ITEMS_IN, Items.RAW_IRON) == 0, "Changed something");
        }).thenSucceed();
    }

    /** It works once in a tick, no matter how often it is told to. Surges would only burn souls, so it takes none. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void nothingSpeedsItUp(GameTestHelper h) {
        if (missing(h)) return;
        var rig = new AutoRig(h);
        var t = new LooseItemsTests.Inside(h, KILN, rig.r.owner);
        kiln(t);
        h.startSequence().thenIdle(20).thenExecute(() -> t.goesIn(rig.r.core, rig.w, t.origin.offset(MAIN))).thenIdle(3).thenExecute(() -> {
            for (var at : List.of(MAIN, ITEMS_IN, FLUIDS_OUT)) {
                rig.r.menu().setCarried(SoulBoost.items(4));
                var said = BoostTests.click(rig.r, t.stored, BoostTests.slot(t.stored, t.corner().offset(at)), 0);
                h.assertTrue(AppliedWorkshops.message("surge_never").equals(said) && t.stored.installed() == 0, "At " + at.toShortString() + " it says " + said);
            }
        }).thenSucceed();
    }

    /** What was written there, with this on top. */
    private static void write(RealSite t, String key, Tag value) {
        var tile = t.level().getBlockEntity(t.corner().offset(MAIN));
        var data = tile.saveWithoutMetadata(t.level().registryAccess());
        data.put(key, value);
        tile.loadWithComponents(data, t.level().registryAccess());
    }
    /** The way it is after a click with the linker. */
    private static void link(RealSite t, BlockPos to) {
        var network = new CompoundTag();
        network.putString("Dim", t.level().dimension().location().toString());
        network.putLong("Pos", to.asLong());
        network.putInt("Face", -1);
        var link = new CompoundTag();
        link.putUUID("Owner", t.player.getUUID());
        link.putString("OwnerName", "Owner");
        link.put("Network", network);
        write(t, "NetworkLink", link);
    }
    private static void linked(RealSite t, ServerLevel level, BlockPos to) {
        var network = controller(t).getCompound("NetworkLink").getCompound("Network");
        t.h.assertTrue(network.getString("Dim").equals(level.dimension().location().toString()) && network.getLong("Pos") == to.asLong(), "Linked to " + network + " instead of " + to);
    }

    /** What it makes goes to a network outside that the player has chosen, from wherever it is. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void linkedToTheOutside(GameTestHelper h) {
        if (missing(h)) return;
        var rig = new AutoRig(h, AEItems.ITEM_CELL_4K.stack());
        rig.r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        var t = new LooseItemsTests.Inside(h, KILN, rig.r.owner);
        kiln(t);
        fill(t);
        BlockPos drive = rig.drive.getBlockPos();
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            link(t, drive);
            give(t, 0, Items.RAW_IRON, 5);
            t.goesIn(rig.r.core, rig.w, t.origin.offset(MAIN));
            linked(t, h.getLevel(), drive);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(AEItemKey.of(Items.IRON_INGOT)) == 10, "Got " + rig.count(AEItemKey.of(Items.IRON_INGOT)))).thenExecute(() -> {
            t.leaves(rig.w, () -> AreaMover.putBack(rig.r.core, rig.w, t.stored, rig.r.owner));
            linked(t, h.getLevel(), drive);
            give(t, 0, Items.RAW_IRON, 5);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(AEItemKey.of(Items.IRON_INGOT)) == 20, "Got " + rig.count(AEItemKey.of(Items.IRON_INGOT)))).thenSucceed();
    }

    /** A network that is in the same box comes along, and it still is that one. */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void linkedInside(GameTestHelper h) {
        if (missing(h)) return;
        var t = new Stay(h, new Vec3i(3, 3, 4));
        t.floor();
        kiln(t);
        fill(t);
        var drive = new BlockPos(0, 0, 3);
        t.set(1, 0, 3, AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        t.set(0, 0, 3, AEBlocks.DRIVE.block().defaultBlockState());
        ((DriveBlockEntity) h.getLevel().getBlockEntity(t.at(0, 0, 3))).getInternalInventory().setItemDirect(0, AEItems.ITEM_CELL_4K.stack());
        LongSupplier made = () -> {
            var grid = ((DriveBlockEntity) t.level().getBlockEntity(t.corner().offset(drive))).getMainNode().getGrid();
            return grid == null ? -1 : grid.getStorageService().getInventory().getAvailableStacks().get(AEItemKey.of(Items.IRON_INGOT));
        };
        Runnable more = () -> {
            linked(t, t.level(), t.corner().offset(drive));
            give(t, 0, Items.RAW_IRON, 5);
        };
        link(t, t.corner().offset(drive));
        h.startSequence().thenIdle(20).thenExecute(more).thenWaitUntil(() -> h.assertTrue(made.getAsLong() == 10, "Got " + made.getAsLong())).thenExecute(() -> {
            t.goesIn(2, new Selection(h.getLevel().dimension(), t.box(), t.at(1, 0, 0)));
            more.run();
        }).thenWaitUntil(() -> h.assertTrue(made.getAsLong() == 20, "Got " + made.getAsLong())).thenExecute(() -> {
            t.comesBack();
            more.run();
        }).thenWaitUntil(() -> h.assertTrue(made.getAsLong() == 30, "Got " + made.getAsLong())).thenSucceed();
    }

    /** There are some of one block. They go in like any other machine, and have to be sent for what they make. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void oneBlock(GameTestHelper h) {
        if (missing(h)) return;
        var rig = new AutoRig(h, AEItems.ITEM_CELL_4K.stack());
        var at = new BlockPos[1];
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(AEItemKey.of(Items.SAND), 20);
            rig.upload("mm:aw_oven", tile -> {});
            at[0] = rig.w.machines.getFirst().pos;
            rig.feed(0, -1, AEItemKey.of(Items.SAND), 4);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(AEItemKey.of(Items.GLASS)) == 20 && rig.count(AEItemKey.of(Items.SAND)) == 0, "Made " + rig.count(AEItemKey.of(Items.GLASS)))).thenExecute(() -> {
            rig.withdraw();
            h.assertTrue(rig.r.storage.isEmptyBlock(at[0]), "Left behind");
        }).thenSucceed();
    }
}
