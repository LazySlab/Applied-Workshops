package dev.appliedworkshops;

import static dev.appliedworkshops.Cpu.of;
import static dev.appliedworkshops.Cpu.pattern;
import static dev.appliedworkshops.MarkTests.in;
import static dev.appliedworkshops.MarkTests.out;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import java.util.List;
import java.util.function.IntSupplier;
import java.util.stream.IntStream;
import me.ramidzkh.mekae2.ae2.MekanismKey;
import mekanism.api.Upgrade;
import mekanism.common.registries.MekanismChemicals;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The machines in an installation, each with a line of its own. What goes for those that were stored one by one has to go for these, too. */
@GameTestHolder("appliedworkshops")
@PrefixGameTestTemplate(false)
public final class PartTests {
    private static final AEItemKey RAW = AEItemKey.of(Items.RAW_IRON), IRON = AEItemKey.of(Items.IRON_INGOT), COAL = AEItemKey.of(Items.COAL), COBBLE = AEItemKey.of(Items.COBBLESTONE),
            GRAVEL = AEItemKey.of(Items.GRAVEL), SAND = AEItemKey.of(Items.SAND), DUST = AEItemKey.of(AutoRig.item("mekanism:dust_iron")), COPPER = AEItemKey.of(Items.COPPER_INGOT), REDSTONE = AEItemKey.of(Items.REDSTONE),
            ALLOY = AEItemKey.of(AutoRig.item("mekanism:alloy_infused"));

    private static AutoRig rig(GameTestHelper h, ItemStack... patterns) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_16K.stack());
        rig.w.resize(1);
        for (int i = 0; i < patterns.length; i++) rig.w.patterns.set(i, patterns[i]);
        rig.r.core.network().patternsChanged();
        h.onEachTick(rig::power);
        return rig;
    }

    /** Machines next to each other that take items from the north and hand them out at the top. */
    static LooseItemsTests.Inside row(GameTestHelper h, AutoRig rig, int speed, String... ids) {
        var t = new LooseItemsTests.Inside(h, new Vec3i(ids.length, 1, 1), rig.r.owner);
        for (int i = 0; i < ids.length; i++) InsideFirstTests.machine(t, i, 0, ids[i], speed, Direction.NORTH, false, Direction.UP);
        return t;
    }
    /** The player names whatever there is to name in a set, for what goes in as well as for what comes out. */
    static void nameAll(GameTestHelper h, Workshop w, Machine set) {
        var all = set.openings(Machine.level(h.getLevel())).stream().filter(o -> (o.offers & 63) != 0).map(o -> o.pos).distinct().toArray(BlockPos[]::new);
        in(h, w, all);
        out(h, w, all);
    }
    static void goesIn(AutoRig rig, LooseItemsTests.Inside t) {
        t.goesIn(rig.r.core, rig.w);
        nameAll(rig.h, rig.w, t.stored);
    }
    /** A furnace or a brewing stand, and a crusher next to it. The first one is only emptied from below: on its other sides it would give back what it burns as well. */
    private static void goesInWithACrusher(AutoRig rig, LooseItemsTests.Inside t, int main) {
        t.goesIn(rig.r.core, rig.w, t.at(main, 0, 0));
        in(rig.h, rig.w, t.at(0, 0, 0), t.at(1, 0, 0));
        out(rig.h, rig.w, Direction.DOWN, t.at(0, 0, 0));
        out(rig.h, rig.w, t.at(1, 0, 0));
    }
    /** The same for furnaces side by side. */
    private static void named(AutoRig rig, List<BlockEntity> furnaces) {
        var all = furnaces.stream().map(BlockEntity::getBlockPos).toArray(BlockPos[]::new);
        in(rig.h, rig.w, all);
        out(rig.h, rig.w, Direction.DOWN, all);
    }
    private static List<Integer> held(LooseItemsTests.Inside t) {
        return IntStream.range(0, t.size.getX()).mapToObj(i -> InsideFirstTests.input(InsideFirstTests.at(t, i, 0)).getStack().getCount()).toList();
    }

    /** Three furnaces, and a batch that only one of them has room for at a time. */
    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void allOfThemWorkOnLargeBatches(GameTestHelper h) { three(h, 192, false); }
    /** Blocking mode is about the machine that has a batch already, and not about those next to it. */
    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void allOfThemWorkInBlockingMode(GameTestHelper h) { three(h, 1, true); }

    private static void three(GameTestHelper h, int batch, boolean blocking) {
        var rig = rig(h, pattern(of(IRON, batch), of(RAW, batch)));
        rig.w.blocking = blocking;
        var furnaces = InsideFirstTests.sideBySide(rig, "minecraft:furnace", "minecraft:furnace", "minecraft:furnace");
        for (var tile : furnaces) ((Container) tile).setItem(1, new ItemStack(Items.COAL, 8));
        named(rig, furnaces);
        var order = new Cpu(rig.r.core, IRON, 100, 15, of(RAW, batch));
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> h.onEachTick(order::tick)).thenIdle(1050).thenExecute(() ->
                h.assertTrue(rig.count(IRON) >= 14, "Three furnaces have made only " + rig.count(IRON) + " of 15 ingots, in line " + rig.w.pending())).thenSucceed();
    }

    /** Each ingredient has a machine of its own, and the first one even two. If one of them was left with one ore too few, that would be the end of it. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void anIngredientForEachOfThem(GameTestHelper h) {
        var rig = rig(h, PatternDetailsHelper.encodeProcessingPattern(List.of(of(RAW, 3), of(COBBLE, 1)), List.of(of(DUST, 4), of(GRAVEL, 1))));
        var t = row(h, rig, 8, "mekanism:enrichment_chamber", "mekanism:enrichment_chamber", "mekanism:crusher");
        var order = new Cpu(rig.r.core, DUST, 50, 15, of(RAW, 3), of(COBBLE, 1));
        h.startSequence().thenIdle(3).thenExecute(() -> goesIn(rig, t)).thenWaitUntil(rig::online).thenIdle(20).thenExecute(() -> h.onEachTick(order::tick))
                .thenWaitUntil(() -> h.assertTrue(rig.count(DUST) == 200 && rig.count(GRAVEL) == 50, rig.count(DUST) + " of 200 dusts and " + rig.count(GRAVEL) + " of 50 gravel, they hold "
                        + held(t) + ", in line " + rig.w.pending() + ", to go " + order.left)).thenSucceed();
    }

    /** One of three has the first third of a batch when the server stops. The rest is for that one alone, or there would be a bit too little in each. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void halfABatchAfterARestart(GameTestHelper h) {
        var rig = rig(h, pattern(of(DUST, 256), of(RAW, 192)));
        var t = row(h, rig, 0, "mekanism:enrichment_chamber", "mekanism:enrichment_chamber", "mekanism:enrichment_chamber");
        var order = new Cpu(rig.r.core, DUST, 1, 0, of(RAW, 192));
        h.startSequence().thenIdle(3).thenExecute(() -> goesIn(rig, t)).thenWaitUntil(rig::online).thenIdle(20).thenExecute(() -> {
            order.tick();
            h.assertTrue(order.done == 1 && held(t).equals(List.of(64, 0, 0)), "They hold " + held(t));
        }).thenIdle(30).thenExecute(() -> rig.restart()).thenIdle(20).thenExecute(() -> {
            for (int i = 0; i < 3; i++) InsideFirstTests.at(t, i, 0).getComponent().addUpgrades(Upgrade.SPEED, 8);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(DUST) == 256, "Only " + rig.count(DUST) + " of 256 dusts, they hold " + held(t) + ", in line " + rig.r.room.workshops.getFirst().pending())).thenSucceed();
    }

    /** A smelter would take the ore as well, so it is written on the chamber. That still goes after a restart, although that one is full just then. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void theSameMachineAfterARestart(GameTestHelper h) {
        var rig = rig(h, pattern(of(DUST, 4), of(RAW, 3)));
        var t = row(h, rig, 0, "mekanism:crusher", "mekanism:enrichment_chamber", "mekanism:energized_smelter");
        var order = new Cpu(rig.r.core, DUST, 200, 15, of(RAW, 3));
        h.startSequence().thenIdle(3).thenExecute(() -> {
            goesIn(rig, t);
            rig.r.ok(MarkTests.only(rig, t.stored, t.at(1, 0, 0), Direction.NORTH, RAW));
        }).thenWaitUntil(rig::online).thenIdle(20).thenExecute(() -> h.onEachTick(order::tick))
                .thenWaitUntil(() -> h.assertTrue(held(t).get(1) > 60, "They hold " + held(t))).thenIdle(200).thenExecute(() -> rig.restart()).thenIdle(1500).thenExecute(() ->
                        h.assertTrue(held(t).get(2) == 0 && rig.count(IRON) == 0 && rig.count(DUST) > 0, "The smelter has got ore: " + rig.count(IRON) + " ingots, they hold " + held(t))).thenSucceed();
    }

    /** Coal would go in above as well, and never come out there again. And everybody gets some, whoever is first in line. */
    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void coalGoesToTheFire(GameTestHelper h) {
        var rig = rig(h, pattern(of(IRON, 1), of(RAW, 1)));
        var furnaces = InsideFirstTests.sideBySide(rig, "minecraft:furnace", "minecraft:blast_furnace");
        named(rig, furnaces);
        var order = new Cpu(rig.r.core, IRON, 4, 3, of(RAW, 1));
        rig.feed(0, -1, COAL, 0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(COAL, 500)).thenIdle(60).thenExecute(() -> {
            for (var tile : furnaces) h.assertTrue(((Container) tile).getItem(0).isEmpty() && ((Container) tile).getItem(1).getCount() == 64,
                    tile.getBlockState() + " has " + ((Container) tile).getItem(0) + " to smelt and " + ((Container) tile).getItem(1) + " to burn");
            h.onEachTick(order::tick);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(IRON) == 4, "Waiting for iron: " + rig.count(IRON))).thenSucceed();
    }

    /** The same if it runs by itself, and is out of ore for a while. */
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void coalGoesToTheFireWithoutAnOrder(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_16K.stack());
        var furnaces = InsideFirstTests.sideBySide(rig, "minecraft:furnace", "minecraft:furnace");
        named(rig, furnaces);
        rig.feed(0, -1, RAW, 0);
        rig.feed(1, -1, COAL, 0);
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> {
            rig.stock(COAL, 500);
            rig.stock(RAW, 2);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(IRON) == 2, "Waiting for the first two")).thenIdle(100).thenExecute(() -> {
            for (var tile : furnaces) h.assertTrue(((Container) tile).getItem(0).isEmpty(), "There is " + ((Container) tile).getItem(0) + " where the ore should go");
            rig.stock(RAW, 2);
        }).thenWaitUntil(() -> h.assertTrue(rig.count(IRON) == 4, "Waiting for two more")).thenSucceed();
    }

    /** A furnace calls anything valid. But gravel is nothing it could cook, and would lie in there for good. */
    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void theFurnaceHasNoUseForGravel(GameTestHelper h) { gravel(h, 0); }
    @GameTest(template = "empty", timeoutTicks = 1500)
    public static void theFurnaceHasNoUseForGravelNextToTheCrusher(GameTestHelper h) { gravel(h, 1); }

    private static void gravel(GameTestHelper h, int main) {
        var rig = rig(h, pattern(of(SAND, 1), of(GRAVEL, 1)), pattern(of(IRON, 1), of(RAW, 1)));
        var t = new LooseItemsTests.Inside(h, new Vec3i(2, 1, 1), rig.r.owner);
        t.install(0, 0, 0, "minecraft:furnace");
        InsideFirstTests.machine(t, 1, 0, "mekanism:crusher", 8, Direction.NORTH, false, Direction.UP);
        ((Container) t.level().getBlockEntity(t.at(0, 0, 0))).setItem(1, new ItemStack(Items.COAL, 8));
        Cpu sand = new Cpu(rig.r.core, SAND, 20, 3, of(GRAVEL, 1)), iron = new Cpu(rig.r.core, IRON, 2, 3, of(RAW, 1));
        h.startSequence().thenIdle(3).thenExecute(() -> goesInWithACrusher(rig, t, main)).thenWaitUntil(rig::online).thenIdle(20).thenExecute(() -> h.onEachTick(() -> {
            sand.tick();
            iron.tick();
        })).thenWaitUntil(() -> h.assertTrue(rig.count(SAND) == 20 && rig.count(IRON) == 2, rig.count(SAND) + " of 20 sand and " + rig.count(IRON) + " of 2 ingots, the furnace has "
                + ((Container) t.level().getBlockEntity(t.at(0, 0, 0))).getItem(0) + " in it")).thenSucceed();
    }

    /** With a bottle in it a brewing stand says of anything that it is full, and there are bottles in it all day. The crusher next to it has nothing to do with that. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void theStandIsAskedWhenItIsEmpty(GameTestHelper h) {
        AEItemKey blaze = AEItemKey.of(Items.BLAZE_POWDER), awkward = AEItemKey.of(PotionContents.createItemStack(Items.POTION, Potions.AWKWARD)), strength = AEItemKey.of(PotionContents.createItemStack(Items.POTION, Potions.STRENGTH));
        var rig = rig(h, pattern(of(strength, 3), of(awkward, 3), of(blaze, 1)), pattern(of(SAND, 1), of(GRAVEL, 1)));
        var t = new LooseItemsTests.Inside(h, new Vec3i(2, 1, 1), rig.r.owner);
        t.install(0, 0, 0, "minecraft:brewing_stand");
        InsideFirstTests.machine(t, 1, 0, "mekanism:crusher", 8, Direction.NORTH, false, Direction.UP);
        ((Container) t.level().getBlockEntity(t.at(0, 0, 0))).setItem(4, new ItemStack(Items.BLAZE_POWDER, 8));
        Cpu potions = new Cpu(rig.r.core, strength, 1000, 3, of(awkward, 3), of(blaze, 1)), sand = new Cpu(rig.r.core, SAND, 20, 3, of(GRAVEL, 1));
        long[] before = {0};
        h.startSequence().thenIdle(3).thenExecute(() -> goesInWithACrusher(rig, t, 0)).thenWaitUntil(rig::online).thenIdle(20).thenExecute(() -> h.onEachTick(() -> {
            potions.tick();
            if (before[0] > 0) sand.tick();
        })).thenWaitUntil(() -> h.assertTrue(rig.count(strength) >= 3, "Waiting for the first three bottles")).thenIdle(100).thenExecute(() -> before[0] = h.getTick())
                .thenWaitUntil(() -> h.assertTrue(rig.count(SAND) == 20, sand.done + " of 20 gravel got in, " + rig.count(SAND) + " sand is done, and " + rig.count(strength) + " bottles")).thenExecute(() -> {
                    h.assertTrue(h.getTick() - before[0] < 900, "It took " + (h.getTick() - before[0]) + " ticks");
                    before[0] = rig.count(strength);
                }).thenIdle(900).thenExecute(() -> h.assertTrue(rig.count(strength) >= before[0] + 6, "It does not go on brewing: " + (rig.count(strength) - before[0]) + " bottles since then")).thenSucceed();
    }

    /** One ore is left in a chamber that needs three. After a minute it gets more all the same, however busy the crusher next to it is. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void aLeftoverNextToABusyOne(GameTestHelper h) {
        var rig = rig(h, pattern(of(GRAVEL, 1), of(COBBLE, 1)), pattern(of(DUST, 256), of(RAW, 192)));
        Cpu stones = new Cpu(rig.r.core, GRAVEL, 100_000, 15, of(COBBLE, 1)), ores = new Cpu(rig.r.core, DUST, 10, 0, of(RAW, 192));
        var t = row(h, rig, 0, "mekanism:crusher", "mekanism:enrichment_chamber");
        h.startSequence().thenIdle(3).thenExecute(() -> {
            goesIn(rig, t);
            InsideFirstTests.input(InsideFirstTests.at(t, 1, 0)).setStack(RAW.toStack(1));
        }).thenWaitUntil(rig::online).thenIdle(20).thenExecute(() -> h.onEachTick(() -> {
            stones.tick();
            ores.tick();
        })).thenWaitUntil(() -> h.assertTrue(ores.done > 0, "The ore does not get in; " + rig.count(GRAVEL) + " gravel so far")).thenSucceed();
    }

    /** It is redstone that there is no room for, and the screen has to say so, not copper. */
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void whatASetWaitsFor(GameTestHelper h) { waitsFor(h, true); }
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void whatASingleMachineWaitsFor(GameTestHelper h) { waitsFor(h, false); }

    private static void waitsFor(GameTestHelper h, boolean set) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_16K.stack()); // Without any power.
        rig.w.resize(1);
        rig.w.patterns.set(0, pattern(of(ALLOY, 1), of(COPPER, 1), of(REDSTONE, 4)));
        rig.r.core.network().patternsChanged();
        if (set) {
            InsideFirstTests.sideBySide(rig, "mekanism:metallurgic_infuser");
            nameAll(h, rig.w, rig.w.machines.getFirst());
        } else rig.upload("mekanism:metallurgic_infuser", tile -> {});
        var order = new Cpu(rig.r.core, ALLOY, 1000, 3, of(COPPER, 1), of(REDSTONE, 4));
        h.startSequence().thenWaitUntil(rig::online).thenIdle(20).thenExecute(() -> h.onEachTick(order::tick)).thenIdle(400).thenExecute(() -> {
            var shown = Routing.refused(rig.r.core, rig.w, rig.w.machines.getFirst(), 0);
            h.assertTrue(order.done > 1 && REDSTONE.equals(shown), "After " + order.done + " batches it says that it waits for " + shown);
        }).thenSucceed();
    }

    /** The redstone is used up at once and never shows. That does not mean that there is too little of it, or the next batch would be split up. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void wholeBatchesForAnInfuser(GameTestHelper h) {
        var rig = rig(h, pattern(of(ALLOY, 3), of(COPPER, 3), of(REDSTONE, 3)));
        rig.upload("mekanism:metallurgic_infuser", tile -> {});
        var order = new Cpu(rig.r.core, ALLOY, 1000, 3, of(COPPER, 3), of(REDSTONE, 3));
        int[] ticks = {0};
        h.startSequence().thenWaitUntil(rig::online).thenIdle(20).thenExecute(() -> h.onEachTick(order::tick)).thenIdle(800).thenExecute(() ->
                h.onEachTick(() -> { if (!rig.w.pending().isEmpty()) ticks[0]++; })).thenIdle(1000).thenExecute(() ->
                h.assertTrue(rig.count(ALLOY) > 3 && ticks[0] < 50, "Half a batch was in line for " + ticks[0] + " of 1000 ticks")).thenSucceed();
    }

    /** Chunks go on loading meanwhile, and structures come together in them. */
    private static void slowly(AutoRig rig) {
        long end = System.nanoTime() + 50_000_000;
        while (System.nanoTime() < end) {
            rig.r.level.getServer().pollTask();
            rig.r.storage.getChunkSource().pollTask();
            Thread.onSpinWait();
        }
    }

    private static final AEItemKey STEEL_DUST = AEItemKey.of(AutoRig.item("modern_industrialization:uncooked_steel_dust")), STEEL = AEItemKey.of(AutoRig.item("modern_industrialization:steel_ingot"));

    private static LooseItemsTests.Inside blastFurnace(GameTestHelper h, AutoRig rig) {
        var t = new LooseItemsTests.Inside(h, RealSite.FURNACE, rig.r.owner);
        t.floor();
        t.blastFurnace();
        return t;
    }

    /** By its controller. The first hatch is for the dust, and the last one for the steel. */
    private static void blastFurnaceGoesIn(AutoRig rig, LooseItemsTests.Inside t) {
        t.goesIn(rig.r.core, rig.w, t.at(1, 1, 0));
        in(rig.h, rig.w, t.at(0, 0, 0));
        out(rig.h, rig.w, t.at(2, 0, 0));
    }

    /** At first each of its hatches speaks for itself. The order must not stick to one of them once they have come together. */
    @GameTest(template = "empty", timeoutTicks = 2000, batch = "joins")
    public static void aBlastFurnaceJoinsARunningOrder(GameTestHelper h) {
        var rig = rig(h, pattern(of(STEEL, 1), of(STEEL_DUST, 1)));
        var t = blastFurnace(h, rig);
        var order = new Cpu(rig.r.core, STEEL, 1000, 0, of(STEEL_DUST, 1));
        IntSupplier inside = () -> {
            var items = rig.r.storage.getCapability(Capabilities.ItemHandler.BLOCK, t.at(0, 0, 0), Direction.NORTH);
            return IntStream.range(0, items.getSlots()).map(slot -> items.getStackInSlot(slot).getCount()).sum();
        };
        long[] stored = {0};
        h.startSequence().thenWaitUntil(rig::online).thenIdle(40).thenExecute(() -> h.onEachTick(() -> {
            order.tick();
            if (stored[0] > 0 && h.getTick() - stored[0] < 60) slowly(rig);
        })).thenIdle(20).thenExecute(() -> {
            blastFurnaceGoesIn(rig, t);
            stored[0] = h.getTick();
        }).thenWaitUntil(() -> h.assertTrue(inside.getAsInt() >= 64, "After " + order.done + " batches its hatch holds only " + inside.getAsInt())).thenSucceed();
    }

    /** Whoever of its casings had its turn first speaks for all of them, but not before they have found each other. It was in there once before, so by then its ports are already named. */
    @GameTest(template = "empty", timeoutTicks = 3000, batch = "joins")
    public static void anSpsJoinsARunningOrder(GameTestHelper h) {
        AEKey polonium = MekanismKey.of(MekanismChemicals.POLONIUM.asStack(1)), antimatter = MekanismKey.of(MekanismChemicals.ANTIMATTER.asStack(1));
        var rig = rig(h, pattern(of(antimatter, 1), of(polonium, 10)));
        rig.r.room.upgrades.set(2, AEItems.SPATIAL_128_CELL_COMPONENT.stack());
        var t = new LooseItemsTests.Inside(h, RealSite.SPS, rig.r.owner);
        t.sps();
        var order = new Cpu(rig.r.core, antimatter, 1000, 0, of(polonium, 10));
        h.startSequence().thenWaitUntil(rig::online).thenIdle(40).thenExecute(() -> {
            h.assertTrue(t.spsData().isFormed(), "The SPS did not form");
            t.goesIn(rig.r.core, rig.w, t.at(3, 3, 0));
        }).thenWaitUntil(() -> {
            in(h, rig.w, t.at(3, 3, 6));
            out(h, rig.w, t.at(3, 3, 0));
        }).thenWaitUntil(() -> t.leaves(rig.w, () -> AreaMover.putBack(rig.r.core, rig.w, t.stored, rig.r.owner))).thenIdle(40).thenExecute(() -> {
            h.assertTrue(t.spsData().isFormed(), "The SPS did not form again");
            h.onEachTick(order::tick);
        }).thenIdle(20).thenExecute(() -> t.goesIn(rig.r.core, rig.w, t.at(3, 3, 0)))
                .thenWaitUntil(() -> h.assertTrue(order.done >= 190, "Only " + order.done + " batches so far")).thenSucceed();
    }

    /** Its place is unloaded and comes back, and nothing of what was only in memory is left. The network starts at the same time, and the order goes on. */
    @GameTest(template = "empty", timeoutTicks = 4000, batch = "back")
    public static void aBlastFurnaceComesBack(GameTestHelper h) {
        var rig = rig(h, pattern(of(STEEL, 1), of(STEEL_DUST, 1)));
        var t = blastFurnace(h, rig);
        var order = new Cpu(rig.r.core, STEEL, 20, 0, of(STEEL_DUST, 1));
        var cell = rig.r.core.getBlockPos().east().south();
        long[] back = {0};
        boolean[] off = {false};
        h.startSequence().thenWaitUntil(rig::online).thenIdle(40).thenExecute(() -> blastFurnaceGoesIn(rig, t)).thenIdle(200).thenExecute(() -> h.onEachTick(() -> {
            if (!off[0]) order.tick();
            if (back[0] > 0 && h.getTick() - back[0] < 60) slowly(rig);
        })).thenWaitUntil(() -> h.assertTrue(order.left == 0, "Still " + order.left)).thenExecute(() -> {
            off[0] = true;
            rig.r.level.removeBlock(cell, false);
        }).thenWaitUntil(() -> h.assertTrue(rig.r.core.network().grid() == null, "Still on")).thenExecute(() -> MachineMover.deactivate(rig.r.core))
                .thenWaitUntil(() -> h.assertTrue(t.stored.chunks().stream().allMatch(chunk -> rig.r.storage.getChunkSource().getChunkNow(chunk.x, chunk.z) == null), "Still loaded")).thenIdle(20).thenExecute(() -> {
            rig.restart();
            rig.r.level.setBlockAndUpdate(cell, AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
            MachineMover.activate(rig.r.core);
            order.left = 1000;
            back[0] = h.getTick();
            off[0] = false;
        }).thenWaitUntil(() -> h.assertTrue(order.done >= 100, "Only " + (order.done - 20) + " batches since then")).thenSucceed();
    }

    /** The chamber is full of iron ore when the first order for gold comes. The smelter behind it would take gold ore as well, and spoil it. */
    @GameTest(template = "empty", timeoutTicks = 3000)
    public static void goldWhileTheChamberIsFull(GameTestHelper h) {
        AEItemKey ironOre = AEItemKey.of(Items.IRON_ORE), goldOre = AEItemKey.of(Items.GOLD_ORE), goldDust = AEItemKey.of(AutoRig.item("mekanism:dust_gold")), gold = AEItemKey.of(Items.GOLD_INGOT);
        var rig = rig(h, pattern(of(DUST, 2), of(ironOre, 1)), pattern(of(goldDust, 2), of(goldOre, 1)));
        var t = row(h, rig, 0, "mekanism:crusher", "mekanism:enrichment_chamber", "mekanism:energized_smelter");
        Cpu first = new Cpu(rig.r.core, DUST, 200, 15, of(ironOre, 1)), then = new Cpu(rig.r.core, goldDust, 20, 0, of(goldOre, 1));
        h.startSequence().thenIdle(3).thenExecute(() -> goesIn(rig, t)).thenWaitUntil(rig::online).thenIdle(20).thenExecute(() -> h.onEachTick(first::tick))
                .thenWaitUntil(() -> h.assertTrue(first.done >= 64, "Only " + first.done)).thenIdle(20).thenExecute(() -> h.onEachTick(then::tick)).thenIdle(1500)
                .thenExecute(() -> h.assertTrue(rig.count(gold) == 0, "The smelter has got gold ore: " + rig.count(gold) + " ingots")).thenSucceed();
    }

    /** The network was down for half an hour while a machine was full. That does not make it a slow one. */
    @GameTest(template = "empty", timeoutTicks = 4000)
    public static void aLongPauseIsNotItsPace(GameTestHelper h) {
        var rig = new AutoRig(h, AEItems.ITEM_CELL_16K.stack());
        h.onEachTick(rig::power);
        rig.feed(0, -1, RAW, 0);
        rig.upload("mekanism:enrichment_chamber", FeedTests.QUICK);
        var cell = rig.r.core.getBlockPos().east().south();
        h.startSequence().thenWaitUntil(rig::online).thenExecute(() -> rig.stock(RAW, 1500)).thenWaitUntil(() -> h.assertTrue(rig.count(DUST) > 40, "Only " + rig.count(DUST)))
                .thenExecute(() -> rig.r.level.removeBlock(cell, false)).thenIdle(2000).thenExecute(() -> {
                    h.assertTrue(!rig.w.online, "The network still has power");
                    rig.r.level.setBlockAndUpdate(cell, AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
                }).thenWaitUntil(rig::online).thenIdle(200).thenExecute(() -> {
                    long patience = rig.w.machines.getFirst().parts(rig.r.storage).getFirst().patience(1);
                    h.assertTrue(patience < 200, "It seems to take " + patience / 2);
                }).thenSucceed();
    }
}
