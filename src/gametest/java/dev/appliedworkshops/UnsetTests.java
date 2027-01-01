package dev.appliedworkshops;
import static dev.appliedworkshops.Cpu.of;
import static dev.appliedworkshops.InsideFirstTests.sideBySide;
import static dev.appliedworkshops.MarkTests.in;
import static dev.appliedworkshops.MarkTests.out;

import appeng.api.config.Actionable;
import appeng.api.stacks.AEItemKey;
import appeng.core.definitions.AEItems;
import dev.appliedworkshops.LooseItemsTests.Inside;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Stream;
import me.ramidzkh.mekae2.AMItems;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.math.FloatingLong;
import mekanism.common.registries.MekanismGases;
import mekanism.common.tile.base.TileEntityMekanism;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.Container;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

/** An installation has nothing to do until the player has said where something comes out of it. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class UnsetTests {
    private static final AEItemKey RAW = AEItemKey.of(Items.RAW_IRON), INGOT = AEItemKey.of(Items.IRON_INGOT), COAL = AEItemKey.of(Items.COAL);
    private static final String FURNACE = "minecraft:furnace", SMELTER = "mekanism:energized_smelter";

    private final GameTestHelper h;
    private final AutoRig rig;
    /** The first block of it. All of them take whatever they can get, but nobody has said yet what comes out. */
    private final BlockPos first;

    private UnsetTests(GameTestHelper h, String... ids) {
        this.h = h;
        rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var tiles = sideBySide(rig, ids);
        first = tiles.get(0).getBlockPos();
        in(h, rig.w, first);
    }

    /** None of that may happen before he has named a side, however long he takes. Then it does. */
    private void waits(BooleanSupplier happens) { waits(happens, () -> out(h, rig.w, first)); }
    private void waits(BooleanSupplier happens, Runnable named) {
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(RAW, 64)).thenExecuteFor(60, () -> h.assertTrue(!happens.getAsBoolean(), "Nobody has said yet what comes out"))
                .thenExecute(named).thenWaitUntil(() -> h.assertTrue(happens.getAsBoolean(), "It still waits")).thenSucceed();
    }
    private boolean holds() { return ((Container) rig.r.storage.getBlockEntity(first)).countItem(Items.RAW_IRON) > 0; }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void noOrders(GameTestHelper h) {
        var t = new UnsetTests(h, FURNACE);
        t.rig.w.resize(1);
        t.rig.w.patterns.set(0, Cpu.pattern(of(INGOT, 1), of(RAW, 1)));
        t.rig.r.core.network().patternsChanged();
        var order = new Cpu(t.rig.r.core, INGOT, 1, 0, of(RAW, 1));
        h.onEachTick(order::tick);
        t.waits(() -> order.done > 0);
    }
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void noSupplies(GameTestHelper h) {
        var t = new UnsetTests(h, FURNACE);
        t.rig.feed(0, -1, RAW, 4);
        t.waits(t::holds);
    }
    /** What was crafted for it goes to the network instead. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void nothingMadeForIt(GameTestHelper h) {
        var t = new UnsetTests(h, FURNACE);
        t.rig.feed(0, -1, RAW, 4);
        t.waits(() -> Routing.insertSupply(t.rig.r.core, t.rig.w, 0, RAW, 4, Actionable.SIMULATE) > 0);
    }
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void noPower(GameTestHelper h) {
        var t = new UnsetTests(h, SMELTER);
        h.onEachTick(t.rig::power);
        t.waits(() -> ((TileEntityMekanism) t.rig.r.storage.getBlockEntity(t.first)).getEnergyContainers(null).get(0).getEnergy().greaterThan(FloatingLong.ZERO));
    }
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void noSouls(GameTestHelper h) {
        var t = new UnsetTests(h, FURNACE);
        t.rig.w.machines.get(0).surges = 2;
        t.rig.r.room.souls = 10;
        t.waits(() -> t.rig.r.room.souls < 10);
    }
    /** What it has made by itself stays in there. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void nothingIsTaken(GameTestHelper h) {
        var t = new UnsetTests(h, FURNACE);
        ((Container) t.rig.r.storage.getBlockEntity(t.first)).setItem(2, INGOT.toStack(3));
        t.waits(() -> t.rig.count(INGOT) > 0);
    }
    /** Nor does it get rid of anything by itself. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void nothingIsHandedOut(GameTestHelper h) {
        var t = new UnsetTests(h, FURNACE);
        t.waits(() -> Caps.at(t.rig.r.storage, ForgeCapabilities.ITEM_HANDLER, t.first.above(), Direction.DOWN).insertItem(0, INGOT.toStack(), true).isEmpty());
    }
    /** Its casings only find each other after it has got there. In that moment nobody knows that antimatter comes out of it, and it could burn all of its polonium within a second. */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "joins")
    public static void notWhileItComesTogether(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        rig.r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        var t = new Inside(h, RealSite.SPS, rig.r.owner);
        t.sps();
        h.onEachTick(rig::power);
        h.startSequence().thenWaitUntil(rig::online).thenWaitUntil(() -> h.assertTrue(t.spsData().isFormed(), "Not formed")).thenExecute(() -> {
            t.spsData().inputTank.setStack(MekanismGases.POLONIUM.getStack(1500));
            t.goesIn(rig.r.core, rig.w, t.at(3, 3, 0));
        }).thenIdle(100).thenExecute(() -> {
            var data = t.spsData();
            h.assertTrue(data.isFormed() && t.stored.unset(t.level()), "Formed: " + data.isFormed() + ", and nobody has set anything");
            h.assertTrue(data.inputTank.getStored() == 1500 && data.inputProcessed == 0, "Only " + data.inputTank.getStored() + " are left");
            rig.r.ok(MarkTests.mark(rig, t.stored, t.at(3, 3, 0), Direction.NORTH, 2, 2));
        }).thenWaitUntil(() -> h.assertTrue(t.spsData().inputTank.getStored() < 1500, "It still waits")).thenSucceed();
    }
    /** He takes its front for the way out, and there is nothing to be had but coal. After a minute he hears that it is done and cannot get out, and as soon as he has found the right side it does. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void theWrongWayOut(GameTestHelper h) {
        var t = new UnsetTests(h, FURNACE);
        var cpu = new RealCpu(t.rig);
        var furnace = (Container) t.rig.r.storage.getBlockEntity(t.first);
        t.rig.feed(0, -1, COAL, 4); // What he has put in there himself would come out in front.
        t.rig.w.resize(1);
        t.rig.w.patterns.set(0, Cpu.pattern(of(INGOT, 1), of(RAW, 1)));
        t.rig.r.core.network().patternsChanged();
        out(h, t.rig.w, Direction.NORTH, t.first);
        cpu.order(h.startSequence().thenWaitUntil(t.rig::online).thenExecute(() -> {
            t.rig.stock(RAW, 64);
            t.rig.stock(COAL, 64);
        }), INGOT, 3)
                .thenWaitUntil(() -> h.assertTrue(furnace.getItem(2).getCount() == 3, "Not done yet")).thenExecute(() -> h.assertTrue(t.told().isEmpty(), "Too early: " + t.told()))
                .thenIdle(1300).thenExecute(() -> {
                    h.assertTrue(t.told().equals(List.of("minecraft:iron_ingot", "minecraft:iron_ingot")), "The machine and the workshop say " + t.told());
                    out(h, t.rig.w, Direction.DOWN, t.first);
                }).thenWaitUntil(() -> h.assertTrue(t.rig.count(INGOT) == 3 && t.told().isEmpty(), t.rig.count(INGOT) + " of 3, and it says " + t.told())).thenSucceed();
    }
    /** This one has no coal. What he keeps in the barrel next to it is his own, even if the order waits for just that. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void whatHeKeepsThere(GameTestHelper h) {
        var t = new UnsetTests(h, FURNACE, "minecraft:barrel");
        var cpu = new RealCpu(t.rig);
        ((Container) t.rig.r.storage.getBlockEntity(t.first.east())).setItem(0, INGOT.toStack(5));
        t.rig.w.resize(1);
        t.rig.w.patterns.set(0, Cpu.pattern(of(INGOT, 1), of(RAW, 1)));
        t.rig.r.core.network().patternsChanged();
        out(h, t.rig.w, Direction.DOWN, t.first);
        cpu.order(h.startSequence().thenWaitUntil(t.rig::online).thenExecute(() -> t.rig.stock(RAW, 64)), INGOT, 3)
                .thenWaitUntil(() -> h.assertTrue(t.holds(), "It has got nothing to do yet")).thenIdle(1700)
                .thenExecute(() -> h.assertTrue(t.stalled().size() == 2 && t.told().isEmpty(), "It does nothing, and " + t.stalled().size() + " of 2 say so, but " + t.told())).thenSucceed();
    }
    /** The machine and the workshop, if they say that they do nothing. */
    private List<CompoundTag> stalled() {
        var page = CoreSnapshot.capture(rig.r.core, rig.r.owner, CoreMenu.Tab.PATTERNS, rig.w.id, 0, 0);
        return Stream.of(page.getList("machines", Tag.TAG_COMPOUND).getCompound(0), page.getCompound("selected")).filter(entry -> entry.contains("stalled")).toList();
    }
    /** What cannot get out of the machine, and out of any in this workshop. */
    private List<String> told() {
        return stalled().stream().filter(entry -> entry.contains("caught")).map(entry -> entry.getCompound("caught").getCompound("key").getString("id")).toList();
    }

    /** But what lies on the ground would be gone after five minutes. */
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void whatHasFallenDown(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        var t = new Inside(h, new Vec3i(1, 1, 1), rig.r.owner);
        t.set(0, 0, 0, Blocks.FURNACE.defaultBlockState());
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            t.goesIn(rig.r.core, rig.w);
            t.drop(0.5, -2, Items.DIAMOND);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(AEItemKey.of(Items.DIAMOND)) == 1, "Still lies there"))
                .thenExecute(() -> h.assertTrue(t.stored.unset(t.level()), "Somebody has said something")).thenSucceed();
    }

    /** It is set like the last one, whose ingots come out below. But this one stands on a floor, and nothing gets through that. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void theNextOneHasAFloor(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_1K.stack());
        rig.feed(0, -1, RAW, 4);
        var sets = new ArrayList<Machine>();
        for (int floor = 0; floor < 2; floor++) {
            var t = new Inside(h, new Vec3i(1, 1 + floor, 1), rig.r.owner);
            t.set(0, 0, 0, Blocks.STONE.defaultBlockState());
            t.set(0, floor, 0, Blocks.FURNACE.defaultBlockState());
            t.goesIn(rig.r.core, rig.w);
            sets.add(t.stored);
            if (floor > 0) break;
            rig.r.ok(MarkTests.mark(rig, t.stored, t.at(0, 0, 0), Direction.UP, 0, 1));
            rig.r.ok(MarkTests.mark(rig, t.stored, t.at(0, 0, 0), Direction.DOWN, 0, 2));
        }
        Machine first = sets.get(0), next = sets.get(sets.size() - 1);
        Supplier<List<Integer>> held = () -> List.of(first.pos, next.pos.above()).stream().map(pos -> ((Container) rig.r.storage.getBlockEntity(pos)).countItem(Items.RAW_IRON)).toList();
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(RAW, 64)).thenIdle(60).thenExecute(() -> {
            h.assertTrue(!first.unset(rig.r.storage) && next.unset(rig.r.storage) && held.get().equals(List.of(4, 0)), "They hold " + held.get() + ", and the next one is set as " + Arrays.toString(next.marks.save()));
            rig.r.ok(MarkTests.mark(rig, next, next.pos.above(), Direction.NORTH, 0, 2));
        }).thenWaitUntil(() -> h.assertTrue(held.get().equals(List.of(4, 4)), "It still waits")).thenSucceed();
    }
    /** Which way a tank looks makes no difference for that. But one of Mekanism only gives something in front, and in the next one that is not where the way out is. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void theNextTankLooksAway(GameTestHelper h) {
        var rig = new AutoRig(h, AMItems.CHEMICAL_CELL_1K.get().getDefaultInstance());
        var oxygen = MekanismKey.of(MekanismGases.OXYGEN.getStack(1));
        rig.r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        for (boolean away : new boolean[] {false, true}) {
            var t = new Inside(h, new Vec3i(2, 1, 1), rig.r.owner);
            t.set(0, 0, 0, Blocks.FURNACE.defaultBlockState());
            t.install(1, 0, 0, "mekanism:basic_chemical_tank");
            var tank = (TileEntityMekanism) t.level().getBlockEntity(t.at(1, 0, 0));
            var front = tank.getDirection();
            if (away) tank.setFacing(front.getOpposite());
            tank.getGasTanks(null).get(0).setStack(MekanismGases.OXYGEN.getStack(100));
            t.goesIn(rig.r.core, rig.w);
            if (!away) rig.r.ok(MarkTests.mark(rig, t.stored, t.at(1, 0, 0), front, 2, 2));
        }
        h.startSequence().thenWaitUntil(() -> rig.online(oxygen)).thenIdle(20).thenExecute(() -> h.assertTrue(rig.count(oxygen) == 100 && rig.w.machines.get(rig.w.machines.size() - 1).unset(rig.r.storage),
                "Of 100 in each came out " + rig.count(oxygen) + ", and the next one is said to be set")).thenSucceed();
    }

    /** It does not have to be items. The furnace gets its ore as soon as the tank is named for liquids. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void aLiquidWillDo(GameTestHelper h) {
        var t = new UnsetTests(h, FURNACE, "mekanism:basic_fluid_tank");
        t.rig.feed(0, -1, RAW, 4);
        t.waits(t::holds, () -> t.rig.r.ok(MarkTests.mark(t.rig, t.rig.w.machines.get(0), t.first.east(), Direction.UP, 1, 2)));
    }
    /** Nothing comes out of a laser but light, so there is nothing to say about it. */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void nothingToName(GameTestHelper h) {
        var rig = new AutoRig(h);
        var laser = (TileEntityMekanism) sideBySide(rig, "mekanism:laser").get(0);
        h.onEachTick(rig::power);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(laser.getEnergyContainers(null).get(0).getEnergy().greaterThan(FloatingLong.ZERO), "Gets no power")).thenSucceed();
    }
}
