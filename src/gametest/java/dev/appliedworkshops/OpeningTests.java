package dev.appliedworkshops;

import static dev.appliedworkshops.MarkTests.in;
import static dev.appliedworkshops.MarkTests.out;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.core.definitions.AEItems;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import mekanism.common.registries.MekanismBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Several blocks stored as one: every side things can pass through counts, and goods use those of them that the player has named. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class OpeningTests {
    private static final AEItemKey IRON = AEItemKey.of(Items.IRON_INGOT), WHEAT = AEItemKey.of(Items.WHEAT);
    private static final AEFluidKey LAVA = AEFluidKey.of(Fluids.LAVA);
    private static final Vec3i ONE = new Vec3i(1, 1, 1);

    /**
     * Stone offers nothing, and a feeder never gives anything back. Touching sides lead nowhere, except those of a machine that a
     * container sits on. The first pick is served first.
     */
    @GameTest(template = "empty")
    public static void onlyOpenSidesCount(GameTestHelper h) {
        var rig = new AutoRig(h);
        var level = rig.r.storage;
        var size = new Vec3i(3, 2, 1);
        var at = rig.ground(size);
        BlockPos barrel = at, main = at.east(), feeder = at.east(2);
        level.setBlockAndUpdate(barrel, Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(main, Blocks.DROPPER.defaultBlockState());
        level.setBlockAndUpdate(feeder, AutoRig.block("productivebees:feeder").defaultBlockState());
        level.setBlockAndUpdate(barrel.above(), Blocks.STONE.defaultBlockState());
        h.assertTrue(level.getCapability(Capabilities.ItemHandler.BLOCK, feeder, Direction.UP) != null, "The feeder takes nothing by itself");
        var set = rig.install(at, size, new BlockPos(1, 0, 0));
        var sides = set.openings(level).stream().map(o -> Map.entry(o.pos, o.side)).toList();
        h.assertTrue(new HashSet<>(sides.subList(0, 5)).equals(Set.of(Map.entry(main, Direction.UP), Map.entry(main, Direction.DOWN),
                Map.entry(main, Direction.NORTH), Map.entry(main, Direction.SOUTH), Map.entry(main, Direction.WEST))) && new HashSet<>(sides.subList(5, sides.size()))
                .equals(Set.of(Map.entry(barrel, Direction.WEST), Map.entry(barrel, Direction.DOWN),
                        Map.entry(barrel, Direction.NORTH), Map.entry(barrel, Direction.SOUTH))) && sides.size() == 9, "Wrong openings " + sides);
        // A way out for whatever can eject: next to every block entity, but not on the stone or inside of the box.
        h.assertTrue(ports(rig, at, size) == 11 && level.isEmptyBlock(main.above()) && level.isEmptyBlock(barrel.above(2)), "Wrong ports");
        level.removeBlock(main.north(), false);
        h.assertTrue(MachinePorts.install(level, at, rig.r.core, rig.w, set) && ports(rig, at, size) == 11, "A missing port was not replaced");
        MachinePorts.remove(level, set.box());
        h.assertTrue(ports(rig, at, size) == 0, "Ports left behind");
        level.setBlockAndUpdate(main.north(), Blocks.STONE.defaultBlockState());
        h.assertTrue(!MachinePorts.install(level, at, rig.r.core, rig.w, set) && ports(rig, at, size) == 0
                && level.getBlockState(main.north()).is(Blocks.STONE), "A blocked installation changed what stands around it");
        h.succeed();
    }

    private static long ports(AutoRig rig, BlockPos at, Vec3i size) {
        return BlockPos.betweenClosedStream(at.offset(-1, -1, -1), at.offset(size))
                .filter(pos -> rig.r.storage.getBlockEntity(pos) instanceof MachinePorts.Port).count();
    }

    /** All sides are closed for the machines of this workshop, and the supply is for the top. That is only about single ones. This one goes by what the player has named. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void noFacesToSet(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var at = rig.ground(ONE);
        rig.r.storage.setBlockAndUpdate(at, Blocks.CRAFTER.defaultBlockState());
        var crafter = (Container) rig.r.storage.getBlockEntity(at);
        Arrays.fill(rig.w.faces, 0);
        rig.feed(0, 4, IRON, 2);
        rig.install(at, ONE, BlockPos.ZERO);
        in(h, rig.w, Direction.WEST, at);
        out(h, rig.w, Direction.NORTH, at);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(IRON, 2))
                .thenWaitUntil(() -> h.assertTrue(crafter.countItem(Items.IRON_INGOT) == 2, "Waiting for the supply"))
                .thenExecute(() -> {
                    crafter.setItem(5, new ItemStack(Items.WHEAT, 3));
                    var out = rig.r.storage.getCapability(Capabilities.ItemHandler.BLOCK, at.north(), Direction.SOUTH);
                    h.assertTrue(out != null && out.insertItem(0, new ItemStack(Items.BREAD), false).isEmpty(), "Refused what it ejects");
                }).thenIdle(20)
                .thenExecute(() -> h.assertTrue(rig.count(WHEAT) == 3 && rig.count(AEItemKey.of(Items.BREAD)) == 1
                        && crafter.countItem(Items.IRON_INGOT) == 2 && rig.count(IRON) == 0, "Installation not served")).thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void pipesAndBeltsAreLeftAlone(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var level = rig.r.storage;
        var size = new Vec3i(3, 1, 1);
        var at = rig.ground(size);
        BlockPos dropper = at, cable = at.east(2);
        level.setBlockAndUpdate(dropper, Blocks.DROPPER.defaultBlockState());
        level.setBlockAndUpdate(at.east(), AutoRig.block("immersiveengineering:conveyor_basic").defaultBlockState());
        level.setBlockAndUpdate(cable, MekanismBlocks.BASIC_UNIVERSAL_CABLE.value().defaultBlockState());
        rig.feed(0, 4, IRON, 2);
        var set = rig.install(at, size, BlockPos.ZERO);
        h.assertTrue(ports(rig, at, size) == 5 && level.isEmptyBlock(cable.above()), "A pipe or belt got a port");
        in(h, rig.w, dropper);
        out(h, rig.w, dropper);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(IRON, 10))
                .thenWaitUntil(() -> h.assertTrue(((Container) level.getBlockEntity(dropper)).getItem(0).getCount() == 2, "Waiting for the supply"))
                .thenIdle(5).thenExecute(() -> {
                    h.assertTrue(rig.count(IRON) == 8, "Put something on the belt");
                    // The belt may lead nowhere by now, so the dropper is served where it touches it as well.
                    h.assertTrue(set.openings(level).size() == 11 && set.openings(level).stream().allMatch(o -> o.bits(rig.w)
                            == (o.pos.equals(cable) ? 64 : o.pos.equals(dropper) ? 3 : 0)), "Wrong openings");
                }).thenSucceed();
    }

    /** All valves of a tank show what is in it, and nobody knows that they are one. What went in here must not come out there, and not after a restart either. */
    @GameTest(template = "empty", timeoutTicks = 700)
    public static void valvesKeepWhatWeFed(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        var size = new Vec3i(2, 1, 1);
        var at = rig.ground(size);
        var tanks = new Tanks(n -> Tanks.OUT);
        for (var valve : List.of(at, at.east())) {
            rig.r.storage.setBlockAndUpdate(valve, Blocks.ENCHANTING_TABLE.defaultBlockState());
            tanks.connect(rig.r.storage, valve);
        }
        var set = rig.install(at, size, BlockPos.ZERO);
        in(h, rig.w, at);
        out(h, rig.w, at.east());
        var sequence = h.startSequence().thenWaitUntil(() -> rig.online(LAVA)).thenExecute(() -> rig.stock(LAVA, 1000));
        for (int round = 1; round <= 2; round++) {
            int left = 1000 - 500 * round;
            boolean restarted = round == 2;
            sequence.thenExecute(() -> rig.feed(0, 4, LAVA, 500))
                    .thenWaitUntil(() -> h.assertTrue(tanks.amount(Tanks.IN) == 500, "Waiting for the supply"))
                    .thenExecute(() -> {
                        // Or it would replace whatever came back before anybody notices.
                        rig.w.supplies.getFirst().key = null;
                        rig.w.reconsider();
                        tanks.set(Tanks.OUT, LAVA.toStack(30));
                        if (restarted) set.openings(rig.r.storage).forEach(o -> o.shared.clear());
                    }).thenIdle(220).thenExecute(() -> {
                        h.assertTrue(tanks.amount(Tanks.IN) == 500 && tanks.amount(Tanks.OUT) == 0 && rig.count(LAVA) == left + 30,
                                "Could not tell product and ingredient apart: " + tanks.amount(Tanks.IN) + ", " + tanks.amount(Tanks.OUT));
                        tanks.set(Tanks.IN, FluidStack.EMPTY);
                        rig.take(LAVA, 30);
                    });
        }
        sequence.thenSucceed();
    }

    /**
     * A multiblock has no interface while it is not whole. That does not mean its ingredients are gone. However few of them are left later on,
     * only the product leaves, which happens to be the same.
     */
    @GameTest(template = "empty", timeoutTicks = 800)
    public static void interruptedInterfaceForgetsNothing(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack(), AEItems.FLUID_CELL_1K.stack());
        var level = rig.r.storage;
        var at = rig.ground(ONE);
        level.setBlockAndUpdate(at, Blocks.ENCHANTING_TABLE.defaultBlockState());
        var tanks = new Tanks(n -> Tanks.OUT);
        tanks.connect(level, at);
        rig.feed(0, 4, LAVA, 1000);
        int[] burnt = {0};
        var set = rig.install(at, ONE, BlockPos.ZERO);
        in(h, rig.w, at);
        out(h, rig.w, at);
        h.startSequence().thenWaitUntil(() -> rig.online(LAVA)).thenExecute(() -> rig.stock(LAVA, 1000))
                .thenWaitUntil(() -> h.assertTrue(tanks.amount(Tanks.IN) == 1000, "Waiting for the supply"))
                .thenExecute(() -> {
                    rig.w.supplies.getFirst().key = null;
                    Tanks.disconnect(level, at);
                }).thenIdle(110).thenExecute(() -> {
                    h.assertTrue(set.openings(level).isEmpty(), "Still an opening");
                    tanks.set(Tanks.OUT, LAVA.toStack(50));
                    tanks.connect(level, at);
                }).thenExecuteFor(320, () -> {
                    tanks.set(Tanks.IN, LAVA.toStack(tanks.amount(Tanks.IN) - 1));
                    burnt[0]++;
                }).thenExecute(() -> h.assertTrue(rig.count(LAVA) == 50 && tanks.amount(Tanks.IN) == 1000 - burnt[0],
                        "Took " + rig.count(LAVA) + " of the 50, and left " + tanks.amount(Tanks.IN)))
                .thenSucceed();
    }

    /** Everybody looks around once in five seconds. From then on the new one can be named as well. */
    @GameTest(template = "empty", timeoutTicks = 900)
    public static void laterBlocksJoinIn(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var level = rig.r.storage;
        var size = new Vec3i(2, 1, 1);
        var at = rig.ground(size);
        level.setBlockAndUpdate(at, Blocks.BARREL.defaultBlockState());
        var set = rig.install(at, size, BlockPos.ZERO);
        out(h, rig.w, at);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            h.assertTrue(set.openings(level).size() == 6, "Air next to it closed a side");
            level.setBlockAndUpdate(at.east(), Blocks.CRAFTER.defaultBlockState());
            ((Container) level.getBlockEntity(at.east())).setItem(0, new ItemStack(Items.WHEAT, 5));
        }).thenIdle(102).thenExecute(() -> {
            h.assertTrue(rig.count(WHEAT) == 0 && set.openings(level).size() == 11, "Nobody noticed the crafter");
            out(h, rig.w, at.east());
        }).thenIdle(3).thenExecute(() -> {
            h.assertTrue(rig.count(WHEAT) == 5, "The crafter was not emptied");
            level.removeBlock(at.east(), false);
            ((Container) level.getBlockEntity(at)).setItem(0, new ItemStack(Items.WHEAT, 5));
        }).thenIdle(102).thenExecute(() -> h.assertTrue(rig.count(WHEAT) == 10 && set.openings(level).size() == 6, "Nobody noticed it is gone"))
                .thenSucceed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void everyBlockIsPoweredOnce(GameTestHelper h) {
        var rig = new AutoRig(h);
        var level = rig.r.storage;
        var size = new Vec3i(2, 1, 1);
        var at = rig.ground(size);
        for (var pos : List.of(at, at.east())) {
            level.setBlockAndUpdate(pos, MekanismBlocks.ENRICHMENT_CHAMBER.value().defaultBlockState());
            level.getBlockEntity(pos).applyComponentsFromItemStack(new ItemStack(MekanismBlocks.ENRICHMENT_CHAMBER));
        }
        Arrays.fill(rig.w.faces, 0);
        rig.install(at, size, BlockPos.ZERO);
        out(h, rig.w, at); // The other one could only give something where this one stands.
        var west = level.getCapability(Capabilities.EnergyStorage.BLOCK, at, Direction.UP);
        var east = level.getCapability(Capabilities.EnergyStorage.BLOCK, at.east(), Direction.UP);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(rig.r.room.powerDemand > 0, "Waiting for the demand")).thenExecute(() -> {
            h.assertTrue(rig.r.room.powerDemand == west.getMaxEnergyStored() + east.getMaxEnergyStored(), "Wrong demand " + rig.r.room.powerDemand);
            rig.power();
        }).thenWaitUntil(() -> {
            rig.power();
            h.assertTrue(west.getEnergyStored() == west.getMaxEnergyStored() && east.getEnergyStored() == east.getMaxEnergyStored()
                    && rig.r.room.powerDemand == 0, "Waiting for both to fill up");
        }).thenSucceed();
    }

    /** More openings than one tick has time for. */
    @GameTest(template = "empty", timeoutTicks = 400)
    public static void manyOpeningsTakeTurns(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var level = rig.r.storage;
        var size = new Vec3i(12, 1, 12);
        var at = rig.ground(size);
        for (int i = 0; i < 144; i++) {
            var pos = at.offset(i % 12, 0, i / 12);
            level.setBlockAndUpdate(pos, Blocks.CRAFTER.defaultBlockState());
        }
        var set = rig.install(at, size, new BlockPos(6, 0, 6));
        for (int i = 0; i < 144; i++) out(h, rig.w, at.offset(i % 12, 0, i / 12));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            h.assertTrue(set.openings(level).size() == 336 && set.openings(level).getFirst().pos.equals(set.main()), "Wrong openings");
            for (int i = 0; i < 144; i++) ((Container) level.getBlockEntity(at.offset(i % 12, 0, i / 12))).setItem(0, new ItemStack(Items.WHEAT));
        }).thenIdle(5).thenExecute(() -> h.assertTrue(rig.count(WHEAT) == 144, "Only " + rig.count(WHEAT) + " crafters were emptied"))
                .thenSucceed();
    }

    /** Marks of single machines keep the numbers they have always been saved with. Those of an installation name place and side. */
    @GameTest(template = "empty")
    public static void marksSurviveARestart(GameTestHelper h) {
        var rig = new AutoRig(h);
        var level = rig.r.storage;
        var single = rig.upload("minecraft:dropper", tile -> {});
        var size = new Vec3i(18, 18, 18);
        var at = rig.ground(size);
        var far = at.offset(17, 17, 17);
        level.setBlockAndUpdate(far, Blocks.DROPPER.defaultBlockState());
        var set = rig.install(at, size, BlockPos.ZERO);
        single.fed.put(FedSlots.port(single, single.openings(level).get(4), 0), new HashMap<>(Map.of(3, IRON)));
        single.fed.put(FedSlots.port(single, single.openings(level).get(5), 1), new HashMap<>(Map.of(0, LAVA)));
        for (var o : set.openings(level)) set.fed.put(FedSlots.port(set, o, 2), new HashMap<>(Map.of(o.side.ordinal(), WHEAT)));
        h.assertTrue(set.fed.size() == 6, "Openings share a number");
        var lookup = level.registryAccess();
        var saved = RoomStore.get(rig.r.level).save(new CompoundTag(), lookup);
        var machines = saved.getList("Rooms", 10).stream().map(CompoundTag.class::cast).filter(r -> r.getUUID("Id").equals(rig.r.room.id))
                .findFirst().orElseThrow().getList("Workshops", 10).getCompound(0).getList("Machines", 10);
        var spots = machines.getCompound(0).getList("Fed", 10).stream().map(tag -> ((CompoundTag) tag).getInt("Spot")).toList();
        h.assertTrue(new HashSet<>(spots).equals(Set.of(3 << 5 | 4, 1 << 3 | 5)) && !machines.getCompound(0).contains("FedInside")
                && !machines.getCompound(1).contains("Fed"), "The old encoding changed: " + spots);
        var restored = RoomStore.read(saved, lookup).byId(rig.r.room.id).workshops.getFirst().machines;
        h.assertTrue(restored.getFirst().fed.equals(single.fed) && restored.getLast().fed.equals(set.fed), "Marks lost");
        h.succeed();
    }
}
